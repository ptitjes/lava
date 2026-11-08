package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.ui.screens.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.screens.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.screens.editor.layout.SelectionOverlayBounds
import io.github.ptitjes.lava.ui.screens.editor.layout.toIntRect
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Extensible top action toolbar shared across Stage 1 (`TextEditorView`), Stage 2
 * (`RichTextEditorView`), and Stage 3 (`MdldEditorView`).
 */
@Composable
public fun EditorActionToolbar(
    mode: EditorMode,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onModeChange: (EditorMode) -> Unit,
    modifier: Modifier = Modifier,
    formattingActions: @Composable RowScope.() -> Unit = {},
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer)
                .border(width = 0.5.dp, color = colors.borderSubtle)
                .padding(horizontal = spacing.md, vertical = spacing.xs)
                .testTag("editor_action_toolbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        if (mode == EditorMode.Edit) {
            EditorToolbarButton(
                label = "Undo",
                tooltip = "Undo (Ctrl+Z / Cmd+Z)",
                enabled = canUndo,
                testTag = "toolbar_undo",
                onClick = onUndo,
            )
            EditorToolbarButton(
                label = "Redo",
                tooltip = "Redo (Ctrl+Shift+Z / Cmd+Shift+Z)",
                enabled = canRedo,
                testTag = "toolbar_redo",
                onClick = onRedo,
            )

            formattingActions()
        }

        Spacer(modifier = Modifier.weight(1f))

        trailingActions()

        // Edit / View Mode Toggle
        Row(
            modifier =
                Modifier.clip(RoundedCornerShape(4.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                    .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorToolbarButton(
                label = "Edit",
                tooltip = "Edit Mode",
                isActive = mode == EditorMode.Edit,
                testTag = "toolbar_mode_edit",
                onClick = { onModeChange(EditorMode.Edit) },
            )
            EditorToolbarButton(
                label = "View",
                tooltip = "View Mode (Read-Only)",
                isActive = mode == EditorMode.View,
                testTag = "toolbar_mode_view",
                onClick = { onModeChange(EditorMode.View) },
            )
        }
    }
}

/**
 * Selection-anchored floating inline action bar positioned via [EditorOverlayPositionProvider]
 * (`OverlayPreferredPlacement.AboveCenter`, flipping below when near the top of the viewport).
 */
@Composable
public fun EditorInlineActionBar(
    mode: EditorMode,
    selection: EditorSelection,
    documentLength: Int,
    selectionBoundsInWindow: SelectionOverlayBounds?,
    viewportBoundsInWindow: Rect?,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
    inlineFormattingActions: @Composable RowScope.() -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current

    val content: @Composable () -> Unit = {
        Box(
            modifier =
                modifier
                    .shadow(elevation = 6.dp, shape = RoundedCornerShape(8.dp))
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    .padding(horizontal = spacing.xs, vertical = spacing.xs)
                    .testTag("editor_inline_action_bar"),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (mode == EditorMode.Edit) {
                    inlineFormattingActions()

                    if (!selection.isCollapsed) {
                        EditorToolbarButton(
                            label = "Cut",
                            tooltip = "Cut (Ctrl+X / Cmd+X)",
                            testTag = "inline_cut",
                            onClick = onCut,
                        )
                        EditorToolbarButton(
                            label = "Copy",
                            tooltip = "Copy (Ctrl+C / Cmd+C)",
                            testTag = "inline_copy",
                            onClick = onCopy,
                        )
                    }
                    EditorToolbarButton(
                        label = "Paste",
                        tooltip = "Paste (Ctrl+V / Cmd+V)",
                        testTag = "inline_paste",
                        onClick = onPaste,
                    )
                    if (selection.minIndex > 0 || selection.maxIndex < documentLength) {
                        EditorToolbarButton(
                            label = "Select All",
                            tooltip = "Select All (Ctrl+A / Cmd+A)",
                            testTag = "inline_select_all",
                            onClick = onSelectAll,
                        )
                    }
                } else {
                    // Strictly read-only in View mode: only Copy and Select All
                    if (!selection.isCollapsed) {
                        EditorToolbarButton(
                            label = "Copy",
                            tooltip = "Copy (Ctrl+C / Cmd+C)",
                            testTag = "inline_copy",
                            onClick = onCopy,
                        )
                    }
                    if (selection.minIndex > 0 || selection.maxIndex < documentLength) {
                        EditorToolbarButton(
                            label = "Select All",
                            tooltip = "Select All (Ctrl+A / Cmd+A)",
                            testTag = "inline_select_all",
                            onClick = onSelectAll,
                        )
                    }
                }
            }
        }
    }

    if (selectionBoundsInWindow != null && viewportBoundsInWindow != null) {
        val verticalGapPx = with(density) { spacing.sm.roundToPx() }
        val horizontalMarginPx = with(density) { spacing.sm.roundToPx() }
        val provider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = selectionBoundsInWindow.topLineRect.toIntRect(),
                viewportBoundsInWindow = viewportBoundsInWindow.toIntRect(),
                preferredPlacement = OverlayPreferredPlacement.AboveCenter,
                verticalGapPx = verticalGapPx,
                horizontalMarginPx = horizontalMarginPx,
                fallbackBottomAnchorY = selectionBoundsInWindow.bottomLineRect.bottom.toInt(),
            )
        Popup(
            popupPositionProvider = provider,
            properties = PopupProperties(focusable = false),
        ) {
            content()
        }
    } else {
        content()
    }
}

@Composable
public fun EditorToolbarDivider(modifier: Modifier = Modifier) {
    val colors = LavaTheme.colors
    Box(
        modifier = modifier.width(1.dp).height(18.dp).background(colors.borderSubtle),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun EditorToolbarButton(
    label: String,
    modifier: Modifier = Modifier,
    tooltip: String? = null,
    isActive: Boolean = false,
    enabled: Boolean = true,
    testTag: String? = null,
    fontWeight: FontWeight? = null,
    fontStyle: FontStyle? = null,
    fontFamily: FontFamily? = null,
    textDecoration: TextDecoration? = null,
    onClick: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val buttonContent =
        @Composable {
            val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier

            Box(
                modifier =
                    tagMod
                        .height(26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (isActive) colors.accentSelected else colors.surfaceContainer,
                        )
                        .alpha(if (enabled) 1f else 0.45f)
                        .clickable(enabled = enabled, onClick = onClick)
                        .padding(horizontal = spacing.sm)
                        .focusProperties { canFocus = false },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style =
                        typography.labelMedium.copy(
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

    if (!tooltip.isNullOrBlank()) {
        @Suppress("DEPRECATION")
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(),
            tooltip = {
                PlainTooltip(
                    shape = RoundedCornerShape(4.dp),
                    containerColor = colors.surfaceElevated,
                    contentColor = colors.textPrimary,
                    modifier =
                        Modifier.border(1.dp, colors.borderSubtle, RoundedCornerShape(4.dp))
                            .testTag("toolbar_button_tooltip"),
                ) {
                    Text(
                        text = tooltip,
                        style = typography.labelSmall,
                    )
                }
            },
            state = rememberTooltipState(),
        ) {
            buttonContent()
        }
    } else {
        buttonContent()
    }
}
