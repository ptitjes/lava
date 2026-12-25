package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography

internal const val DEFAULT_THUMBNAIL_CACHE_MAX_ENTRIES = 64
internal const val DEFAULT_THUMBNAIL_BITMAP_CACHE_MAX_BYTES = 16 * 1024 * 1024
internal const val DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE = 32
internal const val MAX_THUMBNAIL_PARSE_CHARS = 8_000
internal const val THUMBNAIL_PARAGRAPH_LOOKAHEAD_CHARS = 500

internal data class ThumbnailCardSize(
    val widthPx: Int,
    val heightPx: Int,
) {
    val isValid: Boolean
        get() = widthPx > 0 && heightPx > 0

    val byteSize: Long
        get() = widthPx.toLong() * heightPx.toLong() * 4L
}

/**
 * Shared render configuration identifying a cached thumbnail bitmap independently of doc ID.
 *
 * Uses reference identity (`===`) for [prepared] so any newly parsed or re-themed document entry
 * invalidates matching bitmap lookups without deep block comparisons.
 */
internal class ThumbnailBitmapSpec(
    val prepared: PreparedThumbnailDocument,
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: LayoutDirection,
    val compact: Boolean,
) {
    fun matches(other: ThumbnailBitmapSpec): Boolean =
        prepared === other.prepared &&
            widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            density == other.density &&
            fontScale == other.fontScale &&
            layoutDirection == other.layoutDirection &&
            compact == other.compact

    override fun equals(other: Any?): Boolean =
        this === other || (other is ThumbnailBitmapSpec && matches(other))

    override fun hashCode(): Int {
        var result = prepared.hashCode()
        result = 31 * result + widthPx
        result = 31 * result + heightPx
        result = 31 * result + density.hashCode()
        result = 31 * result + fontScale.hashCode()
        result = 31 * result + layoutDirection.hashCode()
        result = 31 * result + compact.hashCode()
        return result
    }
}

internal class ThumbnailBitmapKey(
    val docId: String,
    val spec: ThumbnailBitmapSpec,
) {
    val widthPx: Int
        get() = spec.widthPx

    val heightPx: Int
        get() = spec.heightPx

    val prepared: PreparedThumbnailDocument
        get() = spec.prepared

    override fun equals(other: Any?): Boolean =
        this === other ||
            (other is ThumbnailBitmapKey && docId == other.docId && spec == other.spec)

    override fun hashCode(): Int = 31 * docId.hashCode() + spec.hashCode()
}

internal class RenderedThumbnail(
    val bitmap: ImageBitmap,
    val textLayouts: List<TextLayoutResult>,
)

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

/**
 * Prepared block whose [AnnotatedString] is built lazily on first render so blocks clipped past the
 * thumbnail viewport never allocate styled strings.
 */
internal class PreparedThumbnailBlock(
    val block: ThumbnailBlock,
    private val colors: LavaColors,
    private val typography: LavaTypography,
) {
    private var cachedAnnotated: AnnotatedString? = null

    val hasStyledText: Boolean
        get() = block.inlineSpans.isNotEmpty() && block.kind !is MdBlockKind.CodeBlock

    val isAnnotatedMaterialized: Boolean
        get() = cachedAnnotated != null

    fun getOrBuildAnnotated(): AnnotatedString? {
        if (!hasStyledText) return null
        return cachedAnnotated
            ?: buildThumbnailAnnotatedString(
                    plainText = block.plainText,
                    inlineSpans = block.inlineSpans,
                    colors = colors,
                    typography = typography,
                    isHeading = block.kind is MdBlockKind.Heading,
                )
                .also { cachedAnnotated = it }
    }
}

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

/**
 * Scaled micro-style palette for document thumbnails.
 *
 * Thumbnail previews intentionally apply compact/regular scale overrides (0.42x / 0.58x) on top of
 * `typography.labelSmall` and `typography.codeMono` rather than defining general-purpose UI tokens;
 * see ADR 0037 for rationale.
 */
internal class ThumbnailStylePalette(
    val compact: Boolean,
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
    val codeCornerRadius: Dp,
    val hrColor: Color,
    val hrPaddingVertical: Dp,
    val hrHeight: Dp,
    val calloutBorderWidth: Dp,
    val calloutPadding: Dp,
    val calloutCornerRadius: Dp,
    val calloutHeaderStyles: Map<MdCalloutKind, TextStyle>,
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
    val taskCornerRadius: Dp,
    val taskCheckedColor: Color,
    val taskUncheckedColor: Color,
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
                codeCornerRadius = dims.codeCornerRadius,
                hrColor = colors.borderDefault,
                hrPaddingVertical = dims.hrPaddingVertical,
                hrHeight = dims.hrHeight,
                calloutBorderWidth = dims.calloutBorderWidth,
                calloutPadding = dims.calloutPadding,
                calloutCornerRadius = dims.calloutCornerRadius,
                calloutHeaderStyles = callouts.headerStyles,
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
                taskCornerRadius = dims.taskCornerRadius,
                taskCheckedColor = colors.accentPrimary,
                taskUncheckedColor = colors.textMuted,
                skeletonBarColor = colors.borderSubtle.copy(alpha = 0.75f),
                skeletonBarHeight = dims.skeletonBarHeight,
                skeletonSpacing = dims.skeletonSpacing,
                skeletonShape = dims.skeletonShape,
            )
        }
    }
}

private class ThumbnailCalloutPalette(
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

private data class ThumbnailDimensions(
    val scale: Float,
    val blockSpacing: Dp,
    val quoteStepWidth: Dp,
    val quoteBarWidth: Dp,
    val codeHorizontalPadding: Dp,
    val codeVerticalPadding: Dp,
    val codeCornerRadius: Dp,
    val hrPaddingVertical: Dp,
    val hrHeight: Dp,
    val calloutBorderWidth: Dp,
    val calloutPadding: Dp,
    val calloutCornerRadius: Dp,
    val markerGap: Dp,
    val continuationSpacerWidth: Dp,
    val bulletDotSize: Dp,
    val bulletTopPadding: Dp,
    val taskBoxSize: Dp,
    val taskTopPadding: Dp,
    val taskBorderWidth: Dp,
    val taskCornerRadius: Dp,
    val skeletonBarHeight: Dp,
    val skeletonSpacing: Dp,
    val skeletonShape: RoundedCornerShape,
)

private val SHARED_CODE_CORNER_RADIUS = 2.dp
private val SHARED_TASK_CORNER_RADIUS = 1.dp
private val SHARED_SKELETON_SHAPE = RoundedCornerShape(2.dp)

private val COMPACT_DIMS =
    ThumbnailDimensions(
        scale = 0.42f,
        blockSpacing = 1.dp,
        quoteStepWidth = 4.dp,
        quoteBarWidth = 1.dp,
        codeHorizontalPadding = 2.dp,
        codeVerticalPadding = 1.dp,
        codeCornerRadius = SHARED_CODE_CORNER_RADIUS,
        hrPaddingVertical = 2.dp,
        hrHeight = 0.5.dp,
        calloutBorderWidth = 0.5.dp,
        calloutPadding = 2.dp,
        calloutCornerRadius = 2.dp,
        markerGap = 2.dp,
        continuationSpacerWidth = 4.dp,
        bulletDotSize = 2.dp,
        bulletTopPadding = 2.dp,
        taskBoxSize = 3.dp,
        taskTopPadding = 1.5.dp,
        taskBorderWidth = 0.5.dp,
        taskCornerRadius = SHARED_TASK_CORNER_RADIUS,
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
        codeCornerRadius = SHARED_CODE_CORNER_RADIUS,
        hrPaddingVertical = 3.dp,
        hrHeight = 1.dp,
        calloutBorderWidth = 1.dp,
        calloutPadding = 3.dp,
        calloutCornerRadius = 3.dp,
        markerGap = 3.dp,
        continuationSpacerWidth = 6.dp,
        bulletDotSize = 3.dp,
        bulletTopPadding = 3.dp,
        taskBoxSize = 5.dp,
        taskTopPadding = 2.dp,
        taskBorderWidth = 0.75.dp,
        taskCornerRadius = SHARED_TASK_CORNER_RADIUS,
        skeletonBarHeight = 5.dp,
        skeletonSpacing = 5.dp,
        skeletonShape = SHARED_SKELETON_SHAPE,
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

internal fun thumbnailCalloutAccentColor(kind: MdCalloutKind, colors: LavaColors): Color =
    when (kind) {
        MdCalloutKind.Note -> colors.accentPrimary
        MdCalloutKind.Tip -> colors.syncSynced
        MdCalloutKind.Info -> colors.pillSubjectForeground
        MdCalloutKind.Warning -> colors.syncConnecting
        MdCalloutKind.Danger -> colors.error
    }

internal val LocalThumbnailCache: ProvidableCompositionLocal<ThumbnailDocumentCache?> =
    staticCompositionLocalOf {
        null
    }

internal val LocalThumbnailTextMeasurer: ProvidableCompositionLocal<TextMeasurer?> =
    staticCompositionLocalOf {
        null
    }
