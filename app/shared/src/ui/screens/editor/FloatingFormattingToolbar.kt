package io.github.ptitjes.lava.ui.screens.editor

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
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.SpanStyleType
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ChangeBlockType
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ClearFormatting
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleFormat
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Floating format toolbar that appears near non-empty text selections,
 * providing one-click direct formatting, style toggling, and link annotations.
 */
@Composable
public fun FloatingFormattingToolbar(
    state: DocumentEditorScreen.State,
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
                .padding(horizontal = spacing.xs, vertical = spacing.xs),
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
                        state.eventSink(ToggleFormat(SpanStyleType.Bold, selRange))
                    },
                )

                // Italic Button
                FormatButton(
                    label = "I",
                    isActive = isItalic,
                    fontStyle = FontStyle.Italic,
                    onClick = {
                        state.eventSink(ToggleFormat(SpanStyleType.Italic, selRange))
                    },
                )

                // Underline Button
                FormatButton(
                    label = "U",
                    isActive = isUnderline,
                    textDecoration = TextDecoration.Underline,
                    onClick = {
                        state.eventSink(ToggleFormat(SpanStyleType.Underline, selRange))
                    },
                )

                // Strikethrough Button
                FormatButton(
                    label = "S",
                    isActive = isStrikethrough,
                    textDecoration = TextDecoration.LineThrough,
                    onClick = {
                        state.eventSink(ToggleFormat(SpanStyleType.Strikethrough, selRange))
                    },
                )

                // Inline Code Button
                FormatButton(
                    label = "</>",
                    isActive = isCode,
                    fontFamily = FontFamily.Monospace,
                    onClick = {
                        state.eventSink(ToggleFormat(SpanStyleType.InlineCode, selRange))
                    },
                )

                // Link Button
                FormatButton(
                    label = "🔗",
                    isActive = isLink,
                    onClick = {
                        state.eventSink(
                            ToggleFormat(
                                SpanStyleType.Link("https://lava.local"),
                                selRange,
                            )
                        )
                    },
                )

                // Clear Formatting Button
                FormatButton(
                    label = "Tx",
                    isActive = false,
                    onClick = {
                        state.eventSink(ClearFormatting(selRange))
                    },
                )

                // Divider
                Box(
                    modifier = Modifier
                        .size(width = 1.dp, height = 18.dp)
                        .background(colors.borderSubtle),
                )

                // Block Type Quick Selectors
                FormatButton(
                    label = "H1",
                    isActive = false,
                    onClick = {
                        val activeBlockId = state.activeBlockId
                        if (activeBlockId != null) {
                            state.eventSink(
                                ChangeBlockType(
                                    activeBlockId,
                                    BlockType.Heading(1),
                                )
                            )
                        }
                    },
                )

                FormatButton(
                    label = "H2",
                    isActive = false,
                    onClick = {
                        val activeBlockId = state.activeBlockId
                        if (activeBlockId != null) {
                            state.eventSink(
                                ChangeBlockType(
                                    activeBlockId,
                                    BlockType.Heading(2),
                                )
                            )
                        }
                    },
                )

                FormatButton(
                    label = "P",
                    isActive = false,
                    onClick = {
                        val activeBlockId = state.activeBlockId
                        if (activeBlockId != null) {
                            state.eventSink(
                                ChangeBlockType(
                                    activeBlockId,
                                    BlockType.Paragraph,
                                )
                            )
                        }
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
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    fontFamily: FontFamily? = null,
    textDecoration: TextDecoration? = null,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .size(width = 28.dp, height = 26.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (isActive) colors.accentSelected else colors.surfaceContainer)
            .clickable(onClick = onClick)
            .focusProperties { canFocus = false },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.labelMedium.copy(
                fontWeight = fontWeight ?: FontWeight.Medium,
                fontStyle = fontStyle,
                fontFamily = fontFamily,
                textDecoration = textDecoration,
                fontSize = 12.sp,
            ),
            color = if (isActive) colors.accentPrimary else colors.textPrimary,
        )
    }
}
