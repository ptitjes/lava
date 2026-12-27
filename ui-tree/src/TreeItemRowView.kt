@file:Suppress("ForbiddenImport", "LongMethod", "CyclomaticComplexMethod")

package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.isDefaultPersonal
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.kit.LavaDropdownMenu
import io.github.ptitjes.lava.ui.kit.LavaMenuScope
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.screens.tree.ChevronDownIcon
import io.github.ptitjes.lava.ui.screens.tree.ChevronRightIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeBrokenAliasWarningIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentAliasIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderClosedIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderOpenIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeInheritedPinIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMoreActionsIcon
import io.github.ptitjes.lava.ui.screens.tree.TreePinIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeRootIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TreeItemRowView(
    row: TreeItemRow,
    isSelected: Boolean,
    isPreview: Boolean,
    onSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
    isRenaming: Boolean = false,
    renamingInitialText: String? = null,
    renamingSelectionStart: Int = 0,
    renamingSelectionEnd: Int = 0,
    onRenameSubmit: (String) -> Unit = {},
    onRenameCancel: () -> Unit = {},
    onRelinkAlias: (String) -> Unit = {},
    onRemoveAlias: () -> Unit = {},
    onShareRoot: () -> Unit = {},
    onOpenActionSheet: () -> Unit = {},
    contextMenuOpen: Boolean = false,
    onDismissContextMenu: () -> Unit = {},
    contextMenuContent: (LavaMenuScope.() -> Unit)? = null,
    dropTarget: TreeDropTarget? = null,
    isDragged: Boolean = false,
    stageAdapters: List<DocumentStageAdapter> = emptyList(),
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val capabilities = LocalLavaUiCapabilities.current
    val isTouch = capabilities.isTouchPlatform
    val rowHeight = if (isTouch) 44.dp else 28.dp
    val chevronBoxSize = if (isTouch) 44.dp else 20.dp

    val isTarget = dropTarget != null && dropTarget.targetNodeId == row.id
    val isCycleForbidden = isTarget && !dropTarget.isValid

    val backgroundColor =
        when {
            isCycleForbidden -> colors.error.copy(alpha = 0.1f)
            isTarget && dropTarget.position == TreeDropPosition.Into -> colors.accentMuted
            isSelected -> colors.accentSelected
            isPreview -> colors.accentMuted
            isDragged -> colors.surfaceContainer
            else -> Color.Transparent
        }

    val textColor =
        when {
            isCycleForbidden -> colors.error
            isSelected -> colors.accentPrimary
            row is TreeItemRow.DocAliasRow && row.isBroken -> colors.warning
            else -> colors.textPrimary
        }

    val borderModifier =
        when {
            isCycleForbidden -> Modifier.border(1.5.dp, colors.error, RoundedCornerShape(4.dp))
            isTarget && dropTarget.position == TreeDropPosition.Into ->
                Modifier.border(1.dp, colors.accentPrimary, RoundedCornerShape(4.dp))
            else -> Modifier
        }

    val clickModifier =
        if (isTouch) {
            Modifier.combinedClickable(
                onClick = onSelect,
                onLongClick = onOpenActionSheet,
            )
        } else {
            Modifier.pointerInput(row.id) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (
                                event.type == PointerEventType.Press &&
                                    event.buttons.isSecondaryPressed
                            ) {
                                event.changes.forEach { it.consume() }
                                onOpenActionSheet()
                            }
                        }
                    }
                }
                .clickable { onSelect() }
        }

    Box(
        modifier = modifier.fillMaxWidth().height(rowHeight),
    ) {
        // Insertion indicator above
        if (isTarget && dropTarget.isValid && dropTarget.position == TreeDropPosition.Above) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter)
                        .background(colors.accentPrimary),
            )
        }

        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .height(rowHeight)
                    .then(borderModifier)
                    .clip(RoundedCornerShape(4.dp))
                    .background(backgroundColor)
                    .then(clickModifier)
                    .padding(end = if (isTouch) 0.dp else spacing.sm)
                    .testTag("tree_row_${row.id}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Visual guidelines indentation block
            if (row.depth > 0) {
                TreeGuidelineCanvas(
                    depth = row.depth,
                    activeGuidelineDepths = row.activeGuidelineDepths,
                    isLastSibling = row.isLastSibling,
                    modifier = Modifier.height(IntrinsicSize.Max),
                )
            }

            // Chevron expand/collapse toggle for roots & folders
            Box(
                modifier =
                    Modifier.size(chevronBoxSize)
                        .clickable(
                            enabled = row is TreeItemRow.RootRow || row is TreeItemRow.FolderRow,
                            onClick = onToggleExpand,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                when (row) {
                    is TreeItemRow.RootRow -> {
                        if (row.isExpanded) {
                            ChevronDownIcon(tint = colors.textMuted, size = 12.dp)
                        } else {
                            ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                        }
                    }
                    is TreeItemRow.FolderRow -> {
                        if (row.isExpanded) {
                            ChevronDownIcon(tint = colors.textMuted, size = 12.dp)
                        } else {
                            ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                        }
                    }
                    else -> Spacer(modifier = Modifier.size(12.dp))
                }
            }

            // Node Type Icon
            when (row) {
                is TreeItemRow.RootRow -> {
                    TreeRootIcon(
                        tint = if (row.isShared) colors.accentPrimary else colors.textPrimary,
                        size = 16.dp,
                    )
                }
                is TreeItemRow.FolderRow -> {
                    if (row.isExpanded) {
                        TreeFolderOpenIcon(tint = colors.accentPrimary, size = 16.dp)
                    } else {
                        TreeFolderClosedIcon(tint = colors.textSecondary, size = 16.dp)
                    }
                }
                is TreeItemRow.DocRefRow -> {
                    val iconTint =
                        when {
                            isSelected -> colors.accentPrimary
                            isPreview -> colors.accentHover
                            else -> colors.textSecondary
                        }
                    val adapter = stageAdapters.firstOrNull { it.docTypeId == row.docTypeId }
                    if (adapter != null) {
                        adapter.RenderIcon(tint = iconTint, modifier = Modifier.size(16.dp))
                    } else {
                        when (row.docTypeId) {
                            DocTypeIds.MARKDOWN_LD ->
                                TreeMarkdownLdDocumentIcon(tint = iconTint, size = 16.dp)
                            DocTypeIds.MARKDOWN ->
                                TreeMarkdownDocumentIcon(tint = iconTint, size = 16.dp)
                            DocTypeIds.TEXT -> TreeTextDocumentIcon(tint = iconTint, size = 16.dp)
                            else -> TreeDocumentIcon(tint = iconTint, size = 16.dp)
                        }
                    }
                }
                is TreeItemRow.DocAliasRow -> {
                    if (row.isBroken) {
                        TreeBrokenAliasWarningIcon(tint = colors.warning, size = 16.dp)
                    } else {
                        TreeDocumentAliasIcon(tint = colors.accentHover, size = 16.dp)
                    }
                }
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Node Name / Inline Renaming
            val name =
                when (row) {
                    is TreeItemRow.RootRow -> row.name
                    is TreeItemRow.FolderRow -> row.name
                    is TreeItemRow.DocRefRow -> row.name
                    is TreeItemRow.DocAliasRow -> row.name
                }

            if (isRenaming && !isTouch) {
                val renameTextState =
                    remember(renamingInitialText, renamingSelectionStart, renamingSelectionEnd) {
                        val initial = renamingInitialText ?: name
                        val start = renamingSelectionStart.coerceIn(0, initial.length)
                        val end = renamingSelectionEnd.coerceIn(start, initial.length)
                        TextFieldState(
                            initialText = initial,
                            initialSelection = TextRange(start, end),
                        )
                    }
                val renameFocusRequester = remember { FocusRequester() }
                LaunchedEffect(isRenaming) {
                    if (isRenaming) {
                        renameFocusRequester.requestFocus()
                    }
                }

                BasicTextField(
                    state = renameTextState,
                    modifier =
                        Modifier.weight(1f)
                            .focusRequester(renameFocusRequester)
                            .background(colors.surfaceContainer, RoundedCornerShape(2.dp))
                            .border(1.dp, colors.accentPrimary, RoundedCornerShape(2.dp))
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .onKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown) {
                                    when (keyEvent.key) {
                                        Key.Enter -> {
                                            onRenameSubmit(renameTextState.text.toString())
                                            true
                                        }
                                        Key.Escape -> {
                                            onRenameCancel()
                                            true
                                        }
                                        else -> false
                                    }
                                } else false
                            },
                    textStyle = typography.bodySmall.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accentPrimary),
                    lineLimits = TextFieldLineLimits.SingleLine,
                )
            } else {
                val isBrokenAlias = row is TreeItemRow.DocAliasRow && row.isBroken
                val fontStyle =
                    if (row is TreeItemRow.DocAliasRow) FontStyle.Italic else FontStyle.Normal
                val textDecoration = if (isBrokenAlias) TextDecoration.LineThrough else null

                LavaText(
                    text = name,
                    style =
                        typography.bodySmall.copy(
                            fontWeight =
                                if (row is TreeItemRow.RootRow) FontWeight.SemiBold
                                else FontWeight.Normal,
                            fontStyle = fontStyle,
                            textDecoration = textDecoration,
                        ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            // Trailing metadata badges & repair actions
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isCycleForbidden) {
                    LavaText(
                        text =
                            dropTarget.errorMessage ?: "Cannot move folder into its own subfolder",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.error,
                        maxLines = 1,
                    )
                } else if (isTarget && dropTarget.isAliasCreation) {
                    LavaText(
                        text = "alias",
                        style = typography.labelSmall.copy(fontSize = 9.sp),
                        color = colors.accentHover,
                    )
                }

                // Shared Root multi-user role badge
                if (row is TreeItemRow.RootRow && row.isShared) {
                    val (roleBg, roleText) =
                        when (row.role) {
                            AccessRole.Owner ->
                                Color(0xFF6B46C1).copy(alpha = 0.2f) to Color(0xFFB794F4)
                            AccessRole.Editor ->
                                Color(0xFF2B6CB0).copy(alpha = 0.2f) to Color(0xFF90CDF4)
                            AccessRole.Viewer -> colors.surfaceContainer to colors.textMuted
                        }
                    Box(
                        modifier =
                            Modifier.clip(RoundedCornerShape(3.dp))
                                .background(roleBg)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        LavaText(
                            text =
                                when (row.role) {
                                    AccessRole.Owner -> "Owner"
                                    AccessRole.Editor -> "Editor"
                                    AccessRole.Viewer -> "Viewer"
                                },
                            style =
                                typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = roleText,
                        )
                    }
                }

                // Solid pin vs Inherited pin
                if (row.isPinned) {
                    TreePinIcon(tint = colors.accentPrimary, isSolid = true, size = 12.dp)
                } else if (row.isInheritedPin) {
                    TreeInheritedPinIcon(tint = colors.textMuted.copy(alpha = 0.6f), size = 12.dp)
                }

                if (
                    !isTouch &&
                        row is TreeItemRow.RootRow &&
                        !row.rootId.toRootId().isDefaultPersonal()
                ) {
                    StatusBadge(
                        text = "Share",
                        modifier = Modifier.testTag("btn_share_root_${row.rootId}"),
                        textColor = colors.accentPrimary,
                        backgroundColor = colors.surfaceContainer,
                        style = typography.labelSmall.copy(fontSize = 9.sp),
                        cornerRadius = 3.dp,
                        horizontalPadding = 4.dp,
                        verticalPadding = 1.dp,
                        onClick = onShareRoot,
                    )
                }

                if (row is TreeItemRow.FolderRow && row.childCount > 0) {
                    LavaText(
                        text = "${row.childCount}",
                        style = typography.labelSmall.copy(fontSize = 10.sp),
                        color = colors.textMuted,
                    )
                }

                // Broken alias amber warning badge and repair actions
                if (row is TreeItemRow.DocAliasRow && row.isBroken) {
                    Box(
                        modifier =
                            Modifier.clip(RoundedCornerShape(3.dp))
                                .background(colors.warning.copy(alpha = 0.2f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        LavaText(
                            text = "broken",
                            style =
                                typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            color = colors.warning,
                        )
                    }
                    if (!isTouch) {
                        StatusBadge(
                            text = "Relink",
                            textColor = colors.accentPrimary,
                            backgroundColor = colors.surfaceContainer,
                            style = typography.labelSmall.copy(fontSize = 9.sp),
                            cornerRadius = 3.dp,
                            horizontalPadding = 4.dp,
                            verticalPadding = 1.dp,
                            onClick = { onRelinkAlias("") },
                        )
                        StatusBadge(
                            text = "Remove",
                            textColor = colors.error,
                            backgroundColor = colors.surfaceContainer,
                            style = typography.labelSmall.copy(fontSize = 9.sp),
                            cornerRadius = 3.dp,
                            horizontalPadding = 4.dp,
                            verticalPadding = 1.dp,
                            onClick = onRemoveAlias,
                        )
                    }
                }

                if (isTouch) {
                    Box(
                        modifier =
                            Modifier.size(44.dp)
                                .clickable(onClick = onOpenActionSheet)
                                .testTag("tree_row_overflow_${row.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        TreeMoreActionsIcon(tint = colors.textMuted, size = 16.dp)
                    }
                }
            }
        }

        // Insertion indicator below
        if (isTarget && dropTarget.isValid && dropTarget.position == TreeDropPosition.Below) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.BottomCenter)
                        .background(colors.accentPrimary),
            )
        }

        if (!isTouch && contextMenuOpen && contextMenuContent != null) {
            LavaDropdownMenu(
                expanded = true,
                onDismissRequest = onDismissContextMenu,
                modifier = Modifier.testTag("tree_context_menu"),
                content = contextMenuContent,
            )
        }
    }
}
