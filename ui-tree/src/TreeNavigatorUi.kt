@file:Suppress("ForbiddenImport", "LongMethod", "CyclomaticComplexMethod")

package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.foundation.isDefaultPersonal
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.name
import io.github.ptitjes.lava.ui.icons.EditorIcons
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.icons.TreeIcons
import io.github.ptitjes.lava.ui.kit.LavaActionSheet
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDefaults
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaInputOutline
import io.github.ptitjes.lava.ui.kit.LavaMenuScope
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.lavaContentColor
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderClosedIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderIcon
import io.github.ptitjes.lava.ui.screens.tree.TreePersonalRootIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeRootIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeSharedRootIcon
import io.github.ptitjes.lava.ui.screens.workbench.LocalToolWindowActionIconSize
import io.github.ptitjes.lava.ui.screens.workbench.LocalToolWindowHeaderActions
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowActionButton
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowAddIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowCollapseAllIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowExpandAllIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowJoinRootIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowRevealIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.first

@CircuitInject(TreeNavigatorScreen::class, AppScope::class)
@Composable
public fun TreeNavigatorUi(
    state: TreeNavigatorScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val capabilities = LocalLavaUiCapabilities.current
    val focusRequester = remember { FocusRequester() }
    val lazyListState = rememberLazyListState()

    var actionSheetRow by remember { mutableStateOf<TreeItemRow?>(null) }
    var renameDialogRow by remember { mutableStateOf<TreeItemRow?>(null) }
    var deleteConfirmRow by remember { mutableStateOf<TreeItemRow?>(null) }
    var moveSheetRow by remember { mutableStateOf<TreeItemRow?>(null) }
    var pendingTouchAction by remember { mutableStateOf<PendingTouchAction?>(null) }

    LaunchedEffect(actionSheetRow, pendingTouchAction) {
        val pending = pendingTouchAction ?: return@LaunchedEffect
        if (actionSheetRow != null) return@LaunchedEffect
        withFrameNanos {}
        when (pending) {
            is PendingTouchAction.Rename -> renameDialogRow = pending.row
            is PendingTouchAction.Delete -> deleteConfirmRow = pending.row
            is PendingTouchAction.Move -> moveSheetRow = pending.row
        }
        pendingTouchAction = null
    }

    val onRequestRename: (TreeItemRow) -> Unit = { row ->
        actionSheetRow = null
        if (capabilities.isTouchPlatform) {
            pendingTouchAction = PendingTouchAction.Rename(row)
        } else {
            state.eventSink(TreeNavigatorScreen.Event.StartRenaming(row.id))
        }
    }
    val onRequestMove: (TreeItemRow) -> Unit = { row ->
        actionSheetRow = null
        if (capabilities.isTouchPlatform) {
            pendingTouchAction = PendingTouchAction.Move(row)
        } else {
            moveSheetRow = row
        }
    }
    val onRequestDelete: (TreeItemRow) -> Unit = { row ->
        actionSheetRow = null
        if (capabilities.isTouchPlatform) {
            pendingTouchAction = PendingTouchAction.Delete(row)
        } else {
            deleteConfirmRow = row
        }
    }

    // Scroll selected item into view only when it is not already fully visible
    LaunchedEffect(state.selectedNodeId) {
        val selectedId = state.selectedNodeId ?: return@LaunchedEffect
        val idx = state.linearizedItems.indexOfFirst { it.id == selectedId }
        if (idx == -1) return@LaunchedEffect
        if (lazyListState.layoutInfo.visibleItemsInfo.isEmpty()) {
            snapshotFlow { lazyListState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        }
        val layoutInfo = lazyListState.layoutInfo
        val visibleStart = layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding
        val visibleEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
        if (visibleItem == null) {
            lazyListState.animateScrollToItem(idx)
        } else {
            val itemStart = visibleItem.offset
            val itemEnd = visibleItem.offset + visibleItem.size
            if (itemStart < visibleStart) {
                lazyListState.animateScrollToItem(idx)
            } else if (itemEnd > visibleEnd) {
                lazyListState.animateScrollBy((itemEnd - visibleEnd).toFloat())
            }
        }
    }

    val selectedRow =
        remember(state.linearizedItems, state.selectedNodeId) {
            state.linearizedItems.firstOrNull { it.id == state.selectedNodeId }
        }
    val activeRootId: String = selectedRow?.rootId ?: state.roots.firstOrNull()?.rootId?.value ?: ""
    val activeFolderId =
        when (selectedRow) {
            is TreeItemRow.FolderRow -> selectedRow.id
            is TreeItemRow.DocRefRow -> selectedRow.parentId
            is TreeItemRow.DocAliasRow -> selectedRow.parentId
            else -> null
        }

    val headerActionsState = LocalToolWindowHeaderActions.current
    if (headerActionsState != null) {
        SideEffect {
            headerActionsState.actions = {
                TreeNavigatorHeaderActions(
                    state = state,
                    activeRootId = activeRootId,
                    activeFolderId = activeFolderId,
                    onMenuOpenChange = { isOpen -> headerActionsState.keepActionsVisible = isOpen },
                )
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                headerActionsState.actions = null
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().background(colors.surfaceSidebar),
        ) {
            if (headerActionsState == null) {
                val headerHeight = if (capabilities.isTouchPlatform) 44.dp else 30.dp
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .height(headerHeight)
                            .padding(horizontal = spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        TreeNavigatorHeaderActions(
                            state = state,
                            activeRootId = activeRootId,
                            activeFolderId = activeFolderId,
                        )
                    }
                }
            }
            // Search / Filter Input Field
            if (state.searchQuery.isNotEmpty() || state.linearizedItems.size > 15) {
                Box(modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xxs)) {
                    val searchFilterState =
                        rememberSyncedTextFieldState(
                            value = state.searchQuery,
                            onValueChange = {
                                state.eventSink(TreeNavigatorScreen.Event.UpdateSearchFilter(it))
                            },
                        )
                    LavaTextField(
                        state = searchFilterState,
                        placeholder = {
                            LavaText(
                                "Filter files...",
                                style = typography.bodySmall,
                                color = colors.textMuted,
                            )
                        },
                        modifier =
                            Modifier.fillMaxWidth().height(28.dp).testTag("tree_filter_input"),
                        singleLine = true,
                    )
                }
            }

            // Linearized Tree View
            LazyColumn(
                state = lazyListState,
                contentPadding = PaddingValues(horizontal = spacing.xs, vertical = spacing.xxs),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier =
                    Modifier.fillMaxSize().focusRequester(focusRequester).focusable().onKeyEvent {
                        keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (keyEvent.key) {
                            Key.DirectionDown -> {
                                state.eventSink(
                                    TreeNavigatorScreen.Event.NavigateDown(
                                        extendSelection = keyEvent.isShiftPressed,
                                    ),
                                )
                                true
                            }
                            Key.DirectionUp -> {
                                state.eventSink(
                                    TreeNavigatorScreen.Event.NavigateUp(
                                        extendSelection = keyEvent.isShiftPressed,
                                    ),
                                )
                                true
                            }
                            Key.DirectionRight -> {
                                state.eventSink(TreeNavigatorScreen.Event.NavigateRight)
                                true
                            }
                            Key.DirectionLeft -> {
                                state.eventSink(TreeNavigatorScreen.Event.NavigateLeft)
                                true
                            }
                            Key.Spacebar -> {
                                state.eventSink(TreeNavigatorScreen.Event.QuickPreview())
                                true
                            }
                            Key.Enter -> {
                                state.eventSink(TreeNavigatorScreen.Event.ActivateSelected)
                                true
                            }
                            Key.F2 -> {
                                val selectedId = state.selectedNodeId
                                if (selectedId != null && state.renaming == null) {
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.StartRenaming(selectedId),
                                    )
                                    true
                                } else false
                            }
                            else -> false
                        }
                    },
            ) {
                items(
                    items = state.linearizedItems,
                    key = { it.id },
                ) { row ->
                    val isSelected =
                        state.selectedNodeId == row.id || state.selectedNodeIds.contains(row.id)
                    val isPreview =
                        state.previewDocId != null &&
                            ((row is TreeItemRow.DocRefRow && row.docId == state.previewDocId) ||
                                (row is TreeItemRow.DocAliasRow && row.docId == state.previewDocId))
                    val renaming = state.renaming
                    val isRenaming = renaming?.nodeId == row.id
                    val drag = state.drag

                    TreeItemRowView(
                        row = row,
                        isSelected = isSelected,
                        isPreview = isPreview,
                        onSelect = {
                            state.eventSink(TreeNavigatorScreen.Event.SelectNode(row.id))
                        },
                        onToggleExpand = {
                            state.eventSink(TreeNavigatorScreen.Event.ToggleExpand(row.id))
                        },
                        isRenaming = isRenaming,
                        renamingInitialText = if (isRenaming) renaming.initialText else null,
                        renamingSelectionStart = if (isRenaming) renaming.selectionStart else 0,
                        renamingSelectionEnd = if (isRenaming) renaming.selectionEnd else 0,
                        onRenameSubmit = { newName ->
                            state.eventSink(
                                TreeNavigatorScreen.Event.SubmitRenaming(
                                    row.rootId,
                                    row.id,
                                    newName,
                                ),
                            )
                        },
                        onRenameCancel = {
                            state.eventSink(TreeNavigatorScreen.Event.CancelRenaming)
                        },
                        onRelinkAlias = { newTargetDocId ->
                            state.eventSink(
                                TreeNavigatorScreen.Event.RelinkAlias(
                                    row.rootId,
                                    row.id,
                                    newTargetDocId,
                                ),
                            )
                        },
                        onRemoveAlias = {
                            state.eventSink(
                                TreeNavigatorScreen.Event.RemoveBrokenAlias(row.rootId, row.id),
                            )
                        },
                        onShareRoot = {
                            state.eventSink(TreeNavigatorScreen.Event.OpenShareRoot(row.rootId))
                        },
                        onOpenActionSheet = {
                            actionSheetRow = row
                        },
                        contextMenuOpen =
                            !capabilities.isTouchPlatform && actionSheetRow?.id == row.id,
                        onDismissContextMenu = {
                            if (actionSheetRow?.id == row.id) {
                                actionSheetRow = null
                            }
                        },
                        contextMenuContent = {
                            treeItemMenuItems(
                                row = row,
                                eventSink = state.eventSink,
                                isTouchSheet = false,
                                onDismiss = { actionSheetRow = null },
                                onRename = { onRequestRename(row) },
                                onMove = { onRequestMove(row) },
                                onDelete = { onRequestDelete(row) },
                            )
                        },
                        dropTarget = drag?.dropTarget,
                        isDragged = drag?.draggedNodeId == row.id,
                        stageAdapters = state.stageAdapters,
                    )
                }
            }
        }

        // Action Sheet (touch only; desktop uses per-row anchored context menu)
        if (capabilities.isTouchPlatform) {
            val currentActionRow = actionSheetRow
            LavaActionSheet(
                expanded = currentActionRow != null,
                onDismissRequest = { actionSheetRow = null },
                title = currentActionRow?.name,
                modifier = Modifier.testTag("tree_action_sheet"),
            ) {
                if (currentActionRow != null) {
                    treeItemMenuItems(
                        row = currentActionRow,
                        eventSink = state.eventSink,
                        isTouchSheet = true,
                        onDismiss = { actionSheetRow = null },
                        onRename = { onRequestRename(currentActionRow) },
                        onMove = { onRequestMove(currentActionRow) },
                        onDelete = { onRequestDelete(currentActionRow) },
                    )
                }
            }
        }

        // Rename Dialog
        val currentRenameRow = renameDialogRow
        if (currentRenameRow != null) {
            TreeRenameDialog(
                row = currentRenameRow,
                onDismissRequest = { renameDialogRow = null },
                onSubmit = { newName ->
                    state.eventSink(
                        TreeNavigatorScreen.Event.SubmitRenaming(
                            rootId = currentRenameRow.rootId,
                            nodeId = currentRenameRow.id,
                            newName = newName,
                        ),
                    )
                    renameDialogRow = null
                },
            )
        }

        // Delete Confirmation Dialog
        val currentDeleteRow = deleteConfirmRow
        if (currentDeleteRow != null) {
            TreeDeleteConfirmDialog(
                row = currentDeleteRow,
                onDismissRequest = { deleteConfirmRow = null },
                onConfirm = {
                    state.eventSink(
                        TreeNavigatorScreen.Event.DeleteNode(
                            rootId = currentDeleteRow.rootId,
                            nodeId = currentDeleteRow.id,
                        ),
                    )
                    deleteConfirmRow = null
                },
            )
        }

        // Move to Destination Sheet
        val currentMoveRow = moveSheetRow
        LavaActionSheet(
            expanded = currentMoveRow != null,
            onDismissRequest = { moveSheetRow = null },
            title = currentMoveRow?.let { "Move '${it.name}' to..." },
            modifier = Modifier.testTag("tree_move_sheet"),
        ) {
            if (currentMoveRow != null) {
                val destinations =
                    state.linearizedItems.filter { item ->
                        (item is TreeItemRow.RootRow || item is TreeItemRow.FolderRow) &&
                            item.id != currentMoveRow.id &&
                            !isAncestorOfRow(
                                linearizedItems = state.linearizedItems,
                                ancestorId = currentMoveRow.id,
                                candidateDescendantId = item.id,
                            )
                    }
                for (dest in destinations) {
                    item(
                        modifier = Modifier.testTag("tree_move_dest_${dest.id}"),
                        onClick = {
                            val target =
                                TreeDropTarget(
                                    targetRootId = dest.rootId,
                                    targetNodeId = dest.id,
                                    position = TreeDropPosition.Into,
                                )
                            state.eventSink(
                                TreeNavigatorScreen.Event.ExecuteDrop(
                                    draggedNodeId = currentMoveRow.id,
                                    target = target,
                                    isAltPressed = false,
                                ),
                            )
                            moveSheetRow = null
                        },
                    ) {
                        val iconSize =
                            if (capabilities.isTouchPlatform) LavaBottomSheetDefaults.IconSize
                            else 14.dp
                        val itemGap = if (capabilities.isTouchPlatform) spacing.lg else spacing.xs
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(itemGap),
                        ) {
                            if (dest.depth > 0) {
                                Spacer(modifier = Modifier.width((dest.depth * 12).dp))
                            }
                            when (dest) {
                                is TreeItemRow.RootRow -> {
                                    TreeRootIcon(
                                        tint =
                                            if (dest.isShared) colors.accentPrimary
                                            else colors.textSecondary,
                                        size = iconSize,
                                    )
                                }
                                is TreeItemRow.FolderRow -> {
                                    TreeFolderClosedIcon(
                                        tint = colors.textSecondary,
                                        size = iconSize,
                                    )
                                }
                                else -> {}
                            }
                            LavaText(text = dest.name)
                        }
                    }
                }
            }
        }

        // Join Shared Root Dialog
        val joinDialog = state.joinRootDialog
        if (joinDialog != null) {
            JoinSharedRootDialog(
                dialogState = joinDialog,
                eventSink = state.eventSink,
            )
        }
    }
}

@Composable
private fun JoinSharedRootDialog(
    dialogState: TreeNavigatorScreen.JoinRootDialogState,
    eventSink: (TreeNavigatorScreen.Event) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val uriTextState =
        rememberSyncedTextFieldState(
            value = dialogState.uriInput,
            onValueChange = { eventSink(TreeNavigatorScreen.Event.UpdateJoinRootUriInput(it)) },
        )

    LavaDialog(
        onDismissRequest = { eventSink(TreeNavigatorScreen.Event.DismissJoinRootDialog) },
        title = "Join Shared Root",
        subtitle =
            "Paste a lava:root?... invite link to mount the shared workspace and connect live sync.",
        modifier = modifier.testTag("join_shared_root_dialog"),
    ) {
        LavaTextField(
            state = uriTextState,
            placeholder = {
                LavaText(
                    "lava:root?id=...&name=...&addr=...&key=...",
                    style = typography.bodySmall,
                )
            },
            outline =
                if (dialogState.errorMessage != null) LavaInputOutline.Error
                else LavaInputOutline.Normal,
            onKeyboardAction = {
                eventSink(TreeNavigatorScreen.Event.SubmitJoinRoot(dialogState.uriInput))
            },
            modifier = Modifier.fillMaxWidth().testTag("join_root_input_field"),
        )

        dialogState.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(
                text = err,
                style = typography.bodySmall.copy(color = colors.error, fontSize = 12.sp),
                modifier = Modifier.testTag("join_root_error_message"),
            )
        }

        Spacer(modifier = Modifier.height(spacing.lg))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaOutlinedButton(
                onClick = { eventSink(TreeNavigatorScreen.Event.DismissJoinRootDialog) },
                modifier = Modifier.padding(end = spacing.sm),
            ) {
                LavaText(
                    text = "Cancel",
                    style = typography.bodyMedium.copy(color = colors.textPrimary),
                )
            }

            LavaButton(
                onClick = {
                    eventSink(TreeNavigatorScreen.Event.SubmitJoinRoot(dialogState.uriInput))
                },
                modifier = Modifier.testTag("btn_submit_join_root"),
            ) {
                LavaText(
                    text = "Join Root",
                    style = typography.bodyMedium.copy(color = colors.textOnAccent),
                )
            }
        }
    }
}

@Composable
private fun TreeNavigatorHeaderActions(
    state: TreeNavigatorScreen.State,
    activeRootId: String,
    activeFolderId: String?,
    onMenuOpenChange: (Boolean) -> Unit = {},
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val capabilities = LocalLavaUiCapabilities.current
    val isTouch = capabilities.isTouchPlatform
    val iconSize = LocalToolWindowActionIconSize.current ?: 16.dp
    val menuIconSize = if (isTouch) LavaBottomSheetDefaults.IconSize else 14.dp
    val menuRowSpacing = if (isTouch) spacing.lg else spacing.xs
    val menuTextStyle = if (isTouch) typography.bodyMedium else typography.bodySmall

    // New Menu (All "new" items in a dropdown on desktop, bottom sheet on touch)
    var isNewMenuOpen by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(isNewMenuOpen) {
        onMenuOpenChange(isNewMenuOpen)
    }

    Box(
        modifier = Modifier.wrapContentSize(Alignment.TopStart),
    ) {
        ToolWindowActionButton(
            onClick = { isNewMenuOpen = true },
            modifier = Modifier.testTag("btn_new_menu"),
            tooltip = "New...",
        ) { tint ->
            ToolWindowAddIcon(tint = tint, size = iconSize)
        }

        LavaActionSheet(
            expanded = isNewMenuOpen,
            onDismissRequest = { isNewMenuOpen = false },
            title = if (isTouch) "New" else null,
            modifier = Modifier.testTag("menu_new_items"),
        ) {
            item(
                modifier = Modifier.testTag("menu_item_new_personal_root"),
                onClick = {
                    isNewMenuOpen = false
                    state.eventSink(
                        TreeNavigatorScreen.Event.CreateRoot(
                            name = "New Root",
                            isShared = false,
                        ),
                    )
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(menuRowSpacing),
                ) {
                    TreePersonalRootIcon(
                        tint = colors.accentPrimary,
                        size = menuIconSize,
                    )
                    LavaText(
                        "New personal root",
                        style = menuTextStyle,
                        color = colors.textPrimary,
                    )
                }
            }
            item(
                modifier = Modifier.testTag("menu_item_new_shared_root"),
                onClick = {
                    isNewMenuOpen = false
                    state.eventSink(
                        TreeNavigatorScreen.Event.CreateRoot(
                            name = "Shared Root",
                            isShared = true,
                        ),
                    )
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(menuRowSpacing),
                ) {
                    TreeSharedRootIcon(
                        tint = colors.accentPrimary,
                        size = menuIconSize,
                    )
                    LavaText(
                        "New shared root",
                        style = menuTextStyle,
                        color = colors.textPrimary,
                    )
                }
            }
            separator()
            item(
                modifier = Modifier.testTag("menu_item_new_folder"),
                enabled = activeRootId.isNotBlank(),
                onClick = {
                    isNewMenuOpen = false
                    state.eventSink(
                        TreeNavigatorScreen.Event.CreateFolder(
                            rootId = activeRootId,
                            parentFolderId = activeFolderId,
                        ),
                    )
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(menuRowSpacing),
                ) {
                    TreeFolderIcon(
                        tint =
                            if (activeRootId.isNotBlank()) colors.accentPrimary
                            else colors.textMuted,
                        size = menuIconSize,
                    )
                    LavaText(
                        "New folder",
                        style = menuTextStyle,
                        color =
                            if (activeRootId.isNotBlank()) colors.textPrimary else colors.textMuted,
                    )
                }
            }
            for (adapter in state.stageAdapters) {
                item(
                    modifier = Modifier.testTag(adapter.menuItemTestTag),
                    enabled = activeRootId.isNotBlank(),
                    onClick = {
                        isNewMenuOpen = false
                        state.eventSink(
                            TreeNavigatorScreen.Event.CreateDocument(
                                rootId = activeRootId,
                                title = adapter.defaultUntitledName,
                                docTypeId = adapter.docTypeId,
                                parentFolderId = activeFolderId,
                            ),
                        )
                    },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(menuRowSpacing),
                    ) {
                        adapter.RenderIcon(
                            tint =
                                if (activeRootId.isNotBlank()) colors.accentPrimary
                                else colors.textMuted,
                            modifier = Modifier.size(menuIconSize),
                        )
                        LavaText(
                            adapter.displayName,
                            style = menuTextStyle,
                            color =
                                if (activeRootId.isNotBlank()) colors.textPrimary
                                else colors.textMuted,
                        )
                    }
                }
            }
        }
    }

    // Join Shared Root
    ToolWindowActionButton(
        onClick = { state.eventSink(TreeNavigatorScreen.Event.OpenJoinRootDialog) },
        modifier = Modifier.testTag("btn_join_shared_root"),
        tooltip = "Join Shared Root",
    ) { tint ->
        ToolWindowJoinRootIcon(tint = tint, size = iconSize)
    }

    if (!isTouch) {
        Box(
            modifier = Modifier.width(1.dp).height(16.dp).background(colors.borderSubtle),
        )

        // Reveal Opened File
        ToolWindowActionButton(
            onClick = { state.eventSink(TreeNavigatorScreen.Event.RevealActiveDocument) },
            modifier = Modifier.testTag("btn_reveal_active_document"),
            tooltip = "Select Opened File",
        ) { tint ->
            ToolWindowRevealIcon(tint = tint, size = iconSize)
        }
    }

    // Expand All
    ToolWindowActionButton(
        onClick = { state.eventSink(TreeNavigatorScreen.Event.ExpandAll) },
        modifier = Modifier.testTag("btn_expand_all"),
        tooltip = "Expand All",
    ) { tint ->
        ToolWindowExpandAllIcon(tint = tint, size = iconSize)
    }

    // Collapse All
    ToolWindowActionButton(
        onClick = { state.eventSink(TreeNavigatorScreen.Event.CollapseAll) },
        modifier = Modifier.testTag("btn_collapse_all"),
        tooltip = "Collapse All",
    ) { tint ->
        ToolWindowCollapseAllIcon(tint = tint, size = iconSize)
    }
}

private sealed interface PendingTouchAction {
    data class Rename(val row: TreeItemRow) : PendingTouchAction

    data class Delete(val row: TreeItemRow) : PendingTouchAction

    data class Move(val row: TreeItemRow) : PendingTouchAction
}

@Composable
private fun TreeMenuItemRow(
    label: String,
    icon: ImageVector,
    isTouchSheet: Boolean,
    destructive: Boolean = false,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val contentColor = if (destructive) colors.error else lavaContentColor()
    val iconTint =
        when {
            destructive -> colors.error
            isTouchSheet -> colors.textSecondary
            else -> contentColor
        }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (isTouchSheet) spacing.lg else spacing.md),
    ) {
        LavaIcon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(if (isTouchSheet) LavaBottomSheetDefaults.IconSize else 16.dp),
        )
        LavaText(text = label, color = contentColor)
    }
}

private fun LavaMenuScope.treeItemMenuItems(
    row: TreeItemRow,
    eventSink: (TreeNavigatorScreen.Event) -> Unit,
    isTouchSheet: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    when (row) {
        is TreeItemRow.RootRow -> {
            if (!row.rootId.toRootId().isDefaultPersonal()) {
                item(
                    modifier = Modifier.testTag("action_share"),
                    onClick = {
                        onDismiss()
                        eventSink(TreeNavigatorScreen.Event.OpenShareRoot(row.rootId))
                    },
                ) {
                    TreeMenuItemRow("Share", TreeIcons.share, isTouchSheet)
                }
            }
            item(
                modifier = Modifier.testTag("action_new_document"),
                onClick = {
                    onDismiss()
                    eventSink(TreeNavigatorScreen.Event.CreateDocument(rootId = row.rootId))
                },
            ) {
                TreeMenuItemRow("New Document here", TreeIcons.newDocument, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_new_folder"),
                onClick = {
                    onDismiss()
                    eventSink(TreeNavigatorScreen.Event.CreateFolder(rootId = row.rootId))
                },
            ) {
                TreeMenuItemRow("New Folder here", TreeIcons.newFolder, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_rename"),
                onClick = onRename,
            ) {
                TreeMenuItemRow("Rename", EditorIcons.edit, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_pin"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.TogglePin(
                            rootId = row.rootId,
                            docId = row.rootId,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow(if (row.isPinned) "Unpin" else "Pin", LavaIcons.pin, isTouchSheet)
            }
            separator()
            item(
                modifier = Modifier.testTag("action_delete"),
                destructive = true,
                onClick = onDelete,
            ) {
                TreeMenuItemRow("Delete", LavaIcons.trash, isTouchSheet, destructive = true)
            }
        }
        is TreeItemRow.FolderRow -> {
            item(
                modifier = Modifier.testTag("action_new_document"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.CreateDocument(
                            rootId = row.rootId,
                            parentFolderId = row.id,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow("New Document here", TreeIcons.newDocument, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_new_folder"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.CreateFolder(
                            rootId = row.rootId,
                            parentFolderId = row.id,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow("New Folder here", TreeIcons.newFolder, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_rename"),
                onClick = onRename,
            ) {
                TreeMenuItemRow("Rename", EditorIcons.edit, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_move"),
                onClick = onMove,
            ) {
                TreeMenuItemRow("Move to...", LavaIcons.explorer, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_pin"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.TogglePin(
                            rootId = row.rootId,
                            docId = row.id,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow(if (row.isPinned) "Unpin" else "Pin", LavaIcons.pin, isTouchSheet)
            }
            separator()
            item(
                modifier = Modifier.testTag("action_delete"),
                destructive = true,
                onClick = onDelete,
            ) {
                TreeMenuItemRow("Delete", LavaIcons.trash, isTouchSheet, destructive = true)
            }
        }
        is TreeItemRow.DocRefRow -> {
            item(
                modifier = Modifier.testTag("action_rename"),
                onClick = onRename,
            ) {
                TreeMenuItemRow("Rename", EditorIcons.edit, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_move"),
                onClick = onMove,
            ) {
                TreeMenuItemRow("Move to...", LavaIcons.explorer, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_pin"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.TogglePin(
                            rootId = row.rootId,
                            docId = row.docId,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow(if (row.isPinned) "Unpin" else "Pin", LavaIcons.pin, isTouchSheet)
            }
            separator()
            item(
                modifier = Modifier.testTag("action_delete"),
                destructive = true,
                onClick = onDelete,
            ) {
                TreeMenuItemRow("Delete", LavaIcons.trash, isTouchSheet, destructive = true)
            }
        }
        is TreeItemRow.DocAliasRow -> {
            if (row.isBroken) {
                item(
                    modifier = Modifier.testTag("action_relink"),
                    onClick = {
                        onDismiss()
                        eventSink(
                            TreeNavigatorScreen.Event.RelinkAlias(
                                rootId = row.rootId,
                                aliasId = row.id,
                                newTargetDocId = "",
                            ),
                        )
                    },
                ) {
                    TreeMenuItemRow("Relink", EditorIcons.link, isTouchSheet)
                }
                item(
                    modifier = Modifier.testTag("action_remove_alias"),
                    destructive = true,
                    onClick = {
                        onDismiss()
                        eventSink(
                            TreeNavigatorScreen.Event.RemoveBrokenAlias(
                                rootId = row.rootId,
                                aliasId = row.id,
                            ),
                        )
                    },
                ) {
                    TreeMenuItemRow("Remove", LavaIcons.trash, isTouchSheet, destructive = true)
                }
                separator()
            }
            item(
                modifier = Modifier.testTag("action_rename"),
                onClick = onRename,
            ) {
                TreeMenuItemRow("Rename", EditorIcons.edit, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_move"),
                onClick = onMove,
            ) {
                TreeMenuItemRow("Move to...", LavaIcons.explorer, isTouchSheet)
            }
            item(
                modifier = Modifier.testTag("action_pin"),
                onClick = {
                    onDismiss()
                    eventSink(
                        TreeNavigatorScreen.Event.TogglePin(
                            rootId = row.rootId,
                            docId = row.docId,
                        ),
                    )
                },
            ) {
                TreeMenuItemRow(if (row.isPinned) "Unpin" else "Pin", LavaIcons.pin, isTouchSheet)
            }
            separator()
            item(
                modifier = Modifier.testTag("action_delete"),
                destructive = true,
                onClick = onDelete,
            ) {
                TreeMenuItemRow("Delete", LavaIcons.trash, isTouchSheet, destructive = true)
            }
        }
    }
}
