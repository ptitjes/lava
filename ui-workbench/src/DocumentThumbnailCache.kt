@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.text.base.ParsedRichSpan
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.md.WrapperStepProjection
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography

internal const val DEFAULT_THUMBNAIL_CACHE_MAX_ENTRIES = 64

internal data class ThumbnailInlineSpan(
    val start: Int,
    val end: Int,
    val style: MdSpanStyle? = null,
    val semanticRole: MdLdSemanticRole? = null,
)

internal sealed interface ThumbnailGutter {
    data object BlockquoteSpacer : ThumbnailGutter

    data class ListIndentSpacer(val depth: Int) : ThumbnailGutter

    data object ListContinuationSpacer : ThumbnailGutter

    data object BulletMarker : ThumbnailGutter

    data class OrderedMarker(val ordinal: Int) : ThumbnailGutter

    data class TaskMarker(val isChecked: Boolean) : ThumbnailGutter
}

internal class ThumbnailBlock(
    val kind: MdBlockKind,
    val plainText: String,
    val inlineSpans: List<ThumbnailInlineSpan>,
    val openedCallout: MdCalloutKind?,
    val activeCallout: MdCalloutKind?,
    val blockquoteDepths: List<Int>,
    val gutters: List<ThumbnailGutter>,
    val isQuoteOnly: Boolean,
    val hasWrappers: Boolean,
)

internal class PreparedThumbnailBlock(
    val block: ThumbnailBlock,
    val annotated: AnnotatedString?,
)

internal class ParsedThumbnailDocument(
    val sourceText: String,
    val sourceHash: Int,
    val docTypeId: String?,
    val blocks: List<ThumbnailBlock>,
) {
    fun matches(previewText: String, docTypeId: String?): Boolean =
        this.docTypeId == docTypeId &&
            (sourceText === previewText ||
                (sourceHash == previewText.hashCode() && sourceText == previewText))
}

internal class PreparedThumbnailDocument(
    val parsed: ParsedThumbnailDocument,
    val colors: LavaColors,
    val typography: LavaTypography,
    val blocks: List<PreparedThumbnailBlock>,
)

internal class ThumbnailStylePalette(
    val compact: Boolean,
    val scale: Float,
    val blockSpacing: Dp,
    val quoteStepWidth: Dp,
    val quoteBarWidth: Dp,
    val quoteBarColor: Color,
    val paragraphStyle: TextStyle,
    val quoteParagraphStyle: TextStyle,
    val headingStyles: List<TextStyle>,
    val codeStyle: TextStyle,
    val codeBackgroundColor: Color,
    val codeHorizontalPadding: Dp,
    val codeVerticalPadding: Dp,
    val codeShape: RoundedCornerShape,
    val hrColor: Color,
    val hrPaddingVertical: Dp,
    val hrHeight: Dp,
    val calloutBorderWidth: Dp,
    val calloutPadding: Dp,
    val calloutShape: RoundedCornerShape,
    val calloutHeaderStyles: Map<MdCalloutKind, TextStyle>,
    val calloutAccentColors: Map<MdCalloutKind, Color>,
    val calloutBackgroundColors: Map<MdCalloutKind, Color>,
    val calloutBorderColors: Map<MdCalloutKind, Color>,
    val markerGap: Dp,
    val continuationSpacerWidth: Dp,
    val bulletDotSize: Dp,
    val bulletTopPadding: Dp,
    val bulletColor: Color,
    val orderedMarkerStyle: TextStyle,
    val taskBoxSize: Dp,
    val taskTopPadding: Dp,
    val taskBorderWidth: Dp,
    val taskCheckedColor: Color,
    val taskUncheckedColor: Color,
    val taskShape: RoundedCornerShape,
    val skeletonBarColor: Color,
    val skeletonBarHeight: Dp,
    val skeletonSpacing: Dp,
    val skeletonShape: RoundedCornerShape,
) {
    fun headingStyle(level: Int): TextStyle {
        val index = (level - 1).coerceIn(0, headingStyles.lastIndex)
        return headingStyles[index]
    }

    companion object {
        fun create(
            colors: LavaColors,
            typography: LavaTypography,
            compact: Boolean,
        ): ThumbnailStylePalette {
            val dims = if (compact) COMPACT_DIMS else REGULAR_DIMS
            val baseFontSize = typography.labelSmall.fontSize * dims.scale
            val callouts = buildThumbnailCalloutPalette(colors, typography, baseFontSize)
            val textStyles = buildThumbnailTextStyles(colors, typography, baseFontSize)
            return ThumbnailStylePalette(
                compact = compact,
                scale = dims.scale,
                blockSpacing = dims.blockSpacing,
                quoteStepWidth = dims.quoteStepWidth,
                quoteBarWidth = dims.quoteBarWidth,
                quoteBarColor = colors.accentPrimary.copy(alpha = 0.6f),
                paragraphStyle = textStyles.paragraph,
                quoteParagraphStyle = textStyles.quoteParagraph,
                headingStyles = textStyles.headings,
                codeStyle = textStyles.code,
                codeBackgroundColor = colors.surfaceElevated,
                codeHorizontalPadding = dims.codeHorizontalPadding,
                codeVerticalPadding = dims.codeVerticalPadding,
                codeShape = dims.codeShape,
                hrColor = colors.borderDefault,
                hrPaddingVertical = dims.hrPaddingVertical,
                hrHeight = dims.hrHeight,
                calloutBorderWidth = dims.calloutBorderWidth,
                calloutPadding = dims.calloutPadding,
                calloutShape = dims.calloutShape,
                calloutHeaderStyles = callouts.headerStyles,
                calloutAccentColors = callouts.accentColors,
                calloutBackgroundColors = callouts.backgroundColors,
                calloutBorderColors = callouts.borderColors,
                markerGap = dims.markerGap,
                continuationSpacerWidth = dims.continuationSpacerWidth,
                bulletDotSize = dims.bulletDotSize,
                bulletTopPadding = dims.bulletTopPadding,
                bulletColor = colors.textMuted,
                orderedMarkerStyle = textStyles.orderedMarker,
                taskBoxSize = dims.taskBoxSize,
                taskTopPadding = dims.taskTopPadding,
                taskBorderWidth = dims.taskBorderWidth,
                taskCheckedColor = colors.accentPrimary,
                taskUncheckedColor = colors.textMuted,
                taskShape = dims.taskShape,
                skeletonBarColor = colors.borderSubtle.copy(alpha = 0.75f),
                skeletonBarHeight = dims.skeletonBarHeight,
                skeletonSpacing = dims.skeletonSpacing,
                skeletonShape = dims.skeletonShape,
            )
        }
    }
}

private class ThumbnailCalloutPalette(
    val accentColors: Map<MdCalloutKind, Color>,
    val headerStyles: Map<MdCalloutKind, TextStyle>,
    val backgroundColors: Map<MdCalloutKind, Color>,
    val borderColors: Map<MdCalloutKind, Color>,
)

private class ThumbnailTextStyles(
    val paragraph: TextStyle,
    val quoteParagraph: TextStyle,
    val headings: List<TextStyle>,
    val code: TextStyle,
    val orderedMarker: TextStyle,
)

private fun buildThumbnailCalloutPalette(
    colors: LavaColors,
    typography: LavaTypography,
    baseFontSize: TextUnit,
): ThumbnailCalloutPalette {
    val headerFontSize = baseFontSize * 0.85f
    val accentColors =
        MdCalloutKind.entries.associateWith { kind -> thumbnailCalloutAccentColor(kind, colors) }
    val headerStyles =
        MdCalloutKind.entries.associateWith { kind ->
            typography.labelSmall.copy(
                fontSize = headerFontSize,
                lineHeight = headerFontSize * 1.2f,
                fontWeight = FontWeight.Bold,
                color = accentColors.getValue(kind),
            )
        }
    return ThumbnailCalloutPalette(
        accentColors = accentColors,
        headerStyles = headerStyles,
        backgroundColors = accentColors.mapValues { (_, color) -> color.copy(alpha = 0.08f) },
        borderColors = accentColors.mapValues { (_, color) -> color.copy(alpha = 0.3f) },
    )
}

private fun buildThumbnailTextStyles(
    colors: LavaColors,
    typography: LavaTypography,
    baseFontSize: TextUnit,
): ThumbnailTextStyles {
    val codeFontSize = baseFontSize * 0.92f
    return ThumbnailTextStyles(
        paragraph =
            typography.labelSmall.copy(
                fontSize = baseFontSize,
                lineHeight = baseFontSize * 1.25f,
                fontStyle = FontStyle.Normal,
                color = colors.textPrimary.copy(alpha = 0.78f),
            ),
        quoteParagraph =
            typography.labelSmall.copy(
                fontSize = baseFontSize,
                lineHeight = baseFontSize * 1.25f,
                fontStyle = FontStyle.Italic,
                color = colors.textSecondary,
            ),
        headings = buildThumbnailHeadingStyles(typography, colors, baseFontSize),
        code =
            typography.codeMono.copy(
                fontSize = codeFontSize,
                lineHeight = codeFontSize * 1.3f,
                color = colors.textSecondary,
            ),
        orderedMarker =
            typography.labelSmall.copy(
                fontSize = baseFontSize,
                lineHeight = baseFontSize * 1.25f,
                fontWeight = FontWeight.Medium,
                color = colors.textMuted,
            ),
    )
}

private data class ThumbnailDimensions(
    val scale: Float,
    val blockSpacing: Dp,
    val quoteStepWidth: Dp,
    val quoteBarWidth: Dp,
    val codeHorizontalPadding: Dp,
    val codeVerticalPadding: Dp,
    val codeShape: RoundedCornerShape,
    val hrPaddingVertical: Dp,
    val hrHeight: Dp,
    val calloutBorderWidth: Dp,
    val calloutPadding: Dp,
    val calloutShape: RoundedCornerShape,
    val markerGap: Dp,
    val continuationSpacerWidth: Dp,
    val bulletDotSize: Dp,
    val bulletTopPadding: Dp,
    val taskBoxSize: Dp,
    val taskTopPadding: Dp,
    val taskBorderWidth: Dp,
    val taskShape: RoundedCornerShape,
    val skeletonBarHeight: Dp,
    val skeletonSpacing: Dp,
    val skeletonShape: RoundedCornerShape,
)

private val SHARED_CODE_SHAPE = RoundedCornerShape(2.dp)
private val SHARED_TASK_SHAPE = RoundedCornerShape(1.dp)
private val SHARED_SKELETON_SHAPE = RoundedCornerShape(2.dp)

private val COMPACT_DIMS =
    ThumbnailDimensions(
        scale = 0.42f,
        blockSpacing = 1.dp,
        quoteStepWidth = 4.dp,
        quoteBarWidth = 1.dp,
        codeHorizontalPadding = 2.dp,
        codeVerticalPadding = 1.dp,
        codeShape = SHARED_CODE_SHAPE,
        hrPaddingVertical = 2.dp,
        hrHeight = 0.5.dp,
        calloutBorderWidth = 0.5.dp,
        calloutPadding = 2.dp,
        calloutShape = RoundedCornerShape(2.dp),
        markerGap = 2.dp,
        continuationSpacerWidth = 4.dp,
        bulletDotSize = 2.dp,
        bulletTopPadding = 2.dp,
        taskBoxSize = 3.dp,
        taskTopPadding = 1.5.dp,
        taskBorderWidth = 0.5.dp,
        taskShape = SHARED_TASK_SHAPE,
        skeletonBarHeight = 3.dp,
        skeletonSpacing = 3.dp,
        skeletonShape = SHARED_SKELETON_SHAPE,
    )

private val REGULAR_DIMS =
    ThumbnailDimensions(
        scale = 0.58f,
        blockSpacing = 2.dp,
        quoteStepWidth = 6.dp,
        quoteBarWidth = 2.dp,
        codeHorizontalPadding = 3.dp,
        codeVerticalPadding = 2.dp,
        codeShape = SHARED_CODE_SHAPE,
        hrPaddingVertical = 3.dp,
        hrHeight = 1.dp,
        calloutBorderWidth = 1.dp,
        calloutPadding = 3.dp,
        calloutShape = RoundedCornerShape(3.dp),
        markerGap = 3.dp,
        continuationSpacerWidth = 6.dp,
        bulletDotSize = 3.dp,
        bulletTopPadding = 3.dp,
        taskBoxSize = 5.dp,
        taskTopPadding = 2.dp,
        taskBorderWidth = 0.75.dp,
        taskShape = SHARED_TASK_SHAPE,
        skeletonBarHeight = 5.dp,
        skeletonSpacing = 5.dp,
        skeletonShape = SHARED_SKELETON_SHAPE,
    )

private fun buildThumbnailHeadingStyles(
    typography: LavaTypography,
    colors: LavaColors,
    baseFontSize: TextUnit,
): List<TextStyle> {
    val factors = floatArrayOf(1.25f, 1.15f, 1.08f, 1.0f)
    return factors.map { headingFactor ->
        val fontSize = baseFontSize * headingFactor
        typography.labelSmall.copy(
            fontSize = fontSize,
            lineHeight = fontSize * 1.25f,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
        )
    }
}

/**
 * Main-thread bounded LRU cache of parsed and theme-styled document thumbnails.
 *
 * Lives above [OpenedDocumentsOverviewSheet] (in `CompactWorkbenchShell`) so repeated sheet
 * open/close cycles, group expansions, scrolling, and drag overlays reuse prepared blocks and
 * [AnnotatedString]s without reparsing Markdown/MD-LD documents.
 */
internal class ThumbnailDocumentCache(
    private val maxEntries: Int = DEFAULT_THUMBNAIL_CACHE_MAX_ENTRIES,
) {
    private val entries = LinkedHashMap<String, PreparedThumbnailDocument>()
    private var paletteColors: LavaColors? = null
    private var paletteTypography: LavaTypography? = null
    private var compactPalette: ThumbnailStylePalette? = null
    private var regularPalette: ThumbnailStylePalette? = null

    fun getEntry(docId: String): PreparedThumbnailDocument? = entries[docId]

    fun hasParsedDocument(docId: String): Boolean = entries.containsKey(docId)

    fun needsWarm(
        docId: String,
        previewText: String,
        docTypeId: String?,
        colors: LavaColors,
        typography: LavaTypography,
    ): Boolean {
        val existing = entries[docId] ?: return true
        return !existing.parsed.matches(previewText = previewText, docTypeId = docTypeId) ||
            existing.colors != colors ||
            existing.typography != typography
    }

    fun getOrCompute(
        docId: String?,
        previewText: String,
        docTypeId: String?,
        colors: LavaColors,
        typography: LavaTypography,
    ): List<PreparedThumbnailBlock> {
        if (docId == null) {
            return prepareThumbnailDocument(
                    previewText = previewText,
                    docTypeId = docTypeId,
                    colors = colors,
                    typography = typography,
                )
                .blocks
        }

        val existing = entries[docId]
        if (
            existing != null &&
                existing.parsed.matches(previewText = previewText, docTypeId = docTypeId) &&
                existing.colors == colors &&
                existing.typography == typography
        ) {
            touch(docId, existing)
            return existing.blocks
        }

        val reusableParsed =
            existing?.parsed?.takeIf {
                it.matches(previewText = previewText, docTypeId = docTypeId)
            }
        val prepared =
            prepareThumbnailDocument(
                previewText = previewText,
                docTypeId = docTypeId,
                colors = colors,
                typography = typography,
                existingParsed = reusableParsed,
            )
        putPrepared(docId, prepared)
        return prepared.blocks
    }

    fun putPrepared(docId: String, prepared: PreparedThumbnailDocument) {
        entries.remove(docId)
        entries[docId] = prepared
        while (entries.size > maxEntries) {
            val oldestKey = entries.keys.firstOrNull() ?: break
            entries.remove(oldestKey)
        }
    }

    fun retainOnly(docIds: Set<String>) {
        if (entries.isEmpty()) return
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().key !in docIds) {
                iterator.remove()
            }
        }
    }

    fun getStylePalette(
        colors: LavaColors,
        typography: LavaTypography,
        compact: Boolean,
    ): ThumbnailStylePalette {
        if (paletteColors != colors || paletteTypography != typography) {
            paletteColors = colors
            paletteTypography = typography
            compactPalette = null
            regularPalette = null
        }
        return if (compact) {
            compactPalette
                ?: ThumbnailStylePalette.create(
                        colors = colors,
                        typography = typography,
                        compact = true,
                    )
                    .also { compactPalette = it }
        } else {
            regularPalette
                ?: ThumbnailStylePalette.create(
                        colors = colors,
                        typography = typography,
                        compact = false,
                    )
                    .also { regularPalette = it }
        }
    }

    private fun touch(docId: String, entry: PreparedThumbnailDocument) {
        entries.remove(docId)
        entries[docId] = entry
    }
}

internal val LocalThumbnailCache: ProvidableCompositionLocal<ThumbnailDocumentCache?> =
    staticCompositionLocalOf {
        null
    }

internal fun prepareThumbnailDocument(
    previewText: String,
    docTypeId: String?,
    colors: LavaColors,
    typography: LavaTypography,
    existingParsed: ParsedThumbnailDocument? = null,
): PreparedThumbnailDocument {
    val parsed =
        if (
            existingParsed != null &&
                existingParsed.matches(previewText = previewText, docTypeId = docTypeId)
        ) {
            existingParsed
        } else {
            ParsedThumbnailDocument(
                sourceText = previewText,
                sourceHash = previewText.hashCode(),
                docTypeId = docTypeId,
                blocks = parseThumbnailBlocks(previewText = previewText, docTypeId = docTypeId),
            )
        }

    val preparedBlocks =
        if (parsed.blocks.isEmpty()) {
            emptyList()
        } else {
            ArrayList<PreparedThumbnailBlock>(parsed.blocks.size).apply {
                for (block in parsed.blocks) {
                    val annotated =
                        if (block.inlineSpans.isEmpty() || block.kind is MdBlockKind.CodeBlock) {
                            null
                        } else {
                            buildThumbnailAnnotatedString(
                                plainText = block.plainText,
                                inlineSpans = block.inlineSpans,
                                colors = colors,
                                typography = typography,
                                isHeading = block.kind is MdBlockKind.Heading,
                            )
                        }
                    add(PreparedThumbnailBlock(block = block, annotated = annotated))
                }
            }
        }

    return PreparedThumbnailDocument(
        parsed = parsed,
        colors = colors,
        typography = typography,
        blocks = preparedBlocks,
    )
}

internal fun parseThumbnailBlocks(
    previewText: String,
    docTypeId: String?,
): List<ThumbnailBlock> =
    when (docTypeId) {
        DocTypeIds.TEXT -> parseTextThumbnailBlocks(previewText)
        DocTypeIds.MARKDOWN_LD -> parseMdLdThumbnailBlocks(previewText)
        else -> parseMarkdownThumbnailBlocks(previewText)
    }

private fun parseTextThumbnailBlocks(previewText: String): List<ThumbnailBlock> =
    listOf(
        ThumbnailBlock(
            kind = MdBlockKind.Paragraph,
            plainText = previewText,
            inlineSpans = emptyList(),
            openedCallout = null,
            activeCallout = null,
            blockquoteDepths = emptyList(),
            gutters = emptyList(),
            isQuoteOnly = false,
            hasWrappers = false,
        ),
    )

private fun parseMdLdThumbnailBlocks(previewText: String): List<ThumbnailBlock> {
    val parsed = MDLDCodec.parseMdLdBlocks(previewText)
    if (parsed.isEmpty()) return emptyList()
    val result = ArrayList<ThumbnailBlock>(parsed.size)
    var previousWrappers: List<MdBlockWrapper>? = null
    for (index in parsed.indices) {
        val entry = parsed[index]
        val mdBlock = entry.block.markdown
        val projection =
            WrapperProjection.projectBlock(
                blockIndex = index,
                attributes = mdBlock,
                previousWrappers = previousWrappers,
            )
        previousWrappers = mdBlock.wrappers
        val spans =
            if (entry.inlineSpans.isEmpty()) {
                emptyList()
            } else {
                sortThumbnailSpansIfNeeded(entry.inlineSpans.map(::toMdLdThumbnailSpan))
            }
        result.add(
            createThumbnailBlock(
                kind = mdBlock.kind,
                plainText = entry.plainText,
                inlineSpans = spans,
                steps = projection.steps,
            ),
        )
    }
    return result
}

private fun toMdLdThumbnailSpan(
    span: ParsedRichSpan<MdLdSpan>,
): ThumbnailInlineSpan =
    when (val attr = span.attributes) {
        is MdLdSpan.Formatting ->
            ThumbnailInlineSpan(start = span.start, end = span.end, style = attr.style)
        is MdLdSpan.Semantic ->
            ThumbnailInlineSpan(
                start = span.start,
                end = span.end,
                semanticRole = attr.payload.semanticRole,
            )
    }

private fun parseMarkdownThumbnailBlocks(previewText: String): List<ThumbnailBlock> {
    val parsed = MarkdownCodec.parseBlocks(previewText)
    if (parsed.isEmpty()) return emptyList()
    val result = ArrayList<ThumbnailBlock>(parsed.size)
    var previousWrappers: List<MdBlockWrapper>? = null
    for (index in parsed.indices) {
        val entry = parsed[index]
        val mdBlock: MdBlock = entry.block
        val projection =
            WrapperProjection.projectBlock(
                blockIndex = index,
                attributes = mdBlock,
                previousWrappers = previousWrappers,
            )
        previousWrappers = mdBlock.wrappers
        val spans =
            if (entry.inlineSpans.isEmpty()) {
                emptyList()
            } else {
                val raw =
                    entry.inlineSpans.map { span ->
                        ThumbnailInlineSpan(
                            start = span.start,
                            end = span.end,
                            style = span.attributes.style,
                        )
                    }
                sortThumbnailSpansIfNeeded(raw)
            }
        result.add(
            createThumbnailBlock(
                kind = mdBlock.kind,
                plainText = entry.plainText,
                inlineSpans = spans,
                steps = projection.steps,
            ),
        )
    }
    return result
}

private fun sortThumbnailSpansIfNeeded(
    spans: List<ThumbnailInlineSpan>,
): List<ThumbnailInlineSpan> {
    if (spans.size <= 1) return spans
    var seenNonHighlightAfterHighlight = false
    var seenHighlight = false
    for (span in spans) {
        if (span.style is MdSpanStyle.Highlight) {
            seenHighlight = true
        } else if (seenHighlight) {
            seenNonHighlightAfterHighlight = true
            break
        }
    }
    return if (seenNonHighlightAfterHighlight) {
        spans.sortedBy { span -> if (span.style is MdSpanStyle.Highlight) 1 else 0 }
    } else {
        spans
    }
}

private fun createThumbnailBlock(
    kind: MdBlockKind,
    plainText: String,
    inlineSpans: List<ThumbnailInlineSpan>,
    steps: List<WrapperStepProjection>,
): ThumbnailBlock {
    if (steps.isEmpty()) {
        return ThumbnailBlock(
            kind = kind,
            plainText = plainText,
            inlineSpans = inlineSpans,
            openedCallout = null,
            activeCallout = null,
            blockquoteDepths = emptyList(),
            gutters = emptyList(),
            isQuoteOnly = false,
            hasWrappers = false,
        )
    }

    val wrapperInfo = extractThumbnailWrapperInfo(steps)
    return ThumbnailBlock(
        kind = kind,
        plainText = plainText,
        inlineSpans = inlineSpans,
        openedCallout = wrapperInfo.openedCallout,
        activeCallout = wrapperInfo.activeCallout,
        blockquoteDepths = wrapperInfo.blockquoteDepths,
        gutters = wrapperInfo.gutters,
        isQuoteOnly =
            wrapperInfo.blockquoteDepths.isNotEmpty() && wrapperInfo.activeCallout == null,
        hasWrappers = true,
    )
}

private class ThumbnailWrapperInfo(
    val openedCallout: MdCalloutKind?,
    val activeCallout: MdCalloutKind?,
    val blockquoteDepths: List<Int>,
    val gutters: List<ThumbnailGutter>,
)

private fun extractThumbnailWrapperInfo(steps: List<WrapperStepProjection>): ThumbnailWrapperInfo {
    var openedCallout: MdCalloutKind? = null
    var activeCallout: MdCalloutKind? = null
    val blockquoteDepths = ArrayList<Int>()
    val gutters = ArrayList<ThumbnailGutter>(steps.size)

    for (step in steps) {
        when (val wrapper = step.wrapper) {
            is MdBlockWrapper.Callout -> {
                if (openedCallout == null && step.opensNewContainer) {
                    openedCallout = wrapper.kind
                }
                activeCallout = wrapper.kind
            }
            is MdBlockWrapper.Blockquote -> {
                blockquoteDepths.add(step.depth)
                gutters.add(ThumbnailGutter.BlockquoteSpacer)
            }
            is MdBlockWrapper.ListItem -> appendListItemGutters(gutters, wrapper, step)
        }
    }

    return ThumbnailWrapperInfo(
        openedCallout = openedCallout,
        activeCallout = activeCallout,
        blockquoteDepths = blockquoteDepths.ifEmpty { emptyList() },
        gutters = gutters.ifEmpty { emptyList() },
    )
}

private fun appendListItemGutters(
    gutters: MutableList<ThumbnailGutter>,
    wrapper: MdBlockWrapper.ListItem,
    step: WrapperStepProjection,
) {
    if (step.depth > 0) {
        gutters.add(ThumbnailGutter.ListIndentSpacer(step.depth))
    }
    if (!step.opensNewContainer) {
        gutters.add(ThumbnailGutter.ListContinuationSpacer)
        return
    }
    gutters.add(
        when (wrapper.kind) {
            MdListKind.Bullet -> ThumbnailGutter.BulletMarker
            MdListKind.Ordered -> ThumbnailGutter.OrderedMarker(wrapper.ordinal ?: 1)
            MdListKind.Task -> ThumbnailGutter.TaskMarker(wrapper.checked == true)
        },
    )
}

private fun buildThumbnailAnnotatedString(
    plainText: String,
    inlineSpans: List<ThumbnailInlineSpan>,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): AnnotatedString = buildAnnotatedString {
    append(plainText)
    for (span in inlineSpans) {
        val start = span.start.coerceIn(0, plainText.length)
        val end = span.end.coerceIn(start, plainText.length)
        if (start >= end) continue

        val spanStyle = resolveThumbnailSpanStyle(span, colors, typography, isHeading)
        if (spanStyle != null) {
            addStyle(spanStyle, start, end)
        }
    }
}

private fun resolveThumbnailSpanStyle(
    span: ThumbnailInlineSpan,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): SpanStyle? =
    span.semanticRole?.let { role -> resolveSemanticSpanStyle(role, colors) }
        ?: span.style?.let { style ->
            resolveMdSpanStyle(style, colors, typography, isHeading)
        }

private fun resolveSemanticSpanStyle(
    role: MdLdSemanticRole,
    colors: LavaColors,
): SpanStyle {
    val fgColor =
        when (role) {
            MdLdSemanticRole.Subject -> colors.pillSubjectForeground
            MdLdSemanticRole.Predicate -> colors.pillPredicateForeground
            MdLdSemanticRole.ClassAnnotation -> colors.pillClassForeground
        }
    return SpanStyle(color = fgColor, fontWeight = FontWeight.Medium)
}

private fun resolveMdSpanStyle(
    style: MdSpanStyle,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): SpanStyle =
    when (style) {
        MdSpanStyle.Bold ->
            SpanStyle(fontWeight = if (isHeading) FontWeight.Black else FontWeight.Bold)
        MdSpanStyle.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        MdSpanStyle.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
        MdSpanStyle.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        is MdSpanStyle.Highlight ->
            SpanStyle(background = style.color.toThumbnailBackgroundColor(colors))
        MdSpanStyle.InlineCode ->
            SpanStyle(
                fontFamily = typography.codeMono.fontFamily,
                fontFeatureSettings = typography.codeMono.fontFeatureSettings,
                background = colors.surfaceElevated,
            )
        is MdSpanStyle.Link ->
            SpanStyle(
                color = colors.accentPrimary,
                textDecoration = TextDecoration.Underline,
            )
    }

private fun MdHighlightColor.toThumbnailBackgroundColor(colors: LavaColors): Color =
    when (this) {
        MdHighlightColor.Yellow -> colors.highlightYellow
        MdHighlightColor.Green -> colors.highlightGreen
        MdHighlightColor.Blue -> colors.highlightBlue
        MdHighlightColor.Pink -> colors.highlightPink
        MdHighlightColor.Purple -> colors.highlightPurple
        MdHighlightColor.Orange -> colors.highlightOrange
    }

internal fun thumbnailCalloutAccentColor(kind: MdCalloutKind, colors: LavaColors): Color =
    when (kind) {
        MdCalloutKind.Note -> colors.accentPrimary
        MdCalloutKind.Tip -> colors.syncSynced
        MdCalloutKind.Info -> colors.pillSubjectForeground
        MdCalloutKind.Warning -> colors.syncConnecting
        MdCalloutKind.Danger -> colors.error
    }
