package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.editor.canvas.toBackgroundColor
import io.github.ptitjes.lava.ui.kit.LavaActionSheet
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun EditorHighlightInlineAction(
    activeStyles: Collection<MdSpanStyle>,
    onToggleStyle: (MdSpanStyle) -> Unit,
    onRemoveHighlight: (() -> Unit)?,
) {
    val activeHighlightColor =
        activeStyles.filterIsInstance<MdSpanStyle.Highlight>().firstOrNull()?.color
    EditorHighlightPickerButton(
        activeHighlightColor = activeHighlightColor,
        onSelectHighlight = { color -> onToggleStyle(MdSpanStyle.Highlight(color)) },
        onRemoveHighlight = {
            when {
                onRemoveHighlight != null -> onRemoveHighlight()
                activeHighlightColor != null ->
                    onToggleStyle(MdSpanStyle.Highlight(activeHighlightColor))
            }
        },
        tooltip = "Highlight",
        testTag = "toolbar_highlight",
    )
}

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick a highlight color or remove an active highlight.
 */
@Composable
internal fun EditorHighlightPickerButton(
    activeHighlightColor: MdHighlightColor?,
    onSelectHighlight: (MdHighlightColor) -> Unit,
    onRemoveHighlight: () -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "Highlight",
    testTag: String = "toolbar_highlight",
) {
    val sheetState = rememberPickerSheetState()

    Box(modifier = modifier) {
        EditorToolbarButton(
            icon = { HighlightToolbarIcon(activeHighlightColor) },
            tooltip = tooltip,
            isActive = activeHighlightColor != null,
            testTag = testTag,
            onClick = { sheetState.requestOpen() },
        )

        LavaActionSheet(
            expanded = sheetState.expanded,
            onDismissRequest = { sheetState.dismiss() },
            title = "Highlight color",
        ) {
            for (highlightColor in MdHighlightColor.entries) {
                val isSelected = activeHighlightColor == highlightColor
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        sheetState.dismiss()
                        onSelectHighlight(highlightColor)
                    },
                ) {
                    HighlightOptionRow(color = highlightColor, isSelected = isSelected)
                }
            }
            if (activeHighlightColor != null) {
                separator()
                item(
                    onClick = {
                        sheetState.dismiss()
                        onRemoveHighlight()
                    },
                ) {
                    RemoveHighlightRow()
                }
            }
        }
    }
}

@Composable
private fun HighlightToolbarIcon(activeHighlightColor: MdHighlightColor?) {
    val colors = LavaTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HighlightIcon()
        if (activeHighlightColor != null) {
            Box(
                modifier =
                    Modifier.width(12.dp)
                        .height(2.dp)
                        .clip(RoundedCornerShape(1.dp))
                        .background(activeHighlightColor.toBackgroundColor(colors)),
            )
        }
    }
}

@Composable
private fun HighlightOptionRow(color: MdHighlightColor, isSelected: Boolean) {
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors
    val swatchShape = RoundedCornerShape(4.dp)
    val swatchColor = color.toBackgroundColor(colors)
    val borderColor = if (isSelected) colors.accentPrimary else colors.borderDefault
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier.size(16.dp)
                    .clip(swatchShape)
                    .background(swatchColor)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = borderColor,
                        shape = swatchShape,
                    ),
        )
        LavaText(text = color.name)
    }
}

@Composable
private fun RemoveHighlightRow() {
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ClearFormattingIcon(tint = colors.textSecondary)
        LavaText(text = "Remove highlight")
    }
}
