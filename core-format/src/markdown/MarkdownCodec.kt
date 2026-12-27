package io.github.ptitjes.lava.core.format.markdown

import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.MdRichTextEditor
import io.github.ptitjes.lava.core.text.MdRichTextRope
import io.github.ptitjes.lava.core.text.RichTextEditor
import io.github.ptitjes.lava.core.text.RichTextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.ParsedRichBlock
import io.github.ptitjes.lava.core.text.base.ParsedRichSpan
import io.github.ptitjes.lava.core.text.base.SpanRange
import io.github.ptitjes.lava.core.text.md.BlockWrapperProjection
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.md.WrapperProjection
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
    val HIGHLIGHT: IElementType = MarkdownElementType("HIGHLIGHT")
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
 * Sequential inline parser matching `<mark>...</mark>` and `<mark data-color="...">...</mark>` HTML
 * tag pairs and delegating the interior range to subsequent sequential parsers.
 */
internal class HighlightTagParser : SequentialParser {
    override fun parse(
        tokens: TokensCache,
        rangesToGlue: List<IntRange>,
    ): SequentialParser.ParsingResult {
        val result = SequentialParser.ParsingResultBuilder()
        val delegateIndices = RangesListBuilder()
        var iterator: TokensCache.Iterator = tokens.RangesListIterator(rangesToGlue)

        while (iterator.type != null) {
            if (
                iterator.type == MarkdownTokenTypes.HTML_TAG && isHighlightOpenTag(tokens, iterator)
            ) {
                val innerDelegate = RangesListBuilder()
                var probe = iterator.advance()
                var foundClose: TokensCache.Iterator? = null
                while (probe.type != null) {
                    if (
                        probe.type == MarkdownTokenTypes.HTML_TAG &&
                            isHighlightCloseTag(tokens, probe)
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
                            LavaMarkdownElementTypes.HIGHLIGHT,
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

    private fun isHighlightOpenTag(tokens: TokensCache, it: TokensCache.Iterator): Boolean =
        OPEN_TAG_REGEX.matches(tokens.originalText.subSequence(it.start, it.end))

    private fun isHighlightCloseTag(tokens: TokensCache, it: TokensCache.Iterator): Boolean =
        tokens.originalText
            .subSequence(it.start, it.end)
            .contentEquals("</mark>", ignoreCase = true)

    companion object {
        private val OPEN_TAG_REGEX =
            Regex("""^<mark(?:\s+data-color="([a-zA-Z]+)")?\s*>$""", RegexOption.IGNORE_CASE)

        fun parseColorFromOpenTag(tagText: CharSequence): MdHighlightColor {
            val match = OPEN_TAG_REGEX.matchEntire(tagText) ?: return MdHighlightColor.Yellow
            val colorName = match.groupValues.getOrNull(1).orEmpty()
            if (colorName.isEmpty()) return MdHighlightColor.Yellow
            return MdHighlightColor.entries.firstOrNull {
                it.name.equals(colorName, ignoreCase = true)
            } ?: MdHighlightColor.Yellow
        }
    }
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
                    HighlightTagParser(),
                    ImageParser(),
                    InlineLinkParser(),
                    EmphasisLikeParser(EmphStrongDelimiterParser(), StrikeThroughDelimiterParser()),
                )
        }
}

internal typealias ParsedMarkdownBlock = ParsedRichBlock<MdBlock, MdSpan>

internal val MdSpanStyle.priority: Int
    get() =
        when (this) {
            is MdSpanStyle.Link -> 1
            MdSpanStyle.Bold -> 2
            MdSpanStyle.Italic -> 3
            MdSpanStyle.Strikethrough -> 4
            MdSpanStyle.Underline -> 5
            is MdSpanStyle.Highlight -> 5
            MdSpanStyle.InlineCode -> 6
        }

internal fun MdSpanStyle.openDelimiter(): String =
    when (this) {
        MdSpanStyle.Bold -> "**"
        MdSpanStyle.Italic -> "*"
        MdSpanStyle.Strikethrough -> "~~"
        MdSpanStyle.Underline -> "<u>"
        is MdSpanStyle.Highlight ->
            if (color == MdHighlightColor.Yellow) {
                "<mark>"
            } else {
                "<mark data-color=\"${color.name.lowercase()}\">"
            }
        MdSpanStyle.InlineCode -> "`"
        is MdSpanStyle.Link -> "["
    }

internal fun MdSpanStyle.closeDelimiter(): String =
    when (this) {
        MdSpanStyle.Bold -> "**"
        MdSpanStyle.Italic -> "*"
        MdSpanStyle.Strikethrough -> "~~"
        MdSpanStyle.Underline -> "</u>"
        is MdSpanStyle.Highlight -> "</mark>"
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
    if (parsedBlocks.isEmpty()) return
    updateBlock(BlockId.HEAD, parsedBlocks.first().block)
    insertRichBlocks(
        index = 0,
        blocks = parsedBlocks,
        splitBeforeFirstBlock = false,
    )
}

/** Insert [parsedBlocks] into an existing [RichTextEditor] at [index]. */
internal fun <B, S> RichTextEditor<B, S>.insertParsedRichBlocks(
    index: Int,
    parsedBlocks: List<ParsedRichBlock<B, S>>,
    isEmptyDefaultBlock: (B) -> Boolean,
    mergeFirstBlockWhenNonEmpty: ((existing: B, incoming: B) -> B?)? = null,
) {
    if (parsedBlocks.isEmpty()) return
    val cursor = index.coerceIn(0, length)
    val firstBlock = parsedBlocks.first()
    val startBlock = blockAt(cursor)
    val startBlockWasEmptyParagraph =
        startBlock.charRange.isEmpty() && isEmptyDefaultBlock(startBlock.attributes)

    if (
        startBlockWasEmptyParagraph ||
            (parsedBlocks.size > 1 && cursor == startBlock.charRange.first)
    ) {
        updateBlock(startBlock.id, firstBlock.block)
    } else if (mergeFirstBlockWhenNonEmpty != null) {
        val merged = mergeFirstBlockWhenNonEmpty(startBlock.attributes, firstBlock.block)
        if (merged != null) {
            updateBlock(startBlock.id, merged)
        }
    }

    insertRichBlocks(
        index = cursor,
        blocks = parsedBlocks,
        splitBeforeFirstBlock = false,
    )
}

/**
 * Stage 2 CommonMark + GFM Markdown Codec (`lava:type:markdown`) powered by
 * `org.jetbrains:markdown` with [LavaGfmFlavourDescriptor] for parsing and a rope-native serializer
 * for [MdRichTextRope].
 */
public object MarkdownCodec {

    private val flavour = LavaGfmFlavourDescriptor()

    public fun parse(replicaId: ReplicaId, markdown: String): MdRichText {
        val doc = MdRichText(replicaId)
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

    public fun parseBlocks(
        markdown: String,
        parseInlines: Boolean = true,
    ): List<ParsedMarkdownBlock> =
        parseRichBlocks(
            text = markdown,
            flavour = flavour,
            buildLeafBlock = { kind, wrappers, plainText ->
                ParsedRichBlock(
                    block = MdBlock(kind = kind, wrappers = wrappers),
                    plainText = plainText,
                    inlineSpans = emptyList(),
                )
            },
            buildCodeFenceBlock = { rawInfo, codeText, wrappers ->
                ParsedRichBlock(
                    block = MdBlock(kind = MdBlockKind.CodeBlock(rawInfo), wrappers = wrappers),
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
                    block = MdBlock(kind = kind, wrappers = wrappers),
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
            (
                kind: MdBlockKind,
                wrappers: List<MdBlockWrapper>,
                plainText: String,
            ) -> ParsedRichBlock<
                    B,
                    S,
                >,
        buildCodeFenceBlock:
            (rawInfo: String, codeText: String, wrappers: List<MdBlockWrapper>) -> ParsedRichBlock<
                    B,
                    S,
                >,
        buildInlineBlock:
            (
                kind: MdBlockKind,
                wrappers: List<MdBlockWrapper>,
                trimmedChildren: List<ASTNode>,
                sourceText: String,
            ) -> ParsedRichBlock<B, S>,
        onCustomBlockNode:
            (
                node: ASTNode,
                wrappers: List<MdBlockWrapper>,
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

        fun visitBlockNode(node: ASTNode, activeWrappers: List<MdBlockWrapper>) {
            when (node.type) {
                MarkdownElementTypes.MARKDOWN_FILE,
                MarkdownElementTypes.UNORDERED_LIST,
                MarkdownElementTypes.ORDERED_LIST -> {
                    for (child in node.children) {
                        visitBlockNode(child, activeWrappers)
                    }
                }

                MarkdownElementTypes.BLOCK_QUOTE -> {
                    val wrapper = MdBlockWrapper.Blockquote(id = WrapperId.random())
                    val nextWrappers = activeWrappers + wrapper
                    val countBefore = blocks.size
                    for (child in node.children) {
                        visitBlockNode(child, nextWrappers)
                    }
                    if (blocks.size == countBefore) {
                        blocks.add(buildLeafBlock(MdBlockKind.Paragraph, nextWrappers, ""))
                    }
                }

                GFMElementTypes.ALERT -> {
                    val calloutKind = extractCalloutKind(node, normalized)
                    val wrapper =
                        MdBlockWrapper.Callout(id = WrapperId.random(), kind = calloutKind)
                    val nextWrappers = activeWrappers + wrapper
                    val countBefore = blocks.size
                    for (child in node.children) {
                        if (child.type != GFMTokenTypes.ALERT_TITLE) {
                            visitBlockNode(child, nextWrappers)
                        }
                    }
                    if (blocks.size == countBefore) {
                        blocks.add(buildLeafBlock(MdBlockKind.Paragraph, nextWrappers, ""))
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
                        blocks.add(buildLeafBlock(MdBlockKind.Paragraph, nextWrappers, ""))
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
                            MdBlockKind.Heading(level),
                            activeWrappers,
                            trimmedChildren,
                            normalized,
                        ),
                    )
                }

                MarkdownTokenTypes.HORIZONTAL_RULE -> {
                    blocks.add(buildLeafBlock(MdBlockKind.HorizontalRule, activeWrappers, ""))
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
                    blocks.add(buildLeafBlock(MdBlockKind.CodeBlock(""), activeWrappers, codeText))
                }

                MarkdownElementTypes.PARAGRAPH -> {
                    val trimmedChildren = trimInlineChildren(node.children)
                    blocks.add(
                        buildInlineBlock(
                            MdBlockKind.Paragraph,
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

    internal fun extractCalloutKind(alertNode: ASTNode, sourceText: String): MdCalloutKind {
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
            "TIP" -> MdCalloutKind.Tip
            "INFO",
            "IMPORTANT" -> MdCalloutKind.Info
            "WARNING" -> MdCalloutKind.Warning
            "DANGER",
            "CAUTION" -> MdCalloutKind.Danger
            else -> MdCalloutKind.Note
        }
    }

    internal fun extractListItemWrapper(
        listItemNode: ASTNode,
        sourceText: String,
    ): MdBlockWrapper.ListItem {
        val checkBoxNode = listItemNode.findChildOfType(GFMTokenTypes.CHECK_BOX)
        if (checkBoxNode != null) {
            val checked = checkBoxNode.getTextInNode(sourceText).contains('x', ignoreCase = true)
            return MdBlockWrapper.ListItem(
                id = WrapperId.random(),
                kind = MdListKind.Task,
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
            return MdBlockWrapper.ListItem(
                id = WrapperId.random(),
                kind = MdListKind.Ordered,
                checked = null,
                ordinal = ord,
            )
        }
        return MdBlockWrapper.ListItem(
            id = WrapperId.random(),
            kind = MdListKind.Bullet,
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
            LavaMarkdownElementTypes.HIGHLIGHT,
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

            LavaMarkdownElementTypes.HIGHLIGHT ->
                extractHighlightStyle(child, sourceText, walkInner)

            MarkdownElementTypes.CODE_SPAN -> {
                appendPlain(extractCodeSpanContent(child, sourceText))
                MdSpanStyle.InlineCode
            }

            else -> extractInlineLinkStyle(child, sourceText, walkInner)
        }

    private fun extractHighlightStyle(
        child: ASTNode,
        sourceText: String,
        walkInner: (List<ASTNode>) -> Unit,
    ): MdSpanStyle.Highlight {
        val color =
            child.children
                .firstOrNull()
                ?.getTextInNode(sourceText)
                ?.let(HighlightTagParser::parseColorFromOpenTag) ?: MdHighlightColor.Yellow
        if (child.children.size >= 2) {
            walkInner(child.children.subList(1, child.children.size - 1))
        }
        return MdSpanStyle.Highlight(color)
    }

    private fun extractInlineLinkStyle(
        child: ASTNode,
        sourceText: String,
        walkInner: (List<ASTNode>) -> Unit,
    ): MdSpanStyle.Link {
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
        return MdSpanStyle.Link(url, title)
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
public fun MdRichTextEditor.insertMarkdown(
    index: Int,
    parsedBlocks: List<ParsedMarkdownBlock>,
) {
    insertParsedRichBlocks(
        index = index,
        parsedBlocks = parsedBlocks,
        isEmptyDefaultBlock = { it.kind == MdBlockKind.Paragraph && it.wrappers.isEmpty() },
        mergeFirstBlockWhenNonEmpty = { existing, incoming ->
            if (existing.kind == MdBlockKind.Paragraph && incoming.kind != MdBlockKind.Paragraph) {
                incoming
            } else null
        },
    )
}

/** CommonMark + GFM Markdown serializer over [MdRichTextRope]. */
internal object MarkdownSerializer {

    private const val LIST_INDENT = "    "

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
        markdownAttributes: (B) -> MdBlock,
        serializeInlines:
            (plainText: String, blockStartOffset: Int, spans: List<SpanRange<S>>) -> String,
        serializeCustomBlock: (attributes: B, blockPlainText: String) -> String? = { _, _ -> null },
        blockTrailingSuffix: (B) -> String = { "" },
        customSeparator: (prev: B, curr: B) -> String? = { _, _ -> null },
    ): String {
        val allBlocks = rope.blocks
        if (allBlocks.isEmpty()) return ""
        val projections =
            WrapperProjection.project(allBlocks.map { markdownAttributes(it.attributes) })

        val rangeEndExclusiveMax = safeEndExclusive(range)
        val targetBlocks =
            if (range.first <= 0 && range.last >= rope.length - 1) {
                allBlocks
            } else {
                allBlocks.filter { b ->
                    if (b.charRange.isEmpty()) {
                        b.charRange.first in range.first..rangeEndExclusiveMax
                    } else {
                        b.charRange.last >= range.first && b.charRange.first <= range.last
                    }
                }
            }
        if (targetBlocks.isEmpty()) return ""

        // Fetch full range text and all intersecting spans once instead of per block, because
        // per-block rope.text / rope.spansIn repeatedly combine RichTextMetric ID sets across
        // nodes.
        val rangeStart = if (range.isEmpty()) 0 else range.first.coerceIn(0, rope.length)
        val rangeEndExclusive =
            if (range.isEmpty()) 0 else rangeEndExclusiveMax.coerceIn(rangeStart, rope.length)
        val fullText =
            if (rangeStart < rangeEndExclusive) rope.text(rangeStart..<rangeEndExclusive) else ""
        val spansByBlock =
            bucketSpansByBlock(
                targetBlocks = targetBlocks,
                rangeStart = rangeStart,
                rangeEndExclusive = rangeEndExclusive,
                allSpans = rope.spansIn(range),
            )

        // Track ordered list item counters per (depth, parentWrapperIds)
        val orderedCounters = HashMap<Pair<Int, List<WrapperId>>, Int>()
        val outputBlocks = ArrayList<String>(targetBlocks.size)

        for ((targetIdx, block) in targetBlocks.withIndex()) {
            val isEmptyBlock = block.charRange.isEmpty()
            val blockEndExclusive =
                if (isEmptyBlock) block.charRange.first else safeEndExclusive(block.charRange)
            val clipStart =
                if (isEmptyBlock) block.charRange.first
                else maxOf(block.charRange.first, rangeStart)
            val clipEndExclusive =
                if (isEmptyBlock) block.charRange.first
                else minOf(blockEndExclusive, rangeEndExclusive)
            val blockPlainText = sliceFromRange(fullText, rangeStart, clipStart, clipEndExclusive)
            val customInputText =
                when {
                    isEmptyBlock -> ""
                    block.charRange.first >= rangeStart && blockEndExclusive <= rangeEndExclusive ->
                        sliceFromRange(
                            fullText,
                            rangeStart,
                            block.charRange.first,
                            blockEndExclusive,
                        )
                    else -> rope.text(block.charRange)
                }
            val customLine = serializeCustomBlock(block.attributes, customInputText)
            if (customLine != null) {
                outputBlocks.add(customLine)
                continue
            }

            val mdAttrs = markdownAttributes(block.attributes)
            val proj = projections[block.blockIndex]
            val blockSpans =
                if (clipStart < clipEndExclusive) {
                    spansByBlock[targetIdx].orEmpty()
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
                    is MdBlockWrapper.ListItem -> {
                        if (step.opensNewContainer) {
                            val marker =
                                when (w.kind) {
                                    MdListKind.Bullet -> "- "
                                    MdListKind.Ordered -> {
                                        val parentIds =
                                            proj.wrappers.subList(0, depth).map { it.id }
                                        val key = depth to parentIds
                                        val nextNum =
                                            (orderedCounters[key] ?: ((w.ordinal ?: 1) - 1)) + 1
                                        orderedCounters[key] = nextNum
                                        "$nextNum. "
                                    }
                                    MdListKind.Task -> if (w.checked == true) "- [x] " else "- [ ] "
                                }
                            firstLinePrefix.append(marker)
                            continuationLinePrefix.append(" ".repeat(marker.length))
                        } else {
                            firstLinePrefix.append(LIST_INDENT)
                            continuationLinePrefix.append(LIST_INDENT)
                        }
                    }
                    is MdBlockWrapper.Blockquote -> {
                        firstLinePrefix.append("> ")
                        continuationLinePrefix.append("> ")
                    }
                    is MdBlockWrapper.Callout -> {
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
                proj.steps.filter { it.wrapper is MdBlockWrapper.ListItem }.map { it.depth }.toSet()
            orderedCounters.keys.removeAll { (d, _) -> d !in activeDepths }

            val trailingSuffix = blockTrailingSuffix(block.attributes)
            val blockLines = mutableListOf<String>()
            if (calloutHeaderLinePrefix != null) {
                blockLines.add(calloutHeaderLinePrefix)
            }

            when (val kind = mdAttrs.kind) {
                is MdBlockKind.Heading -> {
                    val hashes = "#".repeat(kind.level)
                    val prefix =
                        if (calloutHeaderLinePrefix != null) continuationLinePrefix
                        else firstLinePrefix
                    blockLines.add("$prefix$hashes $formattedInline$trailingSuffix")
                }
                is MdBlockKind.HorizontalRule -> {
                    val prefix =
                        if (calloutHeaderLinePrefix != null) continuationLinePrefix
                        else firstLinePrefix
                    blockLines.add("${prefix}---")
                }
                is MdBlockKind.CodeBlock -> {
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

    private class ClippedBlock(
        val targetIndex: Int,
        val start: Int,
        val endExclusive: Int,
    )

    private fun safeEndExclusive(range: IntRange): Int =
        if (range.last == Int.MAX_VALUE) Int.MAX_VALUE else range.last + 1

    private fun sliceFromRange(
        fullText: String,
        rangeStart: Int,
        start: Int,
        endExclusive: Int,
    ): String =
        if (start < endExclusive) {
            fullText.substring(start - rangeStart, endExclusive - rangeStart)
        } else {
            ""
        }

    private fun <B, S> bucketSpansByBlock(
        targetBlocks: List<BlockRange<B>>,
        rangeStart: Int,
        rangeEndExclusive: Int,
        allSpans: List<SpanRange<S>>,
    ): Array<MutableList<SpanRange<S>>?> {
        val buckets = arrayOfNulls<MutableList<SpanRange<S>>>(targetBlocks.size)
        if (allSpans.isEmpty() || targetBlocks.isEmpty()) return buckets
        val clippedBlocks = collectClippedBlocks(targetBlocks, rangeStart, rangeEndExclusive)
        if (clippedBlocks.isEmpty()) return buckets

        for (span in allSpans) {
            val isEmptySpan = span.start == span.end
            var idx = firstOverlappingBlockIndex(clippedBlocks, span.start)
            while (idx < clippedBlocks.size) {
                val block = clippedBlocks[idx]
                if (if (isEmptySpan) block.start > span.start else block.start >= span.end) break
                val list =
                    buckets[block.targetIndex]
                        ?: ArrayList<SpanRange<S>>().also { buckets[block.targetIndex] = it }
                list.add(span)
                idx++
            }
        }
        return buckets
    }

    private fun <B> collectClippedBlocks(
        targetBlocks: List<BlockRange<B>>,
        rangeStart: Int,
        rangeEndExclusive: Int,
    ): List<ClippedBlock> {
        val clipped = ArrayList<ClippedBlock>(targetBlocks.size)
        for (i in targetBlocks.indices) {
            val charRange = targetBlocks[i].charRange
            if (charRange.isEmpty()) continue
            val clipStart = maxOf(charRange.first, rangeStart)
            val clipEndExclusive = minOf(safeEndExclusive(charRange), rangeEndExclusive)
            if (clipStart < clipEndExclusive) {
                clipped.add(ClippedBlock(i, clipStart, clipEndExclusive))
            }
        }
        return clipped
    }

    private fun firstOverlappingBlockIndex(
        clippedBlocks: List<ClippedBlock>,
        spanStart: Int,
    ): Int {
        var lo = 0
        var hi = clippedBlocks.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (clippedBlocks[mid].endExclusive <= spanStart) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        return lo
    }

    private fun computeBlockSeparator(
        prevAttrs: MdBlock,
        currAttrs: MdBlock,
        currProj: BlockWrapperProjection,
    ): String {
        // If continuing a Blockquote or Callout at the outermost quote depth, emit `\n>\n`
        val continuesQuote =
            currProj.steps.any {
                (it.wrapper is MdBlockWrapper.Blockquote || it.wrapper is MdBlockWrapper.Callout) &&
                    it.continuesPreceding
            }
        if (continuesQuote) {
            val quotePrefix = buildString {
                for (step in currProj.steps) {
                    if (
                        step.wrapper is MdBlockWrapper.Blockquote ||
                            step.wrapper is MdBlockWrapper.Callout
                    ) {
                        append(">")
                    }
                }
            }
            return "\n$quotePrefix\n"
        }

        // If continuing a multi-block ListItem (same WrapperId), separate with blank line `\n\n`.
        // A newly opened nested ListItem inside a continuing outer ListItem uses a single `\n`.
        val lastStep = currProj.steps.lastOrNull()
        val opensNewListItem =
            lastStep?.wrapper is MdBlockWrapper.ListItem && lastStep.opensNewContainer
        val continuesListItem =
            !opensNewListItem &&
                currProj.steps.any {
                    it.wrapper is MdBlockWrapper.ListItem && it.continuesPreceding
                }
        if (continuesListItem) {
            return "\n\n"
        }

        // Adjacent sibling list items use single `\n`; all other top-level blocks use `\n\n`
        val prevIsList = prevAttrs.wrappers.lastOrNull() is MdBlockWrapper.ListItem
        val currIsList = currAttrs.wrappers.lastOrNull() is MdBlockWrapper.ListItem
        return if (prevIsList && currIsList) "\n" else "\n\n"
    }

    internal fun serializeInlineSpans(
        plainText: String,
        blockStartOffset: Int,
        spans: List<SpanRange<MdSpan>>,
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
