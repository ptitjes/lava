package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
 * (`RichTextEditorView`), and Stage 3 (`MdLdEditorView`).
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
        // Horizontally scrollable leading formatting & history actions
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (mode == EditorMode.Edit) {
                EditorToolbarButton(
                    icon = { UndoIcon() },
                    tooltip = "Undo (Ctrl+Z / Cmd+Z)",
                    enabled = canUndo,
                    testTag = "toolbar_undo",
                    onClick = onUndo,
                )
                EditorToolbarButton(
                    icon = { RedoIcon() },
                    tooltip = "Redo (Ctrl+Shift+Z / Cmd+Shift+Z)",
                    enabled = canRedo,
                    testTag = "toolbar_redo",
                    onClick = onRedo,
                )

                formattingActions()
            }
        }

        // Pinned trailing presence and collaborator controls
        trailingActions()

        // Pinned Edit / View Mode Toggle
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
                icon = { EditModeIcon() },
                tooltip = "Edit Mode",
                isActive = mode == EditorMode.Edit,
                testTag = "toolbar_mode_edit",
                onClick = { onModeChange(EditorMode.Edit) },
            )
            EditorToolbarButton(
                icon = { ViewModeIcon() },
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
                            icon = { CutIcon() },
                            tooltip = "Cut (Ctrl+X / Cmd+X)",
                            testTag = "inline_cut",
                            onClick = onCut,
                        )
                        EditorToolbarButton(
                            icon = { CopyIcon() },
                            tooltip = "Copy (Ctrl+C / Cmd+C)",
                            testTag = "inline_copy",
                            onClick = onCopy,
                        )
                    }
                    EditorToolbarButton(
                        icon = { PasteIcon() },
                        tooltip = "Paste (Ctrl+V / Cmd+V)",
                        testTag = "inline_paste",
                        onClick = onPaste,
                    )
                    if (selection.minIndex > 0 || selection.maxIndex < documentLength) {
                        EditorToolbarButton(
                            icon = { SelectAllIcon() },
                            tooltip = "Select All (Ctrl+A / Cmd+A)",
                            testTag = "inline_select_all",
                            onClick = onSelectAll,
                        )
                    }
                } else {
                    // Strictly read-only in View mode: only Copy and Select All
                    if (!selection.isCollapsed) {
                        EditorToolbarButton(
                            icon = { CopyIcon() },
                            tooltip = "Copy (Ctrl+C / Cmd+C)",
                            testTag = "inline_copy",
                            onClick = onCopy,
                        )
                    }
                    if (selection.minIndex > 0 || selection.maxIndex < documentLength) {
                        EditorToolbarButton(
                            icon = { SelectAllIcon() },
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
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: (@Composable () -> Unit)? = null,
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

    val contentColor =
        when {
            !enabled -> colors.textMuted
            isActive -> colors.accentPrimary
            else -> colors.textPrimary
        }

    val buttonContent =
        @Composable {
            val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
            val hPadding = if (icon != null && label == null) spacing.xs else spacing.sm

            Box(
                modifier =
                    tagMod
                        .height(26.dp)
                        .sizeIn(minWidth = 26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (isActive) colors.accentSelected else colors.surfaceContainer,
                        )
                        .alpha(if (enabled) 1f else 0.45f)
                        .clickable(enabled = enabled, onClick = onClick)
                        .padding(horizontal = hPadding)
                        .focusProperties { canFocus = false },
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides contentColor) {
                    if (icon != null) {
                        icon()
                    } else if (label != null) {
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
                            color = contentColor,
                        )
                    }
                }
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
