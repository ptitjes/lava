package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.ui.kit.LavaActionSheet
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalCompactChromeState
import io.github.ptitjes.lava.ui.theme.LavaTheme

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick Paragraph (normal text) or Heading levels 1 through 6.
 */
@Composable
public fun EditorHeadingPickerButton(
    activeHeadingLevel: Int?,
    onSelectParagraph: () -> Unit,
    onSelectHeading: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "Heading Level",
    testTag: String = "toolbar_heading_picker",
) {
    var expanded by remember { mutableStateOf(false) }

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
            onClick = { expanded = true },
        )

        KeepEditorOverlayActive(expanded)

        LavaActionSheet(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            title = "Heading level",
        ) {
            selectableItem(
                selected = activeHeadingLevel == null,
                onClick = {
                    expanded = false
                    onSelectParagraph()
                },
            ) {
                HeadingOptionRow(
                    label = "Normal text",
                    level = null,
                    isSelected = activeHeadingLevel == null,
                )
            }

            separator()

            for (level in 1..6) {
                val isSelected = activeHeadingLevel == level
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        expanded = false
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
    val tint = if (isSelected) colors.accentPrimary else colors.textPrimary
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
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
                    else -> typography.bodyMedium
                },
        )
    }
}

/**
 * Toolbar button that opens a [LavaActionSheet] (bottom sheet on touch platforms, dropdown menu on
 * desktop) allowing the user to pick any [MdCalloutKind] admonition wrapper.
 */
@Composable
public fun EditorCalloutPickerButton(
    activeCalloutKind: MdCalloutKind?,
    onSelectCallout: (MdCalloutKind) -> Unit,
    modifier: Modifier = Modifier,
    tooltip: String = "Callout",
    testTag: String = "toolbar_callout",
) {
    var expanded by remember { mutableStateOf(false) }
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val colors = LavaTheme.colors

    Box(modifier = modifier) {
        EditorToolbarButton(
            icon = { CalloutIcon(kind = activeCalloutKind ?: MdCalloutKind.Note) },
            tooltip = tooltip,
            isActive = activeCalloutKind != null,
            testTag = testTag,
            onClick = { expanded = true },
        )

        KeepEditorOverlayActive(expanded)

        LavaActionSheet(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            title = "Callout",
        ) {
            for (kind in MdCalloutKind.entries) {
                val isSelected = activeCalloutKind == kind
                selectableItem(
                    selected = isSelected,
                    onClick = {
                        expanded = false
                        onSelectCallout(kind)
                    },
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CalloutIcon(
                            kind = kind,
                            tint = if (isSelected) colors.accentPrimary else colors.textPrimary,
                        )
                        LavaText(
                            text = kind.name,
                            style = typography.bodyMedium,
                        )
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
 * Shared inline formatting actions (Bold, Italic, Underline, Strikethrough, Inline Code, Link,
 * Clear Formatting) used across top and compact editor toolbars.
 */
@Composable
public fun RowScope.EditorToolbarInlineActions(
    activeStyles: Collection<MdSpanStyle>,
    onToggleStyle: (MdSpanStyle) -> Unit,
    onOpenLink: () -> Unit,
    onClearFormatting: () -> Unit,
    showShortcuts: Boolean = true,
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
 * Shared block-level formatting actions: headings (quick H1-H3 on desktop + H1-H6/Paragraph picker
 * sheet), all list/bullet types (Bullet, Ordered, Task), indent/outdent, blockquote, callout picker
 * sheet (Note/Tip/Info/Warning/Danger), code block, and horizontal rule.
 */
@Composable
public fun RowScope.EditorToolbarBlockActions(
    blockKind: MdBlockKind,
    wrappers: List<MdBlockWrapper>,
    canIndent: Boolean,
    canOutdent: Boolean,
    showQuickHeadings: Boolean,
    onSetParagraph: () -> Unit,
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
            onSelectParagraph = onSetParagraph,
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
    EditorToolbarButton(
        icon = { BulletListIcon() },
        tooltip = "Bulleted List",
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Bullet },
        testTag = "toolbar_bullet_list",
        onClick = { onToggleList(MdListKind.Bullet) },
    )
    EditorToolbarButton(
        icon = { OrderedListIcon() },
        tooltip = "Numbered List",
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Ordered },
        testTag = "toolbar_ordered_list",
        onClick = { onToggleList(MdListKind.Ordered) },
    )
    EditorToolbarButton(
        icon = { TaskListIcon() },
        tooltip = "Task List",
        isActive = wrappers.any { it is MdBlockWrapper.ListItem && it.kind == MdListKind.Task },
        testTag = "toolbar_task_list",
        onClick = { onToggleList(MdListKind.Task) },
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
    val activeCalloutKind =
        wrappers
            .lastOrNull { it is MdBlockWrapper.Callout }
            ?.let { (it as MdBlockWrapper.Callout).kind }
    EditorToolbarButton(
        icon = { QuoteIcon() },
        tooltip = "Blockquote",
        isActive = wrappers.any { it is MdBlockWrapper.Blockquote },
        testTag = "toolbar_quote",
        onClick = onToggleQuote,
    )
    EditorCalloutPickerButton(
        activeCalloutKind = activeCalloutKind,
        onSelectCallout = onSelectCallout,
    )
}
