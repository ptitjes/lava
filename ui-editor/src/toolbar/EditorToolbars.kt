package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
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
import io.github.ptitjes.lava.ui.contracts.SelectionOverlayBounds
import io.github.ptitjes.lava.ui.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.editor.layout.toIntRect
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaSelectableIconButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTooltip
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.ProvideLavaContentColor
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

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer)
                .drawWithContent {
                    drawContent()
                    drawLine(
                        color = colors.borderSubtle,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                    )
                    drawLine(
                        color = colors.borderSubtle,
                        start = Offset(0f, size.height),
                        end = Offset(size.width, size.height),
                    )
                }
                .testTag("editor_action_toolbar"),
    ) {
        Row(
            modifier =
                Modifier.horizontalScroll(rememberScrollState())
                    .widthIn(min = maxWidth)
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Leading formatting & history actions
            Row(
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

            // Trailing presence/collaborator controls and Edit / View Mode Toggle
            Row(
                modifier = Modifier.padding(start = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                trailingActions()

                LavaSegmentedControl(
                    segments =
                        listOf(
                            LavaSegment(
                                value = EditorMode.Edit,
                                tooltip = "Edit Mode",
                                testTag = "toolbar_mode_edit",
                                content = { EditModeIcon() },
                            ),
                            LavaSegment(
                                value = EditorMode.View,
                                tooltip = "View Mode (Read-Only)",
                                testTag = "toolbar_mode_view",
                                content = { ViewModeIcon() },
                            ),
                        ),
                    selected = mode,
                    onSelect = onModeChange,
                )
            }
        }
    }
}

private val LocalCompactIslandToolbar = compositionLocalOf { false }

/**
 * Floating pill-shaped editing toolbar island rendered as a bottom overlay on compact (phone)
 * viewports when the editor has cursor focus or an active selection.
 */
@Composable
public fun CompactEditorToolbarIsland(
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
    val pillShape = RoundedCornerShape(28.dp)

    Box(
        modifier =
            modifier
                .padding(horizontal = spacing.compactIslandHorizontalPadding, vertical = spacing.xs)
                .clip(pillShape)
                .background(colors.surfaceElevated)
                .pointerInput(Unit) {}
                .testTag("compact_editor_toolbar_island"),
    ) {
        CompositionLocalProvider(
            LocalEditorIconSize provides 24.dp,
            LocalCompactIslandToolbar provides true,
        ) {
            Row(
                modifier =
                    Modifier.horizontalScroll(rememberScrollState())
                        .padding(horizontal = spacing.xs, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (mode == EditorMode.Edit) {
                    EditorToolbarButton(
                        icon = { UndoIcon() },
                        tooltip = "Undo",
                        enabled = canUndo,
                        testTag = "toolbar_undo",
                        onClick = onUndo,
                    )
                    EditorToolbarButton(
                        icon = { RedoIcon() },
                        tooltip = "Redo",
                        enabled = canRedo,
                        testTag = "toolbar_redo",
                        onClick = onRedo,
                    )

                    formattingActions()
                }

                trailingActions()

                EditorToolbarDivider()

                EditorModeSegmentedControl(mode = mode, onModeChange = onModeChange)
            }
        }
    }
}

@Composable
private fun EditorModeSegmentedControl(
    mode: EditorMode,
    onModeChange: (EditorMode) -> Unit,
) {
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(
                    value = EditorMode.Edit,
                    tooltip = "Edit Mode",
                    testTag = "toolbar_mode_edit",
                    content = { EditModeIcon() },
                ),
                LavaSegment(
                    value = EditorMode.View,
                    tooltip = "View Mode (Read-Only)",
                    testTag = "toolbar_mode_view",
                    content = { ViewModeIcon() },
                ),
            ),
        selected = mode,
        onSelect = onModeChange,
    )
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
    val isTouchPlatform = LocalLavaUiCapabilities.current.isTouchPlatform
    val showShortcuts = !isTouchPlatform

    val content: @Composable () -> Unit = {
        val barBody: @Composable () -> Unit = {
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
                EditorInlineActionBarRow(
                    mode = mode,
                    selection = selection,
                    documentLength = documentLength,
                    showShortcuts = showShortcuts,
                    onCut = onCut,
                    onCopy = onCopy,
                    onPaste = onPaste,
                    onSelectAll = onSelectAll,
                    inlineFormattingActions = inlineFormattingActions,
                )
            }
        }
        if (isTouchPlatform) {
            CompositionLocalProvider(
                LocalEditorIconSize provides 20.dp,
                LocalCompactIslandToolbar provides true,
                content = barBody,
            )
        } else {
            barBody()
        }
    }

    if (selectionBoundsInWindow != null && viewportBoundsInWindow != null) {
        val verticalGapPx = with(density) { spacing.sm.roundToPx() }
        val horizontalMarginPx = with(density) { spacing.sm.roundToPx() }
        val handleClearancePx = if (isTouchPlatform) with(density) { 24.dp.roundToPx() } else 0
        val provider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = selectionBoundsInWindow.topLineRect.toIntRect(),
                viewportBoundsInWindow = viewportBoundsInWindow.toIntRect(),
                preferredPlacement = OverlayPreferredPlacement.AboveCenter,
                verticalGapPx = verticalGapPx,
                horizontalMarginPx = horizontalMarginPx,
                fallbackBottomAnchorY =
                    selectionBoundsInWindow.bottomLineRect.bottom.toInt() + handleClearancePx,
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

private fun inlineActionTooltip(
    label: String,
    shortcut: String,
    showShortcuts: Boolean,
): String = if (showShortcuts) "$label ($shortcut)" else label

@Composable
private fun EditorInlineActionBarRow(
    mode: EditorMode,
    selection: EditorSelection,
    documentLength: Int,
    showShortcuts: Boolean,
    onCut: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onSelectAll: () -> Unit,
    inlineFormattingActions: @Composable RowScope.() -> Unit,
) {
    val isEditable = mode == EditorMode.Edit
    val canSelectAll = selection.minIndex > 0 || selection.maxIndex < documentLength
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isEditable) {
            inlineFormattingActions()
            if (!selection.isCollapsed) {
                EditorToolbarButton(
                    icon = { CutIcon() },
                    tooltip = inlineActionTooltip("Cut", "Ctrl+X / Cmd+X", showShortcuts),
                    testTag = "inline_cut",
                    onClick = onCut,
                )
            }
        }
        if (!selection.isCollapsed) {
            EditorToolbarButton(
                icon = { CopyIcon() },
                tooltip = inlineActionTooltip("Copy", "Ctrl+C / Cmd+C", showShortcuts),
                testTag = "inline_copy",
                onClick = onCopy,
            )
        }
        if (isEditable) {
            EditorToolbarButton(
                icon = { PasteIcon() },
                tooltip = inlineActionTooltip("Paste", "Ctrl+V / Cmd+V", showShortcuts),
                testTag = "inline_paste",
                onClick = onPaste,
            )
        }
        if (canSelectAll) {
            EditorToolbarButton(
                icon = { SelectAllIcon() },
                tooltip = inlineActionTooltip("Select All", "Ctrl+A / Cmd+A", showShortcuts),
                testTag = "inline_select_all",
                onClick = onSelectAll,
            )
        }
    }
}

@Composable
public fun EditorToolbarDivider(modifier: Modifier = Modifier) {
    val colors = LavaTheme.colors
    Box(
        modifier = modifier.width(1.dp).height(18.dp).background(colors.borderSubtle),
    )
}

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

    val isCompactIsland = LocalCompactIslandToolbar.current
    val buttonContent =
        @Composable {
            EditorToolbarButtonInner(
                modifier = if (testTag != null) modifier.testTag(testTag) else modifier,
                isActive = isActive,
                enabled = enabled,
                isCompactIsland = isCompactIsland,
                contentColor = contentColor,
                icon = icon,
                label = label,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                fontFamily = fontFamily,
                textDecoration = textDecoration,
                onClick = onClick,
            )
        }

    if (!tooltip.isNullOrBlank()) {
        LavaTooltip(
            tooltip = {
                LavaText(
                    text = tooltip,
                    style = typography.labelSmall,
                    modifier = Modifier.testTag("toolbar_button_tooltip"),
                )
            },
        ) {
            buttonContent()
        }
    } else {
        buttonContent()
    }
}

@Composable
private fun EditorToolbarButtonInner(
    modifier: Modifier,
    isActive: Boolean,
    enabled: Boolean,
    isCompactIsland: Boolean,
    contentColor: androidx.compose.ui.graphics.Color,
    icon: (@Composable () -> Unit)?,
    label: String?,
    fontWeight: FontWeight?,
    fontStyle: FontStyle?,
    fontFamily: FontFamily?,
    textDecoration: TextDecoration?,
    onClick: () -> Unit,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val hPadding =
        when {
            isCompactIsland && icon != null && label == null -> 0.dp
            isCompactIsland -> spacing.xs
            icon != null && label == null -> spacing.xs
            else -> spacing.sm
        }
    val buttonMinSize = if (isCompactIsland) 34.dp else 26.dp

    LavaSelectableIconButton(
        selected = isActive,
        onClick = onClick,
        enabled = enabled,
        modifier =
            modifier.height(buttonMinSize).sizeIn(minWidth = buttonMinSize).focusProperties {
                canFocus = false
            },
    ) {
        ProvideLavaContentColor(contentColor) {
            Box(
                modifier = Modifier.padding(horizontal = hPadding),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) {
                    icon()
                } else if (label != null) {
                    LavaText(
                        text = label,
                        style =
                            typography.labelMedium.copy(
                                fontWeight = fontWeight ?: FontWeight.Medium,
                                fontStyle = fontStyle,
                                fontFamily = fontFamily,
                                textDecoration = textDecoration,
                                fontSize = if (isCompactIsland) 14.sp else 12.sp,
                            ),
                        color = contentColor,
                    )
                }
            }
        }
    }
}
