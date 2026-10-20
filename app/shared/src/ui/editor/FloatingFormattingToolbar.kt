package io.github.ptitjes.lava.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiState
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.theme.LavaTheme

/**
 * Floating format toolbar that appears near non-empty text selections,
 * providing one-click direct formatting, style toggling, and link annotations.
 */
@Composable
public fun FloatingFormattingToolbar(
    state: DocumentEditorUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val hasSelection = state.hasSelection

    AnimatedVisibility(
        visible = hasSelection,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val selRange = state.selectionRange

        // Check active styles in the selection
        val activeSpans = if (selRange != null) {
            val start = selRange.first
            val end = selRange.last
            state.spans.filter { !(it.end <= start || it.start >= end) }
        } else {
            emptyList()
        }

        val isBold = activeSpans.any { it.style is SpanStyleType.Bold }
        val isItalic = activeSpans.any { it.style is SpanStyleType.Italic }
        val isUnderline = activeSpans.any { it.style is SpanStyleType.Underline }
        val isStrikethrough = activeSpans.any { it.style is SpanStyleType.Strikethrough }
        val isCode = activeSpans.any { it.style is SpanStyleType.InlineCode }
        val isLink = activeSpans.any { it.style is SpanStyleType.Link }

        Box(
            modifier = Modifier
                .shadow(elevation = 6.dp, shape = RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                .padding(horizontal = spacing.xs, vertical = spacing.xs)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Bold Button
                FormatButton(
                    label = "B",
                    isActive = isBold,
                    fontWeight = FontWeight.Bold,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Bold, selRange))
                    },
                )

                // Italic Button
                FormatButton(
                    label = "I",
                    isActive = isItalic,
                    fontStyle = FontStyle.Italic,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Italic, selRange))
                    },
                )

                // Underline Button
                FormatButton(
                    label = "U",
                    isActive = isUnderline,
                    textDecoration = TextDecoration.Underline,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Underline, selRange))
                    },
                )

                // Strikethrough Button
                FormatButton(
                    label = "S",
                    isActive = isStrikethrough,
                    textDecoration = TextDecoration.LineThrough,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Strikethrough, selRange))
                    },
                )

                // Code Button
                FormatButton(
                    label = "</>",
                    isActive = isCode,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.InlineCode, selRange))
                    },
                )

                // Link Button
                FormatButton(
                    label = "🔗",
                    isActive = isLink,
                    fontSize = 12.sp,
                    onClick = {
                        state.eventSink(
                            DocumentEditorUiEvent.ToggleFormat(
                                SpanStyleType.Link("https://lava.local"),
                                selRange
                            )
                        )
                    },
                )

                // Heading Quick Formats
                FormatButton(
                    label = "H1",
                    isActive = false,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    onClick = {
                        val activeBlock = state.activeBlockId
                        if (activeBlock != null) {
                            state.eventSink(DocumentEditorUiEvent.ChangeBlockType(activeBlock, BlockType.Heading(1)))
                        }
                    },
                )

                FormatButton(
                    label = "H2",
                    isActive = false,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    onClick = {
                        val activeBlock = state.activeBlockId
                        if (activeBlock != null) {
                            state.eventSink(DocumentEditorUiEvent.ChangeBlockType(activeBlock, BlockType.Heading(2)))
                        }
                    },
                )

                // Clear Formatting Button
                FormatButton(
                    label = "Tx",
                    isActive = false,
                    fontSize = 11.sp,
                    onClick = {
                        state.eventSink(DocumentEditorUiEvent.ClearFormatting(selRange))
                    },
                )
            }
        }
    }
}

@Composable
private fun FormatButton(
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
    fontStyle: FontStyle = FontStyle.Normal,
    textDecoration: TextDecoration = TextDecoration.None,
    fontFamily: FontFamily? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
) {
    val colors = LavaTheme.colors

    val bg = if (isActive) colors.accentMuted else colors.surfaceContainer
    val textColor = if (isActive) colors.accentPrimary else colors.textPrimary

    Box(
        modifier = modifier
            .size(width = 28.dp, height = 26.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .focusProperties { canFocus = false }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = fontSize,
            fontWeight = fontWeight,
            fontStyle = fontStyle,
            textDecoration = textDecoration,
            fontFamily = fontFamily,
            color = textColor,
        )
    }
}
