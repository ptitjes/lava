package io.github.ptitjes.lava.core.editor.style

import io.github.ptitjes.lava.core.editor.syntax.CodeSyntaxHighlighter
import io.github.ptitjes.lava.core.text.MdLdRichTextRope
import io.github.ptitjes.lava.core.text.MdRichTextRope
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.BlockWrapperProjection
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan

/**
 * Stage 2 [BlockStyleProvider] for [MdRichTextRope] (`RichTextRope<MdBlock, MdSpan>`).
 *
 * Maps `MdSpan` formatting marks (`Bold`, `Italic`, `Underline`, `Strikethrough`, `InlineCode`,
 * `Link`) to [InlineStyleRun]s, runs [CodeSyntaxHighlighter] on `MdBlockKind.CodeBlock(language)`,
 * and computes [WrapperProjection] and ordered list item numbers.
 */
public object MarkdownStyleProvider : BlockStyleProvider<MdRichTextRope, BlockRange<MdBlock>> {

    override fun provideStyledRuns(
        rope: MdRichTextRope,
        block: BlockRange<MdBlock>,
    ): BlockStyledRuns {
        val allBlocks = rope.blocks
        val proj = projectBlock(allBlocks, block)
        val orderedNumber = proj?.let { computeOrderedItemNumber(allBlocks, block.blockIndex, it) }

        val blockStart = block.charRange.first
        val blockText = rope.text(block.charRange)
        val blockLen = blockText.length

        val kind = block.attributes.kind
        val syntaxTokens =
            if (kind is MdBlockKind.CodeBlock && blockLen > 0) {
                CodeSyntaxHighlighter.tokenize(blockText, kind.language)
            } else {
                emptyList()
            }

        val inlineRuns =
            if (block.charRange.isEmpty()) {
                emptyList()
            } else {
                rope.spansIn(block.charRange).mapNotNull { span ->
                    val localStart = (span.start - blockStart).coerceIn(0, blockLen)
                    val localEndExclusive = (span.end - blockStart).coerceIn(localStart, blockLen)
                    if (localStart >= localEndExclusive) {
                        null
                    } else {
                        mapMdSpanToInlineRun(
                            spanId = span.spanId,
                            style = span.payload.style,
                            localRange = localStart..<localEndExclusive,
                            docRange = span.start..<span.end,
                        )
                    }
                }
            }

        return BlockStyledRuns(
            blockKind = kind,
            wrapperProjection = proj,
            orderedItemNumber = orderedNumber,
            inlineRuns = inlineRuns,
            syntaxTokens = syntaxTokens,
        )
    }

    internal fun mapMdSpanToInlineRun(
        spanId: SpanId,
        style: MdSpanStyle,
        localRange: IntRange,
        docRange: IntRange,
    ): InlineStyleRun =
        when (style) {
            MdSpanStyle.Bold ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    bold = true,
                )
            MdSpanStyle.Italic ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    italic = true,
                )
            MdSpanStyle.Underline ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    underline = true,
                )
            MdSpanStyle.Strikethrough ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    strikethrough = true,
                )
            is MdSpanStyle.Highlight ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    highlightColor = style.color,
                )
            MdSpanStyle.InlineCode ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    inlineCode = true,
                )
            is MdSpanStyle.Link ->
                InlineStyleRun(
                    localRange = localRange,
                    docRange = docRange,
                    spanId = spanId,
                    linkUrl = style.url,
                    linkTitle = style.title,
                )
        }

    internal fun <B : MarkdownBlock<*>> projectBlock(
        allBlocks: List<BlockRange<B>>,
        block: BlockRange<B>,
    ): BlockWrapperProjection? {
        if (block.blockIndex !in allBlocks.indices) return null
        val prevWrappers = allBlocks.getOrNull(block.blockIndex - 1)?.attributes?.wrappers
        return WrapperProjection.projectBlock(
            blockIndex = block.blockIndex,
            attributes = block.attributes,
            previousWrappers = prevWrappers,
        )
    }

    internal fun <B : MarkdownBlock<*>> computeOrderedItemNumber(
        allBlocks: List<BlockRange<B>>,
        targetBlockIndex: Int,
        targetProj: BlockWrapperProjection,
    ): Int? {
        if (targetBlockIndex !in allBlocks.indices) return null
        val lastStep = targetProj.steps.lastOrNull() ?: return null
        val listWrapper = lastStep.wrapper as? MdBlockWrapper.ListItem ?: return null
        if (listWrapper.kind != MdListKind.Ordered || !lastStep.opensNewContainer) return null

        val targetDepth = lastStep.depth
        val targetWrappers = targetProj.wrappers
        // Only scan the contiguous matching ordered-list run instead of projecting every block.
        var runStart = targetBlockIndex
        while (runStart > 0) {
            val prevWrappers = allBlocks[runStart - 1].attributes.wrappers
            if (!matchesOrderedListRun(prevWrappers, targetWrappers, targetDepth)) break
            runStart--
        }

        var count = 0
        var prevWrappers = allBlocks.getOrNull(runStart - 1)?.attributes?.wrappers
        for (i in runStart..targetBlockIndex) {
            val currWrappers =
                if (i == targetBlockIndex) targetWrappers else allBlocks[i].attributes.wrappers
            val listItem = currWrappers[targetDepth] as MdBlockWrapper.ListItem
            if (
                WrapperProjection.opensNewContainerAtDepth(prevWrappers, currWrappers, targetDepth)
            ) {
                count = if (count == 0) (listItem.ordinal ?: 1) else count + 1
            }
            prevWrappers = currWrappers
        }
        return count.takeIf { it > 0 }
    }

    private fun matchesOrderedListRun(
        candidateWrappers: List<MdBlockWrapper>,
        targetWrappers: List<MdBlockWrapper>,
        targetDepth: Int,
    ): Boolean {
        if (candidateWrappers.size <= targetDepth) return false
        for (d in 0 until targetDepth) {
            if (candidateWrappers[d].id != targetWrappers[d].id) return false
        }
        val listItem = candidateWrappers[targetDepth] as? MdBlockWrapper.ListItem ?: return false
        return listItem.kind == MdListKind.Ordered
    }
}

/**
 * Stage 3 [BlockStyleProvider] for [MdLdRichTextRope] (`RichTextRope<MdLdBlock, MdLdSpan>`).
 *
 * Extends [MarkdownStyleProvider] with zero-offset [SemanticPillDecoration]s for
 * `MdLdSpan.Semantic` spans, block-level `MDLDPayload` badges, and `[prefix] <IRI>` declaration
 * metadata.
 */
public object MdLdStyleProvider : BlockStyleProvider<MdLdRichTextRope, BlockRange<MdLdBlock>> {

    override fun provideStyledRuns(
        rope: MdLdRichTextRope,
        block: BlockRange<MdLdBlock>,
    ): BlockStyledRuns {
        val allBlocks = rope.blocks
        val proj = MarkdownStyleProvider.projectBlock(allBlocks, block)
        val orderedNumber = proj?.let {
            MarkdownStyleProvider.computeOrderedItemNumber(allBlocks, block.blockIndex, it)
        }

        val blockStart = block.charRange.first
        val blockText = rope.text(block.charRange)
        val blockLen = blockText.length

        val kind = block.attributes.kind
        val syntaxTokens =
            if (kind is MdBlockKind.CodeBlock && blockLen > 0) {
                CodeSyntaxHighlighter.tokenize(blockText, kind.language)
            } else {
                emptyList()
            }

        val inlineRuns = ArrayList<InlineStyleRun>()
        val semanticPills = ArrayList<SemanticPillDecoration>()

        if (!block.charRange.isEmpty()) {
            for (span in rope.spansIn(block.charRange)) {
                val localStart = (span.start - blockStart).coerceIn(0, blockLen)
                val localEndExclusive = (span.end - blockStart).coerceIn(localStart, blockLen)
                if (localStart >= localEndExclusive) continue
                val localRange = localStart..<localEndExclusive
                val docRange = span.start..<span.end

                when (val p = span.payload) {
                    is MdLdSpan.Formatting -> {
                        inlineRuns.add(
                            MarkdownStyleProvider.mapMdSpanToInlineRun(
                                spanId = span.spanId,
                                style = p.style,
                                localRange = localRange,
                                docRange = docRange,
                            ),
                        )
                    }
                    is MdLdSpan.Semantic -> {
                        val role = p.payload.semanticRole
                        inlineRuns.add(
                            InlineStyleRun(
                                localRange = localRange,
                                docRange = docRange,
                                spanId = span.spanId,
                                semanticRole = role,
                            ),
                        )
                        semanticPills.add(
                            SemanticPillDecoration(
                                spanId = span.spanId,
                                localRange = localRange,
                                docRange = docRange,
                                role = role,
                                payload = p.payload,
                            ),
                        )
                    }
                }
            }
        }

        val prefixPair = block.attributes.prefixDeclaration?.let { it.prefix to it.namespaceIri }
        return BlockStyledRuns(
            blockKind = kind,
            wrapperProjection = proj,
            orderedItemNumber = orderedNumber,
            inlineRuns = inlineRuns,
            syntaxTokens = syntaxTokens,
            semanticPills = semanticPills,
            blockLdPayload = block.attributes.ld,
            blockPrefixDeclaration = prefixPair,
        )
    }
}
