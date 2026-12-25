package io.github.ptitjes.lava.ui.workbench

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTypography

internal fun buildThumbnailAnnotatedString(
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

private fun resolveSemanticSpanStyle(role: MdLdSemanticRole, colors: LavaColors): SpanStyle {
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
