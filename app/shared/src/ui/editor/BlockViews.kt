package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.CalloutFlavor
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.editor.ImeCompositionState
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.theme.LavaColors
import io.github.ptitjes.lava.theme.LavaTheme

/**
 * Builds an [AnnotatedString] from block text, active [EditorSpan]s, and transient [ImeCompositionState].
 */
public fun buildAnnotatedBlockText(
    block: EditorBlock,
    colors: LavaColors,
    imeComposition: ImeCompositionState? = null,
): AnnotatedString {
    return buildAnnotatedString {
        val imeActive = imeComposition != null && imeComposition.blockId == block.id
        val baseText = block.text

        if (!imeActive) {
            append(baseText)
            val textLength = baseText.length
            for (span in block.spans) {
                val start = span.start.coerceIn(0, textLength)
                val end = span.end.coerceIn(start, textLength)
                if (start < end) {
                    val spanStyle = createSpanStyle(span.style, colors)
                    addStyle(spanStyle, start, end)
                }
            }
        } else {
            val offset = imeComposition.offsetInBlock.coerceIn(0, baseText.length)
            val composing = imeComposition.composingText
            val fullText = baseText.substring(0, offset) + composing + baseText.substring(offset)
            append(fullText)

            val shift = composing.length
            for (span in block.spans) {
                val origStart = span.start
                val origEnd = span.end
                val adjStart = if (origStart >= offset) origStart + shift else origStart
                val adjEnd = if (origEnd > offset) origEnd + shift else origEnd

                val start = adjStart.coerceIn(0, fullText.length)
                val end = adjEnd.coerceIn(start, fullText.length)
                if (start < end) {
                    val spanStyle = createSpanStyle(span.style, colors)
                    addStyle(spanStyle, start, end)
                }
            }

            // Visual underline for uncommitted IME candidate strokes
            val imeStart = offset.coerceIn(0, fullText.length)
            val imeEnd = (offset + shift).coerceIn(imeStart, fullText.length)
            if (imeStart < imeEnd) {
                addStyle(
                    SpanStyle(
                        textDecoration = TextDecoration.Underline,
                        color = colors.accentPrimary,
                        background = colors.accentMuted.copy(alpha = 0.25f),
                    ),
                    imeStart,
                    imeEnd,
                )
            }
        }
    }
}

private fun createSpanStyle(style: SpanStyleType, colors: LavaColors): SpanStyle {
    return when (style) {
        is SpanStyleType.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
        is SpanStyleType.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        is SpanStyleType.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
        is SpanStyleType.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        is SpanStyleType.InlineCode -> SpanStyle(
            fontFamily = FontFamily.Monospace,
            background = colors.surfaceContainer,
        )
        is SpanStyleType.Link -> SpanStyle(
            color = colors.accentPrimary,
            textDecoration = TextDecoration.Underline,
        )
        is SpanStyleType.Subject -> SpanStyle(
            color = colors.pillSubjectForeground,
            background = colors.pillSubjectBackground,
            fontWeight = FontWeight.SemiBold,
        )
        is SpanStyleType.Predicate -> SpanStyle(
            color = colors.pillPredicateForeground,
            background = colors.pillPredicateBackground,
            fontWeight = FontWeight.SemiBold,
        )
        is SpanStyleType.ClassAnnotation -> SpanStyle(
            color = colors.pillClassForeground,
            background = colors.pillClassBackground,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
public fun ParagraphBlockView(
    block: EditorBlock,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    Text(
        text = annotated,
        style = typography.bodyLarge,
        color = colors.textPrimary,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
public fun HeadingBlockView(
    block: EditorBlock,
    level: Int,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    val headingStyle = when (level) {
        1 -> TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
        2 -> TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
        3 -> TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
        4 -> TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
        5 -> TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp)
        else -> TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp)
    }

    Text(
        text = annotated,
        style = headingStyle,
        color = colors.textPrimary,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
public fun ListItemBlockView(
    block: EditorBlock,
    itemType: ListItemType,
    checked: Boolean?,
    eventSink: ((DocumentEditorUiEvent) -> Unit)?,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (itemType) {
            ListItemType.Bullet -> {
                Box(
                    modifier = Modifier
                        .padding(horizontal = spacing.sm, vertical = spacing.xs)
                        .size(6.dp)
                        .background(colors.accentPrimary, shape = CircleShape)
                )
            }
            ListItemType.Ordered -> {
                Text(
                    text = "•",
                    style = typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.accentPrimary,
                    modifier = Modifier.padding(end = spacing.sm),
                )
            }
            ListItemType.Task -> {
                Checkbox(
                    checked = checked == true,
                    onCheckedChange = {
                        eventSink?.invoke(DocumentEditorUiEvent.ToggleTaskItem(block.id))
                    },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accentPrimary,
                        uncheckedColor = colors.borderStrong,
                        checkmarkColor = colors.textOnAccent,
                    ),
                    modifier = Modifier.size(24.dp).padding(end = spacing.xs),
                )
            }
        }

        Text(
            text = annotated,
            style = typography.bodyLarge,
            color = if (checked == true) colors.textMuted else colors.textPrimary,
            textDecoration = if (checked == true) TextDecoration.LineThrough else TextDecoration.None,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
public fun CodeBlockView(
    block: EditorBlock,
    language: String,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
            .padding(spacing.md)
    ) {
        if (language.isNotEmpty()) {
            Text(
                text = language.uppercase(),
                style = typography.labelSmall,
                color = colors.accentPrimary,
                modifier = Modifier.padding(bottom = spacing.xs),
            )
        }
        Text(
            text = annotated,
            style = typography.codeMono,
            color = colors.textPrimary,
        )
    }
}

@Composable
public fun BlockquoteBlockView(
    block: EditorBlock,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = spacing.xs)
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .background(colors.accentPrimary, shape = RoundedCornerShape(2.dp))
        )
        Text(
            text = annotated,
            style = typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
            color = colors.textSecondary,
            modifier = Modifier
                .padding(start = spacing.md)
                .weight(1f),
        )
    }
}

@Composable
public fun CalloutBlockView(
    block: EditorBlock,
    flavor: CalloutFlavor,
    modifier: Modifier = Modifier,
    imeComposition: ImeCompositionState? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val annotated = buildAnnotatedBlockText(block, colors, imeComposition)

    val (flavorColor, flavorTitle) = when (flavor) {
        CalloutFlavor.Note -> colors.accentPrimary to "NOTE"
        CalloutFlavor.Tip -> colors.syncConnected to "TIP"
        CalloutFlavor.Info -> colors.accentPrimary to "INFO"
        CalloutFlavor.Warning -> colors.warning to "WARNING"
        CalloutFlavor.Danger -> colors.error to "DANGER"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(flavorColor.copy(alpha = 0.1f))
            .border(1.dp, flavorColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
            .padding(spacing.md)
    ) {
        Text(
            text = flavorTitle,
            style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = flavorColor,
            modifier = Modifier.padding(bottom = spacing.xs),
        )
        Text(
            text = annotated,
            style = typography.bodyLarge,
            color = colors.textPrimary,
        )
    }
}

@Composable
public fun TableBlockView(
    table: BlockType.Table,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
    ) {
        // Headers
        if (table.headers.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(spacing.sm)
            ) {
                for (header in table.headers) {
                    Text(
                        text = header,
                        style = typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Data Rows
        for (row in table.rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.5.dp, colors.borderSubtle)
                    .padding(spacing.sm)
            ) {
                for (cell in row) {
                    Text(
                        text = cell,
                        style = typography.bodyMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}
