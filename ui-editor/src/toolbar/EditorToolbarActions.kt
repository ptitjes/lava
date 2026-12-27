package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.kit.LavaActionSheet
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val IME_HIDE_TIMEOUT_MS = 450L

@Stable
internal class PickerSheetState {
    var pendingOpen: Boolean by mutableStateOf(false)
        private set

    var expanded: Boolean by mutableStateOf(false)
        private set

    val isActive: Boolean
        get() = pendingOpen || expanded

    fun requestOpen() {
        pendingOpen = true
    }

    fun openNow() {
        pendingOpen = false
        expanded = true
    }

    fun dismiss() {
        pendingOpen = false
        expanded = false
    }
}

@Composable
internal fun rememberPickerSheetState(): PickerSheetState {
    val isTouchPlatform = LocalLavaUiCapabilities.current.isTouchPlatform
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val state = remember { PickerSheetState() }

    KeepEditorOverlayActive(state.isActive)

    LaunchedEffect(
        state.pendingOpen,
        isTouchPlatform,
        imeInsets,
        density,
        softwareKeyboardController,
    ) {
        if (!state.pendingOpen) return@LaunchedEffect
        if (isTouchPlatform && imeInsets.getBottom(density) > 0) {
            softwareKeyboardController?.hide()
            withTimeoutOrNull(IME_HIDE_TIMEOUT_MS) {
                snapshotFlow { imeInsets.getBottom(density) == 0 }.first { it }
            }
        }
        state.openNow()
    }

    return state
}

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick or unselect Heading levels 1 through 6.
 */
@Composable
private fun EditorHeadingPickerButton(
    activeHeadingLevel: Int?,
    onSelectHeading: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "Heading Level",
    testTag: String = "toolbar_heading_picker",
) {
    val sheetState = rememberPickerSheetState()

    Box(modifier = modifier) {
        EditorToolbarButton(
            icon = {
                if (activeHeadingLevel != null) {
                    HeadingIcon(level = activeHeadingLevel)
                } else {
                    ParagraphIcon()
                }
            },
            tooltip = tooltip,
            isActive = activeHeadingLevel != null,
            testTag = testTag,
            onClick = { sheetState.requestOpen() },
        )

        LavaActionSheet(
            expanded = sheetState.expanded,
            onDismissRequest = { sheetState.dismiss() },
            title = "Heading level",
        ) {
            for (level in 1..6) {
                val isSelected = activeHeadingLevel == level
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        sheetState.dismiss()
                        onSelectHeading(level)
                    },
                ) {
                    HeadingOptionRow(
                        label = "Heading $level",
                        level = level,
                        isSelected = isSelected,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeadingOptionRow(label: String, level: Int?, isSelected: Boolean) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val colors = LavaTheme.colors
    val tint = if (isSelected) colors.accentPrimary else colors.textSecondary
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (level == null) {
            ParagraphIcon(tint = tint)
        } else {
            HeadingIcon(level = level, tint = tint)
        }
        LavaText(
            text = label,
            style =
                when (level) {
                    1 -> typography.titleLarge
                    2 -> typography.titleMedium
                    3 -> typography.titleSmall
                    else -> typography.bodyLarge
                },
        )
    }
}

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick or unselect a list type (Bullet, Ordered, Task).
 */
@Composable
private fun EditorListPickerButton(
    activeListKind: MdListKind?,
    onSelectList: (MdListKind) -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "List Type",
    testTag: String = "toolbar_list_picker",
) {
    val sheetState = rememberPickerSheetState()
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors

    Box(modifier = modifier) {
        EditorToolbarButton(
            icon = { ListKindIcon(kind = activeListKind ?: MdListKind.Bullet) },
            tooltip = tooltip,
            isActive = activeListKind != null,
            testTag = testTag,
            onClick = { sheetState.requestOpen() },
        )

        LavaActionSheet(
            expanded = sheetState.expanded,
            onDismissRequest = { sheetState.dismiss() },
            title = "List type",
        ) {
            val options =
                listOf(
                    MdListKind.Bullet to "Bulleted list",
                    MdListKind.Ordered to "Numbered list",
                    MdListKind.Task to "Task list",
                )
            for ((kind, label) in options) {
                val isSelected = activeListKind == kind
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        sheetState.dismiss()
                        onSelectList(kind)
                    },
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ListKindIcon(
                            kind = kind,
                            tint = if (isSelected) colors.accentPrimary else colors.textSecondary,
                        )
                        LavaText(text = label)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListKindIcon(
    kind: MdListKind,
    tint: androidx.compose.ui.graphics.Color = io.github.ptitjes.lava.ui.kit.lavaContentColor(),
) {
    when (kind) {
        MdListKind.Bullet -> BulletListIcon(tint = tint)
        MdListKind.Ordered -> OrderedListIcon(tint = tint)
        MdListKind.Task -> TaskListIcon(tint = tint)
    }
}

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick any [MdCalloutKind] admonition wrapper.
 */
@Composable
private fun EditorCalloutPickerButton(
    activeCalloutKind: MdCalloutKind?,
    onSelectCallout: (MdCalloutKind) -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "Callout",
    testTag: String = "toolbar_callout",
) {
    val sheetState = rememberPickerSheetState()
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors

    Box(modifier = modifier) {
        EditorToolbarButton(
            icon = { CalloutIcon(kind = activeCalloutKind ?: MdCalloutKind.Note) },
            tooltip = tooltip,
            isActive = activeCalloutKind != null,
            testTag = testTag,
            onClick = { sheetState.requestOpen() },
        )

        LavaActionSheet(
            expanded = sheetState.expanded,
            onDismissRequest = { sheetState.dismiss() },
            title = "Callout",
        ) {
            for (kind in MdCalloutKind.entries) {
                val isSelected = activeCalloutKind == kind
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        sheetState.dismiss()
                        onSelectCallout(kind)
                    },
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CalloutIcon(
                            kind = kind,
                            tint = if (isSelected) colors.accentPrimary else colors.textSecondary,
                        )
                        LavaText(text = kind.name)
                    }
                }
            }
        }
    }
}

@Composable
private fun KeepEditorOverlayActive(active: Boolean) {
    if (!active) return
    val compactChromeState = LocalCompactChromeState.current ?: return
    DisposableEffect(compactChromeState) {
        compactChromeState.beginEditorOverlay()
        onDispose { compactChromeState.endEditorOverlay() }
    }
}

/**
 * Shared inline formatting actions (Bold, Italic, Underline, Strikethrough, Highlight, Inline Code,
 * Link, Clear Formatting) used across top and compact editor toolbars.
 */
@Composable
internal fun RowScope.EditorToolbarInlineActions(
    activeStyles: Collection<MdSpanStyle>,
    onToggleStyle: (MdSpanStyle) -> Unit,
    onOpenLink: () -> Unit,
    onClearFormatting: () -> Unit,
    showShortcuts: Boolean = true,
    onRemoveHighlight: (() -> Unit)? = null,
) {
    EditorToolbarButton(
        icon = { BoldIcon() },
        tooltip = if (showShortcuts) "Bold (Ctrl+B / Cmd+B)" else "Bold",
        isActive = MdSpanStyle.Bold in activeStyles,
        testTag = "toolbar_bold",
        onClick = { onToggleStyle(MdSpanStyle.Bold) },
    )
    EditorToolbarButton(
        icon = { ItalicIcon() },
        tooltip = if (showShortcuts) "Italic (Ctrl+I / Cmd+I)" else "Italic",
        isActive = MdSpanStyle.Italic in activeStyles,
        testTag = "toolbar_italic",
        onClick = { onToggleStyle(MdSpanStyle.Italic) },
    )
    EditorToolbarButton(
        icon = { UnderlineIcon() },
        tooltip = if (showShortcuts) "Underline (Ctrl+U / Cmd+U)" else "Underline",
        isActive = MdSpanStyle.Underline in activeStyles,
        testTag = "toolbar_underline",
        onClick = { onToggleStyle(MdSpanStyle.Underline) },
    )
    EditorToolbarButton(
        icon = { StrikethroughIcon() },
        tooltip =
            if (showShortcuts) "Strikethrough (Ctrl+Shift+X / Cmd+Shift+X)" else "Strikethrough",
        isActive = MdSpanStyle.Strikethrough in activeStyles,
        testTag = "toolbar_strikethrough",
        onClick = { onToggleStyle(MdSpanStyle.Strikethrough) },
    )
    EditorHighlightInlineAction(
        activeStyles = activeStyles,
        onToggleStyle = onToggleStyle,
        onRemoveHighlight = onRemoveHighlight,
    )
    EditorToolbarButton(
        icon = { InlineCodeIcon() },
        tooltip = if (showShortcuts) "Inline Code (Ctrl+` / Cmd+`)" else "Inline Code",
        isActive = MdSpanStyle.InlineCode in activeStyles,
        testTag = "toolbar_inline_code",
        onClick = { onToggleStyle(MdSpanStyle.InlineCode) },
    )
    EditorToolbarButton(
        icon = { LinkIcon() },
        tooltip = if (showShortcuts) "Add or Edit Link (Ctrl+K / Cmd+K)" else "Add or Edit Link",
        isActive = activeStyles.any { it is MdSpanStyle.Link },
        testTag = "toolbar_link",
        onClick = onOpenLink,
    )
    EditorToolbarButton(
        icon = { ClearFormattingIcon() },
        tooltip = "Clear Formatting",
        testTag = "toolbar_clear",
        onClick = onClearFormatting,
    )
}

/**
 * Shared block-level formatting actions: headings (quick H1-H3 on desktop + H1-H6 picker sheet),
 * list picker sheet (Bullet, Ordered, Task), indent/outdent, blockquote, callout picker sheet
 * (Note/Tip/Info/Warning/Danger), code block, and horizontal rule.
 */
@Composable
internal fun RowScope.EditorToolbarBlockActions(
    blockKind: MdBlockKind,
    wrappers: List<MdBlockWrapper>,
    canIndent: Boolean,
    canOutdent: Boolean,
    showQuickHeadings: Boolean,
    onToggleHeading: (Int) -> Unit,
    onToggleList: (MdListKind) -> Unit,
    onIndent: () -> Unit,
    onOutdent: () -> Unit,
    onToggleQuote: () -> Unit,
    onSelectCallout: (MdCalloutKind) -> Unit,
    onToggleCodeBlock: () -> Unit,
    onToggleHorizontalRule: () -> Unit,
) {
    val isCodeBlock = blockKind is MdBlockKind.CodeBlock
    val isHorizontalRule = blockKind is MdBlockKind.HorizontalRule
    val activeHeadingLevel = (blockKind as? MdBlockKind.Heading)?.level

    EditorToolbarDivider()

    if (!isCodeBlock) {
        if (showQuickHeadings) {
            for (lvl in 1..3) {
                EditorToolbarButton(
                    icon = { HeadingIcon(level = lvl) },
                    tooltip = "Heading $lvl (Ctrl+Alt+$lvl / Cmd+Alt+$lvl)",
                    isActive = activeHeadingLevel == lvl,
                    testTag = "toolbar_h$lvl",
                    onClick = { onToggleHeading(lvl) },
                )
            }
        }
        EditorHeadingPickerButton(
            activeHeadingLevel = activeHeadingLevel,
            onSelectHeading = onToggleHeading,
        )
        EditorToolbarListAndIndentActions(
            wrappers = wrappers,
            canIndent = canIndent,
            canOutdent = canOutdent,
            onToggleList = onToggleList,
            onIndent = onIndent,
            onOutdent = onOutdent,
        )
        EditorToolbarQuoteAndCalloutActions(
            wrappers = wrappers,
            onToggleQuote = onToggleQuote,
            onSelectCallout = onSelectCallout,
        )
    }

    EditorToolbarButton(
        icon = { CodeBlockIcon() },
        tooltip = "Code Block",
        isActive = isCodeBlock,
        testTag = "toolbar_code_block",
        onClick = onToggleCodeBlock,
    )

    if (!isCodeBlock) {
        EditorToolbarButton(
            icon = { HorizontalRuleIcon() },
            tooltip = "Horizontal Rule",
            isActive = isHorizontalRule,
            testTag = "toolbar_horizontal_rule",
            onClick = onToggleHorizontalRule,
        )
    }
}

@Composable
private fun RowScope.EditorToolbarListAndIndentActions(
    wrappers: List<MdBlockWrapper>,
    canIndent: Boolean,
    canOutdent: Boolean,
    onToggleList: (MdListKind) -> Unit,
    onIndent: () -> Unit,
    onOutdent: () -> Unit,
) {
    val activeListKind = (wrappers.lastOrNull() as? MdBlockWrapper.ListItem)?.kind
    EditorListPickerButton(
        activeListKind = activeListKind,
        onSelectList = onToggleList,
    )
    EditorToolbarButton(
        icon = { IndentDecreaseIcon() },
        tooltip = "Decrease Indent (Shift+Tab)",
        enabled = canOutdent,
        testTag = "toolbar_outdent",
        onClick = onOutdent,
    )
    EditorToolbarButton(
        icon = { IndentIncreaseIcon() },
        tooltip = "Increase Indent (Tab)",
        enabled = canIndent,
        testTag = "toolbar_indent",
        onClick = onIndent,
    )
}

@Composable
private fun RowScope.EditorToolbarQuoteAndCalloutActions(
    wrappers: List<MdBlockWrapper>,
    onToggleQuote: () -> Unit,
    onSelectCallout: (MdCalloutKind) -> Unit,
) {
    val innermostWrapper = wrappers.lastOrNull()
    val activeCalloutKind = (innermostWrapper as? MdBlockWrapper.Callout)?.kind
    val isQuoteActive = innermostWrapper is MdBlockWrapper.Blockquote
    EditorToolbarButton(
        icon = { QuoteIcon() },
        tooltip = "Blockquote",
        isActive = isQuoteActive,
        testTag = "toolbar_quote",
        onClick = onToggleQuote,
    )
    EditorCalloutPickerButton(
        activeCalloutKind = activeCalloutKind,
        onSelectCallout = onSelectCallout,
    )
}
