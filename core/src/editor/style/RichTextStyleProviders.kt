package io.github.ptitjes.lava.core.editor.style

import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.markdown.BlockWrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockWrapper
import io.github.ptitjes.lava.core.crdt.markdown.MdListKind
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.WrapperProjection
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichTextRope
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.editor.syntax.CodeSyntaxHighlighter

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
        val projections = WrapperProjection.project(allBlocks.map { it.attributes })
        val proj = projections.getOrNull(block.blockIndex)
        val orderedNumber = computeOrderedItemNumber(projections, block.blockIndex)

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
        spanId: io.github.ptitjes.lava.core.crdt.span.SpanId,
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

    internal fun computeOrderedItemNumber(
        projections: List<BlockWrapperProjection>,
        targetBlockIndex: Int,
    ): Int? {
        val targetProj = projections.getOrNull(targetBlockIndex) ?: return null
        val lastStep = targetProj.steps.lastOrNull() ?: return null
        val listWrapper = lastStep.wrapper as? MdBlockWrapper.ListItem ?: return null
        if (listWrapper.kind != MdListKind.Ordered || !lastStep.opensNewContainer) return null

        val targetDepth = lastStep.depth
        val targetParentIds = targetProj.wrappers.subList(0, targetDepth).map { it.id }

        var count = 0
        for (i in 0..targetBlockIndex) {
            val p = projections[i]
            if (p.wrappers.size <= targetDepth) {
                count = 0
                continue
            }
            val parentIds = p.wrappers.subList(0, targetDepth).map { it.id }
            if (parentIds != targetParentIds) {
                count = 0
                continue
            }
            val step = p.steps[targetDepth]
            val w = step.wrapper as? MdBlockWrapper.ListItem
            if (w == null || w.kind != MdListKind.Ordered) {
                count = 0
                continue
            }
            if (step.opensNewContainer) {
                count = if (count == 0) (w.ordinal ?: 1) else count + 1
            }
        }
        return count.takeIf { it > 0 }
    }
}

/**
 * Stage 3 [BlockStyleProvider] for [MdldRichTextRope] (`RichTextRope<MdldBlock, MdldSpan>`).
 *
 * Extends [MarkdownStyleProvider] with zero-offset [SemanticPillDecoration]s for
 * `MdldSpan.Semantic` spans, block-level `MDLDPayload` badges, and `[prefix] <IRI>` declaration
 * metadata.
 */
public object MdldStyleProvider : BlockStyleProvider<MdldRichTextRope, BlockRange<MdldBlock>> {

    override fun provideStyledRuns(
        rope: MdldRichTextRope,
        block: BlockRange<MdldBlock>,
    ): BlockStyledRuns {
        val allBlocks = rope.blocks
        val projections = WrapperProjection.project(allBlocks.map { it.attributes })
        val proj = projections.getOrNull(block.blockIndex)
        val orderedNumber =
            MarkdownStyleProvider.computeOrderedItemNumber(projections, block.blockIndex)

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
                    is MdldSpan.Formatting -> {
                        inlineRuns.add(
                            MarkdownStyleProvider.mapMdSpanToInlineRun(
                                spanId = span.spanId,
                                style = p.style,
                                localRange = localRange,
                                docRange = docRange,
                            ),
                        )
                    }
                    is MdldSpan.Semantic -> {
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
