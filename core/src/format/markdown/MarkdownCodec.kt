package io.github.ptitjes.lava.core.format.markdown

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.BlockWrapperProjection
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextEditor
import io.github.ptitjes.lava.core.crdt.markdown.MdRichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import kotlin.math.min
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor
import org.intellij.markdown.flavours.commonmark.CommonMarkMarkerProcessor
import org.intellij.markdown.flavours.gfm.GFMConstraints
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.flavours.gfm.StrikeThroughDelimiterParser
import org.intellij.markdown.flavours.gfm.alert.GitHubAlertMarkerBlock
import org.intellij.markdown.flavours.gfm.table.GitHubTableMarkerProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.LookaheadText
import org.intellij.markdown.parser.MarkerProcessor
import org.intellij.markdown.parser.MarkerProcessorFactory
import org.intellij.markdown.parser.ProductionHolder
import org.intellij.markdown.parser.constraints.CommonMarkdownConstraints
import org.intellij.markdown.parser.constraints.MarkdownConstraints
import org.intellij.markdown.parser.constraints.getCharsEaten
import org.intellij.markdown.parser.markerblocks.MarkerBlock
import org.intellij.markdown.parser.markerblocks.MarkerBlockProvider
import org.intellij.markdown.parser.markerblocks.providers.HtmlBlockProvider
import org.intellij.markdown.parser.sequentialparsers.EmphasisLikeParser
import org.intellij.markdown.parser.sequentialparsers.RangesListBuilder
import org.intellij.markdown.parser.sequentialparsers.SequentialParser
import org.intellij.markdown.parser.sequentialparsers.SequentialParserManager
import org.intellij.markdown.parser.sequentialparsers.TokensCache
import org.intellij.markdown.parser.sequentialparsers.impl.AutolinkParser
import org.intellij.markdown.parser.sequentialparsers.impl.BacktickParser
import org.intellij.markdown.parser.sequentialparsers.impl.EmphStrongDelimiterParser
import org.intellij.markdown.parser.sequentialparsers.impl.ImageParser
import org.intellij.markdown.parser.sequentialparsers.impl.InlineLinkParser
import us.tractat.kuilt.crdt.ReplicaId

/** Custom `org.jetbrains:markdown` AST element types for Lava's Stage 2 Markdown flavour. */
internal object LavaMarkdownElementTypes {
    val UNDERLINE: IElementType = MarkdownElementType("UNDERLINE")
}

/**
 * GFM alert/callout marker provider supporting `[!NOTE]`, `[!TIP]`, `[!INFO]`, `[!IMPORTANT]`,
 * `[!WARNING]`, `[!DANGER]`, and `[!CAUTION]`.
 */
internal class LavaCalloutMarkerProvider : MarkerBlockProvider<MarkerProcessor.StateInfo> {
    override fun createMarkerBlocks(
        pos: LookaheadText.Position,
        productionHolder: ProductionHolder,
        stateInfo: MarkerProcessor.StateInfo,
    ): List<MarkerBlock> {
        val currentConstraints = stateInfo.currentConstraints
        val nextConstraints = stateInfo.nextConstraints
        if (pos.offsetInCurrentLine != currentConstraints.getCharsEaten(pos.currentLine)) {
            return emptyList()
        }
        if (nextConstraints == currentConstraints || nextConstraints.types.lastOrNull() != '>') {
            return emptyList()
        }

        val markerContent =
            pos.currentLine.subSequence(
                nextConstraints.getCharsEaten(pos.currentLine),
                pos.currentLine.length,
            )
        if (!isAlertMarker(markerContent)) {
            return emptyList()
        }

        return listOf(GitHubAlertMarkerBlock(pos, nextConstraints, productionHolder))
    }

    override fun interruptsParagraph(
        pos: LookaheadText.Position,
        constraints: MarkdownConstraints,
    ): Boolean = false

    private fun isAlertMarker(content: CharSequence): Boolean {
        val marker = content.trimEnd()
        return ALERT_TYPES.any { it.contentEquals(marker, ignoreCase = true) }
    }

    companion object {
        private val ALERT_TYPES =
            listOf(
                "[!NOTE]",
                "[!TIP]",
                "[!INFO]",
                "[!IMPORTANT]",
                "[!WARNING]",
                "[!DANGER]",
                "[!CAUTION]",
            )
    }
}

/**
 * Sequential inline parser matching `<u>...</u>` HTML tag pairs and delegating the interior range
 * to subsequent sequential parsers.
 */
internal class UnderlineTagParser : SequentialParser {
    override fun parse(
        tokens: TokensCache,
        rangesToGlue: List<IntRange>,
    ): SequentialParser.ParsingResult {
        val result = SequentialParser.ParsingResultBuilder()
        val delegateIndices = RangesListBuilder()
        var iterator: TokensCache.Iterator = tokens.RangesListIterator(rangesToGlue)

        while (iterator.type != null) {
            if (
                iterator.type == MarkdownTokenTypes.HTML_TAG && isUnderlineOpenTag(tokens, iterator)
            ) {
                val innerDelegate = RangesListBuilder()
                var probe = iterator.advance()
                var foundClose: TokensCache.Iterator? = null
                while (probe.type != null) {
                    if (
                        probe.type == MarkdownTokenTypes.HTML_TAG &&
                            isUnderlineCloseTag(tokens, probe)
                    ) {
                        foundClose = probe
                        break
                    }
                    innerDelegate.put(probe.index)
                    probe = probe.advance()
                }
                if (foundClose != null) {
                    result.withNode(
                        SequentialParser.Node(
                            iterator.index..foundClose.index + 1,
                            LavaMarkdownElementTypes.UNDERLINE,
                        ),
                    )
                    result.withFurtherProcessing(innerDelegate.get())
                    iterator = foundClose.advance()
                    continue
                }
            }
            delegateIndices.put(iterator.index)
            iterator = iterator.advance()
        }

        return result.withFurtherProcessing(delegateIndices.get())
    }

    private fun isUnderlineOpenTag(tokens: TokensCache, it: TokensCache.Iterator): Boolean =
        tokens.originalText.subSequence(it.start, it.end).contentEquals("<u>", ignoreCase = true)

    private fun isUnderlineCloseTag(tokens: TokensCache, it: TokensCache.Iterator): Boolean =
        tokens.originalText.subSequence(it.start, it.end).contentEquals("</u>", ignoreCase = true)
}

/**
 * Marker processor for Lava's CommonMark + GFM flavour with extended callout kinds and task
 * checkboxes.
 */
internal open class LavaGfmMarkerProcessor(
    productionHolder: ProductionHolder,
    constraintsBase: CommonMarkdownConstraints,
) : CommonMarkMarkerProcessor(productionHolder, constraintsBase) {

    private val markerBlockProviders =
        listOf(LavaCalloutMarkerProvider())
            .plus(super.getMarkerBlockProviders().filterNot { it is HtmlBlockProvider })
            .plus(listOf(GitHubTableMarkerProvider()))

    override fun getMarkerBlockProviders(): List<MarkerBlockProvider<StateInfo>> =
        markerBlockProviders

    override fun populateConstraintsTokens(
        pos: LookaheadText.Position,
        constraints: MarkdownConstraints,
        productionHolder: ProductionHolder,
    ) {
        if (constraints !is GFMConstraints || !constraints.hasCheckbox()) {
            super.populateConstraintsTokens(pos, constraints, productionHolder)
            return
        }

        val line = pos.currentLine
        var offset = pos.offsetInCurrentLine
        while (offset < line.length && line[offset] != '[') {
            offset++
        }
        if (offset == line.length) {
            super.populateConstraintsTokens(pos, constraints, productionHolder)
            return
        }

        val type =
            when (constraints.types.lastOrNull()) {
                '>' -> MarkdownTokenTypes.BLOCK_QUOTE
                '.',
                ')' -> MarkdownTokenTypes.LIST_NUMBER
                else -> MarkdownTokenTypes.LIST_BULLET
            }
        val middleOffset = pos.offset - pos.offsetInCurrentLine + offset
        val endOffset =
            min(
                pos.offset - pos.offsetInCurrentLine + constraints.getCharsEaten(pos.currentLine),
                pos.nextLineOrEofOffset,
            )

        productionHolder.addProduction(
            listOf(
                SequentialParser.Node(pos.offset..middleOffset, type),
                SequentialParser.Node(middleOffset..endOffset, GFMTokenTypes.CHECK_BOX),
            ),
        )
    }

    object Factory : MarkerProcessorFactory {
        override fun createMarkerProcessor(productionHolder: ProductionHolder): MarkerProcessor<*> =
            LavaGfmMarkerProcessor(productionHolder, GFMConstraints.BASE)
    }
}

/**
 * Lava's CommonMark + GFM `MarkdownFlavourDescriptor` extending [GFMFlavourDescriptor] with
 * [LavaCalloutMarkerProvider] and [UnderlineTagParser].
 */
internal open class LavaGfmFlavourDescriptor : GFMFlavourDescriptor() {
    override val markerProcessorFactory: MarkerProcessorFactory = LavaGfmMarkerProcessor.Factory

    override val sequentialParserManager: SequentialParserManager =
        object : SequentialParserManager() {
            override fun getParserSequence(): List<SequentialParser> =
                listOf(
                    AutolinkParser(listOf(MarkdownTokenTypes.AUTOLINK, GFMTokenTypes.GFM_AUTOLINK)),
                    BacktickParser(),
                    UnderlineTagParser(),
                    ImageParser(),
                    InlineLinkParser(),
                    EmphasisLikeParser(EmphStrongDelimiterParser(), StrikeThroughDelimiterParser()),
                )
        }
}

/** Generic parsed inline span relative to a single block's plain text. */
internal data class ParsedRichSpan<S>(
    val start: Int,
    val end: Int,
    val attributes: S,
    val expand: ExpandBehavior,
)

/** Generic parsed block before insertion into a [RichTextEditor]. */
internal data class ParsedRichBlock<B, S>(
    val block: B,
    val plainText: String,
    val inlineSpans: List<ParsedRichSpan<S>>,
)

internal typealias ParsedMarkdownBlock = ParsedRichBlock<MdBlock, MdSpan>

internal val MdSpanStyle.priority: Int
    get() =
        when (this) {
            is MdSpanStyle.Link -> 1
            MdSpanStyle.Bold -> 2
            MdSpanStyle.Italic -> 3
            MdSpanStyle.Strikethrough -> 4
            MdSpanStyle.Underline -> 5
            MdSpanStyle.InlineCode -> 6
        }

internal fun MdSpanStyle.openDelimiter(): String =
    when (this) {
        MdSpanStyle.Bold -> "**"
        MdSpanStyle.Italic -> "*"
        MdSpanStyle.Strikethrough -> "~~"
        MdSpanStyle.Underline -> "<u>"
        MdSpanStyle.InlineCode -> "`"
        is MdSpanStyle.Link -> "["
    }

internal fun MdSpanStyle.closeDelimiter(): String =
    when (this) {
        MdSpanStyle.Bold -> "**"
        MdSpanStyle.Italic -> "*"
        MdSpanStyle.Strikethrough -> "~~"
        MdSpanStyle.Underline -> "</u>"
        MdSpanStyle.InlineCode -> "`"
        is MdSpanStyle.Link ->
            if (title.isNotEmpty()) {
                "]($url \"$title\")"
            } else {
                "]($url)"
            }
    }

/**
 * Apply [parsedBlocks] at the start of an empty [RichTextEditor] (replacing [BlockId.HEAD] with the
 * first block).
 */
internal fun <B, S> RichTextEditor<B, S>.applyParsedRichBlocksAtStart(
    parsedBlocks: List<ParsedRichBlock<B, S>>,
) {
    for ((idx, block) in parsedBlocks.withIndex()) {
        if (idx == 0) {
            updateBlock(BlockId.HEAD, block.block)
        } else {
            splitBlock(length, block.block)
        }
        val blockStartOffset = length
        if (block.plainText.isNotEmpty()) {
            insert(blockStartOffset, block.plainText)
        }
        for (span in block.inlineSpans) {
            val s = (blockStartOffset + span.start).coerceIn(blockStartOffset, length)
            val e = (blockStartOffset + span.end).coerceIn(s, length)
            if (s < e) {
                addSpan(
                    range = s..<e,
                    attributes = span.attributes,
                    expand = span.expand,
                )
            }
        }
    }
}

/**
 * Insert the initial parsed block into [RichTextEditor] at [index] and return the updated insertion
 * cursor.
 */
internal fun <B, S> RichTextEditor<B, S>.insertInitialParsedRichBlock(
    index: Int,
    firstBlock: ParsedRichBlock<B, S>,
    isEmptyDefaultBlock: (B) -> Boolean,
    hasSubsequentBlocks: Boolean,
    mergeFirstBlockWhenNonEmpty: ((existing: B, incoming: B) -> B?)? = null,
): Int {
    var cursor = index.coerceIn(0, length)
    val startBlock = blockAt(cursor)
    val startBlockWasEmptyParagraph =
        startBlock.charRange.isEmpty() && isEmptyDefaultBlock(startBlock.attributes)

    if (
        startBlockWasEmptyParagraph || (hasSubsequentBlocks && cursor == startBlock.charRange.first)
    ) {
        updateBlock(startBlock.id, firstBlock.block)
    } else if (mergeFirstBlockWhenNonEmpty != null) {
        val merged = mergeFirstBlockWhenNonEmpty(startBlock.attributes, firstBlock.block)
        if (merged != null) {
            updateBlock(startBlock.id, merged)
        }
    }

    val blockInsertStart = cursor
    if (firstBlock.plainText.isNotEmpty()) {
        insert(blockInsertStart, firstBlock.plainText)
        cursor += firstBlock.plainText.length
    }
    for (span in firstBlock.inlineSpans) {
        val s = (blockInsertStart + span.start).coerceIn(blockInsertStart, cursor)
        val e = (blockInsertStart + span.end).coerceIn(s, cursor)
        if (s < e) {
            addSpan(
                range = s..<e,
                attributes = span.attributes,
                expand = span.expand,
            )
        }
    }
    return cursor
}

/**
 * Insert subsequent parsed blocks into [RichTextEditor] starting at [startIndex] and return the
 * updated cursor.
 */
internal fun <B, S> RichTextEditor<B, S>.insertSubsequentParsedRichBlocks(
    startIndex: Int,
    subsequentBlocks: List<ParsedRichBlock<B, S>>,
): Int {
    var cursor = startIndex.coerceIn(0, length)
    for (pBlock in subsequentBlocks) {
        splitBlock(cursor, pBlock.block)
        cursor += 1
        val blockInsertStart = cursor
        if (pBlock.plainText.isNotEmpty()) {
            insert(blockInsertStart, pBlock.plainText)
            cursor += pBlock.plainText.length
        }
        for (span in pBlock.inlineSpans) {
            val s = (blockInsertStart + span.start).coerceIn(blockInsertStart, cursor)
            val e = (blockInsertStart + span.end).coerceIn(s, cursor)
            if (s < e) {
                addSpan(
                    range = s..<e,
                    attributes = span.attributes,
                    expand = span.expand,
                )
            }
        }
    }
    return cursor
}

/** Insert [parsedBlocks] into an existing [RichTextEditor] at [index]. */
internal fun <B, S> RichTextEditor<B, S>.insertParsedRichBlocks(
    index: Int,
    parsedBlocks: List<ParsedRichBlock<B, S>>,
    isEmptyDefaultBlock: (B) -> Boolean,
    mergeFirstBlockWhenNonEmpty: ((existing: B, incoming: B) -> B?)? = null,
) {
    if (parsedBlocks.isEmpty()) return
    val cursorAfterFirst =
        insertInitialParsedRichBlock(
            index = index,
            firstBlock = parsedBlocks.first(),
            isEmptyDefaultBlock = isEmptyDefaultBlock,
            hasSubsequentBlocks = parsedBlocks.size > 1,
            mergeFirstBlockWhenNonEmpty = mergeFirstBlockWhenNonEmpty,
        )
    if (parsedBlocks.size > 1) {
        insertSubsequentParsedRichBlocks(
            startIndex = cursorAfterFirst,
            subsequentBlocks = parsedBlocks.subList(1, parsedBlocks.size),
        )
    }
}

/**
 * Stage 2 CommonMark + GFM Markdown Codec (`lava:type:markdown`) powered by
 * `org.jetbrains:markdown` with [LavaGfmFlavourDescriptor] for parsing and a rope-native serializer
 * for [MdRichTextRope].
 */
public object MarkdownCodec {

    private val flavour = LavaGfmFlavourDescriptor()

    public fun parse(replicaId: ReplicaId, markdown: String): MdRichText {
        val doc = mdRichText(replicaId)
        val parsedBlocks = parseBlocks(markdown)
        if (parsedBlocks.isEmpty()) return doc

        doc.edit(coalesce = false) {
            applyParsedRichBlocksAtStart(parsedBlocks)
        }
        return doc
    }

    public fun parse(replicaId: String, markdown: String): MdRichText =
        parse(ReplicaId(replicaId), markdown)

    public fun serialize(
        rope: MdRichTextRope,
        range: IntRange = 0..<rope.length,
    ): String = MarkdownSerializer.serialize(rope, range)

    internal fun parseBlocks(
        markdown: String,
        parseInlines: Boolean = true,
    ): List<ParsedMarkdownBlock> =
        parseRichBlocks(
            text = markdown,
            flavour = flavour,
            buildLeafBlock = { kind, wrappers, plainText ->
                ParsedRichBlock(
                    block = BlockAttributes(kind = kind, wrappers = wrappers),
                    plainText = plainText,
                    inlineSpans = emptyList(),
                )
            },
            buildCodeFenceBlock = { rawInfo, codeText, wrappers ->
                ParsedRichBlock(
                    block =
                        BlockAttributes(kind = BlockKind.CodeBlock(rawInfo), wrappers = wrappers),
                    plainText = codeText,
                    inlineSpans = emptyList(),
                )
            },
            buildInlineBlock = { kind, wrappers, trimmedChildren, sourceText ->
                val (plain, spans) =
                    if (parseInlines) {
                        extractInlinePlainTextAndSpans(trimmedChildren, sourceText)
                    } else {
                        extractRawInlineText(trimmedChildren, sourceText) to emptyList()
                    }
                ParsedRichBlock(
                    block = BlockAttributes(kind = kind, wrappers = wrappers),
                    plainText = plain,
                    inlineSpans = spans,
                )
            },
        )

    /**
     * Shared `org.jetbrains:markdown` block-level AST walker used by both [MarkdownCodec] and
     * `MDLDCodec`.
     */
    internal fun <B, S> parseRichBlocks(
        text: String,
        flavour: MarkdownFlavourDescriptor,
        buildLeafBlock:
            (kind: BlockKind, wrappers: List<BlockWrapper>, plainText: String) -> ParsedRichBlock<
                    B,
                    S,
                >,
        buildCodeFenceBlock:
            (rawInfo: String, codeText: String, wrappers: List<BlockWrapper>) -> ParsedRichBlock<
                    B,
                    S,
                >,
        buildInlineBlock:
            (
                kind: BlockKind,
                wrappers: List<BlockWrapper>,
                trimmedChildren: List<ASTNode>,
                sourceText: String,
            ) -> ParsedRichBlock<B, S>,
        onCustomBlockNode:
            (
                node: ASTNode,
                wrappers: List<BlockWrapper>,
                sourceText: String,
            ) -> ParsedRichBlock<B, S>? =
            { _, _, _ ->
                null
            },
    ): List<ParsedRichBlock<B, S>> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        if (normalized.isEmpty()) return emptyList()

        val tree =
            org.intellij.markdown.parser
                .MarkdownParser(
                    flavour = flavour,
                    assertionsEnabled = false,
                    cancellationToken = CancellationToken.NonCancellable,
                )
                .buildMarkdownTreeFromString(normalized as CharSequence)
        val blocks = mutableListOf<ParsedRichBlock<B, S>>()

        fun visitBlockNode(node: ASTNode, activeWrappers: List<BlockWrapper>) {
            when (node.type) {
                MarkdownElementTypes.MARKDOWN_FILE,
                MarkdownElementTypes.UNORDERED_LIST,
                MarkdownElementTypes.ORDERED_LIST -> {
                    for (child in node.children) {
                        visitBlockNode(child, activeWrappers)
                    }
                }

                MarkdownElementTypes.BLOCK_QUOTE -> {
                    val wrapper = BlockWrapper.Blockquote(id = WrapperId.random())
                    val nextWrappers = activeWrappers + wrapper
                    val countBefore = blocks.size
                    for (child in node.children) {
                        visitBlockNode(child, nextWrappers)
                    }
                    if (blocks.size == countBefore) {
                        blocks.add(buildLeafBlock(BlockKind.Paragraph, nextWrappers, ""))
                    }
                }

                GFMElementTypes.ALERT -> {
                    val calloutKind = extractCalloutKind(node, normalized)
                    val wrapper = BlockWrapper.Callout(id = WrapperId.random(), kind = calloutKind)
                    val nextWrappers = activeWrappers + wrapper
                    val countBefore = blocks.size
                    for (child in node.children) {
                        if (child.type != GFMTokenTypes.ALERT_TITLE) {
                            visitBlockNode(child, nextWrappers)
                        }
                    }
                    if (blocks.size == countBefore) {
                        blocks.add(buildLeafBlock(BlockKind.Paragraph, nextWrappers, ""))
                    }
                }

                MarkdownElementTypes.LIST_ITEM -> {
                    val wrapper = extractListItemWrapper(node, normalized)
                    val nextWrappers = activeWrappers + wrapper
                    val countBefore = blocks.size
                    for (child in node.children) {
                        visitBlockNode(child, nextWrappers)
                    }
                    if (blocks.size == countBefore) {
                        blocks.add(buildLeafBlock(BlockKind.Paragraph, nextWrappers, ""))
                    }
                }

                MarkdownElementTypes.ATX_1,
                MarkdownElementTypes.ATX_2,
                MarkdownElementTypes.ATX_3,
                MarkdownElementTypes.ATX_4,
                MarkdownElementTypes.ATX_5,
                MarkdownElementTypes.ATX_6,
                MarkdownElementTypes.SETEXT_1,
                MarkdownElementTypes.SETEXT_2 -> {
                    val level = headingLevelOf(node.type)
                    val contentNode =
                        node.findChildOfType(MarkdownTokenTypes.ATX_CONTENT)
                            ?: node.findChildOfType(MarkdownTokenTypes.SETEXT_CONTENT)
                    val trimmedChildren =
                        contentNode?.let { trimInlineChildren(it.children) }.orEmpty()
                    blocks.add(
                        buildInlineBlock(
                            BlockKind.Heading(level),
                            activeWrappers,
                            trimmedChildren,
                            normalized,
                        ),
                    )
                }

                MarkdownTokenTypes.HORIZONTAL_RULE -> {
                    blocks.add(buildLeafBlock(BlockKind.HorizontalRule, activeWrappers, ""))
                }

                MarkdownElementTypes.CODE_FENCE -> {
                    val rawInfo =
                        node
                            .findChildOfType(MarkdownTokenTypes.FENCE_LANG)
                            ?.getTextInNode(normalized)
                            ?.toString()
                            ?.trim()
                            .orEmpty()
                    val codeText = extractCodeFenceBody(node, normalized)
                    blocks.add(buildCodeFenceBlock(rawInfo, codeText, activeWrappers))
                }

                MarkdownElementTypes.CODE_BLOCK -> {
                    val codeText = extractIndentedCodeBlockBody(node, normalized)
                    blocks.add(buildLeafBlock(BlockKind.CodeBlock(""), activeWrappers, codeText))
                }

                MarkdownElementTypes.PARAGRAPH -> {
                    val trimmedChildren = trimInlineChildren(node.children)
                    blocks.add(
                        buildInlineBlock(
                            BlockKind.Paragraph,
                            activeWrappers,
                            trimmedChildren,
                            normalized,
                        ),
                    )
                }

                else -> {
                    val custom = onCustomBlockNode(node, activeWrappers, normalized)
                    if (custom != null) {
                        blocks.add(custom)
                    }
                }
            }
        }

        visitBlockNode(tree, emptyList())
        return blocks
    }

    internal fun extractCalloutKind(alertNode: ASTNode, sourceText: String): BlockCalloutKind {
        val rawTitle =
            alertNode
                .findChildOfType(GFMTokenTypes.ALERT_TITLE)
                ?.getTextInNode(sourceText)
                ?.toString()
                ?.trim()
                ?.removePrefix("[!")
                ?.removeSuffix("]")
                ?.uppercase()
                .orEmpty()
        return when (rawTitle) {
            "TIP" -> BlockCalloutKind.Tip
            "INFO",
            "IMPORTANT" -> BlockCalloutKind.Info
            "WARNING" -> BlockCalloutKind.Warning
            "DANGER",
            "CAUTION" -> BlockCalloutKind.Danger
            else -> BlockCalloutKind.Note
        }
    }

    internal fun extractListItemWrapper(
        listItemNode: ASTNode,
        sourceText: String,
    ): BlockWrapper.ListItem {
        val checkBoxNode = listItemNode.findChildOfType(GFMTokenTypes.CHECK_BOX)
        if (checkBoxNode != null) {
            val checked = checkBoxNode.getTextInNode(sourceText).contains('x', ignoreCase = true)
            return BlockWrapper.ListItem(
                id = WrapperId.random(),
                kind = BlockListKind.Task,
                checked = checked,
                ordinal = null,
            )
        }
        val listNumberNode = listItemNode.findChildOfType(MarkdownTokenTypes.LIST_NUMBER)
        if (
            listNumberNode != null || listItemNode.parent?.type == MarkdownElementTypes.ORDERED_LIST
        ) {
            val numStr = listNumberNode?.getTextInNode(sourceText)?.toString()?.trim()?.dropLast(1)
            val ord = numStr?.toIntOrNull() ?: 1
            return BlockWrapper.ListItem(
                id = WrapperId.random(),
                kind = BlockListKind.Ordered,
                checked = null,
                ordinal = ord,
            )
        }
        return BlockWrapper.ListItem(
            id = WrapperId.random(),
            kind = BlockListKind.Bullet,
            checked = null,
            ordinal = null,
        )
    }

    internal fun headingLevelOf(type: IElementType): Int =
        when (type) {
            MarkdownElementTypes.ATX_1,
            MarkdownElementTypes.SETEXT_1 -> 1
            MarkdownElementTypes.ATX_2,
            MarkdownElementTypes.SETEXT_2 -> 2
            MarkdownElementTypes.ATX_3 -> 3
            MarkdownElementTypes.ATX_4 -> 4
            MarkdownElementTypes.ATX_5 -> 5
            MarkdownElementTypes.ATX_6 -> 6
            else -> 1
        }

    internal fun trimInlineChildren(children: List<ASTNode>): List<ASTNode> {
        var from = 0
        while (
            from < children.size &&
                (children[from].type == MarkdownTokenTypes.WHITE_SPACE ||
                    children[from].type == MarkdownTokenTypes.BLOCK_QUOTE)
        ) {
            from++
        }
        var to = children.size
        while (
            to > from &&
                (children[to - 1].type == MarkdownTokenTypes.WHITE_SPACE ||
                    children[to - 1].type == MarkdownTokenTypes.EOL)
        ) {
            to--
        }
        return children.subList(from, to)
    }

    internal fun extractCodeFenceBody(node: ASTNode, sourceText: String): String {
        val firstEolIdx = node.children.indexOfFirst { it.type == MarkdownTokenTypes.EOL }
        if (firstEolIdx < 0) return ""
        var endIdxExclusive = node.children.size
        if (
            endIdxExclusive > firstEolIdx + 1 &&
                node.children[endIdxExclusive - 1].type == MarkdownTokenTypes.CODE_FENCE_END
        ) {
            endIdxExclusive--
        }
        if (
            endIdxExclusive > firstEolIdx + 1 &&
                node.children[endIdxExclusive - 1].type == MarkdownTokenTypes.EOL
        ) {
            endIdxExclusive--
        }
        val startNodeText =
            node.findChildOfType(MarkdownTokenTypes.CODE_FENCE_START)?.getTextInNode(sourceText)
                ?: ""
        val indentBefore = startNodeText.takeWhile { it == ' ' }.length
        val sb = StringBuilder()
        for (i in (firstEolIdx + 1) until endIdxExclusive) {
            val child = node.children[i]
            when (child.type) {
                MarkdownTokenTypes.CODE_FENCE_CONTENT -> {
                    sb.append(
                        HtmlGenerator.trimIndents(child.getTextInNode(sourceText), indentBefore),
                    )
                }
                MarkdownTokenTypes.EOL -> {
                    sb.append('\n')
                }
            }
        }
        return sb.toString()
    }

    internal fun extractIndentedCodeBlockBody(node: ASTNode, sourceText: String): String {
        var endIdxExclusive = node.children.size
        while (
            endIdxExclusive > 0 && node.children[endIdxExclusive - 1].type == MarkdownTokenTypes.EOL
        ) {
            endIdxExclusive--
        }
        val sb = StringBuilder()
        for (i in 0 until endIdxExclusive) {
            val child = node.children[i]
            when (child.type) {
                MarkdownTokenTypes.CODE_LINE -> {
                    sb.append(HtmlGenerator.trimIndents(child.getTextInNode(sourceText), 4))
                }
                MarkdownTokenTypes.EOL -> {
                    sb.append('\n')
                }
            }
        }
        return sb.toString()
    }

    internal val INLINE_FORMATTING_NODE_TYPES: Set<IElementType> =
        setOf(
            MarkdownElementTypes.STRONG,
            MarkdownElementTypes.EMPH,
            GFMElementTypes.STRIKETHROUGH,
            LavaMarkdownElementTypes.UNDERLINE,
            MarkdownElementTypes.CODE_SPAN,
            MarkdownElementTypes.INLINE_LINK,
        )

    /**
     * Extract the [MdSpanStyle] and walk/append inner content of a formatting [ASTNode] (`STRONG`,
     * `EMPH`, `STRIKETHROUGH`, `UNDERLINE`, `CODE_SPAN`, or `INLINE_LINK`).
     */
    internal fun extractFormattingNodeStyle(
        child: ASTNode,
        sourceText: String,
        appendPlain: (CharSequence) -> Unit,
        walkInner: (List<ASTNode>) -> Unit,
    ): MdSpanStyle =
        when (child.type) {
            MarkdownElementTypes.STRONG -> {
                if (child.children.size >= 4) {
                    walkInner(child.children.subList(2, child.children.size - 2))
                }
                MdSpanStyle.Bold
            }

            MarkdownElementTypes.EMPH -> {
                if (child.children.size >= 2) {
                    walkInner(child.children.subList(1, child.children.size - 1))
                }
                MdSpanStyle.Italic
            }

            GFMElementTypes.STRIKETHROUGH -> {
                walkInner(trimMatchingDelimiterChildren(child.children, GFMTokenTypes.TILDE))
                MdSpanStyle.Strikethrough
            }

            LavaMarkdownElementTypes.UNDERLINE -> {
                if (child.children.size >= 2) {
                    walkInner(child.children.subList(1, child.children.size - 1))
                }
                MdSpanStyle.Underline
            }

            MarkdownElementTypes.CODE_SPAN -> {
                appendPlain(extractCodeSpanContent(child, sourceText))
                MdSpanStyle.InlineCode
            }

            else -> {
                val linkTextNode = child.findChildOfType(MarkdownElementTypes.LINK_TEXT)
                val url =
                    child
                        .findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
                        ?.getTextInNode(sourceText)
                        ?.let { LinkMap.normalizeDestination(it, false).toString() }
                        .orEmpty()
                val title =
                    child
                        .findChildOfType(MarkdownElementTypes.LINK_TITLE)
                        ?.getTextInNode(sourceText)
                        ?.let { LinkMap.normalizeTitle(it).toString() }
                        .orEmpty()
                if (linkTextNode != null && linkTextNode.children.size >= 2) {
                    walkInner(linkTextNode.children.subList(1, linkTextNode.children.size - 1))
                }
                MdSpanStyle.Link(url, title)
            }
        }

    private fun extractRawInlineText(children: List<ASTNode>, sourceText: String): String {
        val sb = StringBuilder()
        var atLineStart = false
        for (child in children) {
            when (child.type) {
                MarkdownTokenTypes.EOL,
                MarkdownTokenTypes.HARD_LINE_BREAK -> {
                    sb.append('\n')
                    atLineStart = true
                }
                MarkdownTokenTypes.BLOCK_QUOTE -> {
                    atLineStart = true
                }
                MarkdownTokenTypes.WHITE_SPACE -> {
                    if (!atLineStart) {
                        sb.append(child.getTextInNode(sourceText))
                    }
                }
                else -> {
                    atLineStart = false
                    sb.append(child.getTextInNode(sourceText))
                }
            }
        }
        return sb.toString()
    }

    private fun extractInlinePlainTextAndSpans(
        children: List<ASTNode>,
        sourceText: String,
    ): Pair<String, List<ParsedRichSpan<MdSpan>>> {
        val sb = StringBuilder()
        val spans = mutableListOf<ParsedRichSpan<MdSpan>>()
        var atLineStart = false

        fun walk(nodes: List<ASTNode>) {
            for (child in nodes) {
                when (child.type) {
                    MarkdownTokenTypes.EOL,
                    MarkdownTokenTypes.HARD_LINE_BREAK -> {
                        sb.append('\n')
                        atLineStart = true
                    }

                    MarkdownTokenTypes.BLOCK_QUOTE -> {
                        atLineStart = true
                    }

                    MarkdownTokenTypes.WHITE_SPACE -> {
                        if (!atLineStart) {
                            sb.append(child.getTextInNode(sourceText))
                        }
                    }

                    in INLINE_FORMATTING_NODE_TYPES -> {
                        atLineStart = false
                        val start = sb.length
                        val style =
                            extractFormattingNodeStyle(
                                child = child,
                                sourceText = sourceText,
                                appendPlain = { sb.append(it) },
                                walkInner = ::walk,
                            )
                        val end = sb.length
                        if (start < end) {
                            spans.add(
                                ParsedRichSpan(
                                    start = start,
                                    end = end,
                                    attributes = MdSpan(style),
                                    expand = style.defaultExpandBehavior,
                                ),
                            )
                        }
                    }

                    else -> {
                        atLineStart = false
                        if (child.children.isEmpty()) {
                            sb.append(child.getTextInNode(sourceText))
                        } else {
                            walk(child.children)
                        }
                    }
                }
            }
        }

        walk(children)
        return sb.toString() to spans
    }

    internal fun trimMatchingDelimiterChildren(
        children: List<ASTNode>,
        delimiterType: IElementType,
    ): List<ASTNode> {
        if (children.isEmpty()) return emptyList()
        var left = 0
        var right = children.size - 1
        while (
            left < right &&
                children[left].type == delimiterType &&
                children[right].type == delimiterType
        ) {
            left++
            right--
        }
        return if (left <= right) children.subList(left, right + 1) else emptyList()
    }

    internal fun extractCodeSpanContent(codeSpanNode: ASTNode, sourceText: String): String {
        if (codeSpanNode.children.size < 2) return ""
        val raw =
            codeSpanNode.children.subList(1, codeSpanNode.children.size - 1).joinToString("") {
                it.getTextInNode(sourceText)
            }
        return if (
            raw.length >= 2 && raw.startsWith(' ') && raw.endsWith(' ') && raw.any { it != ' ' }
        ) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
    }
}

/**
 * CommonMark + GFM Markdown parser producing [MdRichText] documents and supporting transactional
 * [insertMarkdown] into an existing [MdRichTextEditor].
 */
public object MarkdownParser {

    public fun parse(replicaId: ReplicaId, markdown: String): MdRichText =
        MarkdownCodec.parse(replicaId, markdown)

    public fun parse(replicaId: String, markdown: String): MdRichText =
        MarkdownCodec.parse(replicaId, markdown)

    internal fun parseBlocks(
        markdown: String,
        parseInlines: Boolean = true,
    ): List<ParsedMarkdownBlock> = MarkdownCodec.parseBlocks(markdown, parseInlines)
}

/** Insert structured CommonMark + GFM [markdown] into this [MdRichTextEditor] at [index]. */
public fun MdRichTextEditor.insertMarkdown(index: Int, markdown: String) {
    val parsedBlocks = MarkdownCodec.parseBlocks(markdown)
    insertMarkdown(index = index, parsedBlocks = parsedBlocks)
}

/** Insert pre-parsed CommonMark + GFM [parsedBlocks] into this [MdRichTextEditor] at [index]. */
internal fun MdRichTextEditor.insertMarkdown(
    index: Int,
    parsedBlocks: List<ParsedMarkdownBlock>,
) {
    insertParsedRichBlocks(
        index = index,
        parsedBlocks = parsedBlocks,
        isEmptyDefaultBlock = { it.kind == BlockKind.Paragraph && it.wrappers.isEmpty() },
    )
}

/**
 * Extract the substring representing the initial block(s) from [text] for fast synchronous parsing.
 */
internal fun extractFirstBlockMarkdownSource(text: String): String {
    val trimmed = text.trimStart()
    if (trimmed.isEmpty()) return text
    if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
        val fence = trimmed.substring(0, 3)
        val newlineAfterOpening = text.indexOf('\n')
        if (newlineAfterOpening != -1) {
            val closeFenceIdx = text.indexOf("\n$fence", newlineAfterOpening)
            if (closeFenceIdx != -1) {
                val endOfClosingLine = text.indexOf('\n', closeFenceIdx + 1)
                return if (endOfClosingLine != -1) {
                    text.substring(0, endOfClosingLine)
                } else {
                    text
                }
            }
        }
        return text
    }
    val doubleNewline = text.indexOf("\n\n")
    if (doubleNewline != -1) {
        return text.substring(0, doubleNewline)
    }
    if (trimmed.startsWith("#")) {
        val firstNewline = text.indexOf('\n')
        if (firstNewline != -1) {
            return text.substring(0, firstNewline)
        }
    }
    return text
}

/** Insert the initial pre-parsed Markdown block and return the updated insertion cursor. */
internal fun MdRichTextEditor.insertInitialMarkdown(
    index: Int,
    firstBlock: ParsedMarkdownBlock,
    hasSubsequentBlocks: Boolean,
): Int {
    return insertInitialParsedRichBlock(
        index = index,
        firstBlock = firstBlock,
        isEmptyDefaultBlock = { it.kind == BlockKind.Paragraph && it.wrappers.isEmpty() },
        hasSubsequentBlocks = hasSubsequentBlocks,
        mergeFirstBlockWhenNonEmpty = { existing, incoming ->
            if (existing.kind == BlockKind.Paragraph && incoming.kind != BlockKind.Paragraph) {
                incoming
            } else null
        },
    )
}

/**
 * Insert subsequent pre-parsed Markdown blocks starting at [startIndex] and return the updated
 * cursor.
 */
internal fun MdRichTextEditor.insertSubsequentMarkdown(
    startIndex: Int,
    subsequentBlocks: List<ParsedMarkdownBlock>,
): Int {
    return insertSubsequentParsedRichBlocks(
        startIndex = startIndex,
        subsequentBlocks = subsequentBlocks,
    )
}

/** CommonMark + GFM Markdown serializer over [MdRichTextRope]. */
public object MarkdownSerializer {

    public fun serialize(
        rope: MdRichTextRope,
        range: IntRange = 0..<rope.length,
    ): String =
        serializeRichTextRope(
            rope = rope,
            range = range,
            markdownAttributes = { it },
            serializeInlines = ::serializeInlineSpans,
        )

    /** Shared rope-to-Markdown/MD-LD serializer over [RichTextRope]. */
    internal fun <B, S> serializeRichTextRope(
        rope: RichTextRope<B, S>,
        range: IntRange,
        markdownAttributes: (B) -> BlockAttributes,
        serializeInlines:
            (plainText: String, blockStartOffset: Int, spans: List<RichSpanRange<S>>) -> String,
        serializeCustomBlock: (attributes: B, blockPlainText: String) -> String? = { _, _ -> null },
        blockTrailingSuffix: (B) -> String = { "" },
        customSeparator: (prev: B, curr: B) -> String? = { _, _ -> null },
    ): String {
        val allBlocks = rope.blocks
        if (allBlocks.isEmpty()) return ""
        val projections =
            WrapperProjection.project(allBlocks.map { markdownAttributes(it.attributes) })

        val targetBlocks =
            if (range.first <= 0 && range.last >= rope.length - 1) {
                allBlocks
            } else {
                allBlocks.filter { b ->
                    if (b.charRange.isEmpty()) {
                        b.charRange.first in range.first..(range.last + 1)
                    } else {
                        b.charRange.last >= range.first && b.charRange.first <= range.last
                    }
                }
            }
        if (targetBlocks.isEmpty()) return ""

        // Track ordered list item counters per (depth, parentWrapperIds)
        val orderedCounters = HashMap<Pair<Int, List<WrapperId>>, Int>()
        val outputBlocks = ArrayList<String>(targetBlocks.size)

        for (block in targetBlocks) {
            val customLine = serializeCustomBlock(block.attributes, rope.text(block.charRange))
            if (customLine != null) {
                outputBlocks.add(customLine)
                continue
            }

            val mdAttrs = markdownAttributes(block.attributes)
            val proj = projections[block.blockIndex]
            val clipStart =
                if (block.charRange.isEmpty()) block.charRange.first
                else maxOf(block.charRange.first, range.first)
            val clipEndExclusive =
                if (block.charRange.isEmpty()) block.charRange.first
                else minOf(block.charRange.last + 1, range.last + 1)
            val blockPlainText =
                if (clipStart < clipEndExclusive) rope.text(clipStart..<clipEndExclusive) else ""
            val blockSpans =
                if (clipStart < clipEndExclusive) {
                    rope.spansIn(clipStart..<clipEndExclusive)
                } else {
                    emptyList()
                }

            val formattedInline = serializeInlines(blockPlainText, clipStart, blockSpans)

            // Build outer wrapper prefixes for opening line vs continuation lines
            val firstLinePrefix = StringBuilder()
            val continuationLinePrefix = StringBuilder()
            var calloutHeaderLinePrefix: String? = null

            for (step in proj.steps) {
                val depth = step.depth
                when (val w = step.wrapper) {
                    is BlockWrapper.ListItem -> {
                        if (step.opensNewContainer) {
                            val marker =
                                when (w.kind) {
                                    BlockListKind.Bullet -> "- "
                                    BlockListKind.Ordered -> {
                                        val parentIds =
                                            proj.wrappers.subList(0, depth).map { it.id }
                                        val key = depth to parentIds
                                        val nextNum =
                                            (orderedCounters[key] ?: ((w.ordinal ?: 1) - 1)) + 1
                                        orderedCounters[key] = nextNum
                                        "$nextNum. "
                                    }
                                    BlockListKind.Task ->
                                        if (w.checked == true) "- [x] " else "- [ ] "
                                }
                            firstLinePrefix.append(marker)
                            continuationLinePrefix.append(" ".repeat(marker.length))
                        } else {
                            val indent = if (w.kind == BlockListKind.Ordered) "   " else "  "
                            firstLinePrefix.append(indent)
                            continuationLinePrefix.append(indent)
                        }
                    }
                    is BlockWrapper.Blockquote -> {
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                    is BlockWrapper.Callout -> {
                        if (step.opensNewContainer) {
                            calloutHeaderLinePrefix =
                                "$firstLinePrefix> [!${w.kind.name.uppercase()}]"
                        }
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                }
            }

            // Reset ordered counters for deeper or ended lists
            val activeDepths =
                proj.steps.filter { it.wrapper is BlockWrapper.ListItem }.map { it.depth }.toSet()
            orderedCounters.keys.removeAll { (d, _) -> d !in activeDepths }

            val trailingSuffix = blockTrailingSuffix(block.attributes)
            val blockLines = mutableListOf<String>()
            if (calloutHeaderLinePrefix != null) {
                blockLines.add(calloutHeaderLinePrefix)
            }

            when (val kind = mdAttrs.kind) {
                is BlockKind.Heading -> {
                    val hashes = "#".repeat(kind.level)
                    val prefix =
                        if (calloutHeaderLinePrefix != null) continuationLinePrefix
                        else firstLinePrefix
                    blockLines.add("$prefix$hashes $formattedInline$trailingSuffix")
                }
                is BlockKind.HorizontalRule -> {
                    val prefix =
                        if (calloutHeaderLinePrefix != null) continuationLinePrefix
                        else firstLinePrefix
                    blockLines.add("${prefix}---")
                }
                is BlockKind.CodeBlock -> {
                    val firstPre =
                        if (calloutHeaderLinePrefix != null) continuationLinePrefix
                        else firstLinePrefix
                    blockLines.add("$firstPre```${kind.language}$trailingSuffix")
                    val rawLines = blockPlainText.split('\n')
                    for (codeLine in rawLines) {
                        blockLines.add("$continuationLinePrefix$codeLine")
                    }
                    blockLines.add("$continuationLinePrefix```")
                }
                else -> {
                    val lines = formattedInline.split('\n')
                    for ((lineIdx, lineStr) in lines.withIndex()) {
                        val pre =
                            if (lineIdx == 0 && calloutHeaderLinePrefix == null) firstLinePrefix
                            else continuationLinePrefix
                        val suffix = if (lineIdx == lines.lastIndex) trailingSuffix else ""
                        blockLines.add("$pre$lineStr$suffix")
                    }
                }
            }

            outputBlocks.add(blockLines.joinToString("\n"))
        }

        // Join blocks with appropriate separator (\n vs \n\n or > blank line)
        val sb = StringBuilder()
        for (i in outputBlocks.indices) {
            if (i > 0) {
                val prevBlock = targetBlocks[i - 1]
                val currBlock = targetBlocks[i]
                val currProj = projections[currBlock.blockIndex]
                val separator =
                    customSeparator(prevBlock.attributes, currBlock.attributes)
                        ?: computeBlockSeparator(
                            prevAttrs = markdownAttributes(prevBlock.attributes),
                            currAttrs = markdownAttributes(currBlock.attributes),
                            currProj = currProj,
                        )
                sb.append(separator)
            }
            sb.append(outputBlocks[i])
        }
        return sb.toString()
    }

    private fun computeBlockSeparator(
        prevAttrs: BlockAttributes,
        currAttrs: BlockAttributes,
        currProj: BlockWrapperProjection,
    ): String {
        // If continuing a Blockquote or Callout at the outermost quote depth, emit `\n>\n`
        val continuesQuote =
            currProj.steps.any {
                (it.wrapper is BlockWrapper.Blockquote || it.wrapper is BlockWrapper.Callout) &&
                    it.continuesPreceding
            }
        if (continuesQuote) {
            val quotePrefix = buildString {
                for (step in currProj.steps) {
                    if (
                        step.wrapper is BlockWrapper.Blockquote ||
                            step.wrapper is BlockWrapper.Callout
                    ) {
                        append(">")
                    }
                }
            }
            return "\n$quotePrefix\n"
        }

        // If continuing a multi-block ListItem (same WrapperId), separate with blank line `\n\n`
        val continuesListItem =
            currProj.steps.any {
                it.wrapper is BlockWrapper.ListItem && it.continuesPreceding
            }
        if (continuesListItem) {
            return "\n\n"
        }

        // Adjacent sibling list items use single `\n`; all other top-level blocks use `\n\n`
        val prevIsList = prevAttrs.wrappers.lastOrNull() is BlockWrapper.ListItem
        val currIsList = currAttrs.wrappers.lastOrNull() is BlockWrapper.ListItem
        return if (prevIsList && currIsList) "\n" else "\n\n"
    }

    internal fun serializeInlineSpans(
        plainText: String,
        blockStartOffset: Int,
        spans: List<RichSpanRange<MdSpan>>,
    ): String {
        if (plainText.isEmpty() || spans.isEmpty()) return plainText

        data class LocalSpan(
            val start: Int,
            val end: Int,
            val style: MdSpanStyle,
            val priority: Int,
        )

        val localSpans = spans.mapNotNull { s ->
            val st = (s.start - blockStartOffset).coerceIn(0, plainText.length)
            val en = (s.end - blockStartOffset).coerceIn(st, plainText.length)
            if (st < en) LocalSpan(st, en, s.payload.style, s.payload.style.priority) else null
        }
        if (localSpans.isEmpty()) return plainText

        val startsAt =
            localSpans
                .groupBy { it.start }
                .mapValues { (_, list) ->
                    // Outer spans open first (longer spans first, then lower priority number)
                    list.sortedWith(
                        compareByDescending<LocalSpan> { it.end - it.start }.thenBy { it.priority },
                    )
                }
        val endsAt =
            localSpans
                .groupBy { it.end }
                .mapValues { (_, list) ->
                    // Inner spans close first (shorter spans first, then higher priority number)
                    list.sortedWith(
                        compareBy<LocalSpan> { it.end - it.start }.thenByDescending { it.priority },
                    )
                }

        val sb = StringBuilder(plainText.length + localSpans.size * 4)
        for (i in 0..plainText.length) {
            endsAt[i]?.forEach { span ->
                sb.append(span.style.closeDelimiter())
            }
            startsAt[i]?.forEach { span ->
                sb.append(span.style.openDelimiter())
            }
            if (i < plainText.length) {
                sb.append(plainText[i])
            }
        }
        return sb.toString()
    }
}
