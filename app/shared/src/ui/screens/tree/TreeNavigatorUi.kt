package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(TreeNavigatorScreen::class, AppScope::class)
@Composable
public fun TreeNavigatorUi(
    state: TreeNavigatorScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val focusRequester = remember { FocusRequester() }
    val lazyListState = rememberLazyListState()

    // Scroll selected item into view
    LaunchedEffect(state.selectedNodeId) {
        val selectedId = state.selectedNodeId ?: return@LaunchedEffect
        val idx = state.linearizedItems.indexOfFirst { it.id == selectedId }
        if (idx != -1) {
            lazyListState.animateScrollToItem(idx)
        }
    }

    val selectedRow =
        remember(state.linearizedItems, state.selectedNodeId) {
            state.linearizedItems.firstOrNull { it.id == state.selectedNodeId }
        }
    val activeRootId = selectedRow?.rootId ?: state.roots.firstOrNull()?.rootId ?: ""
    val activeFolderId =
        when (selectedRow) {
            is TreeItemRow.FolderRow -> selectedRow.id
            is TreeItemRow.DocRefRow -> selectedRow.parentId
            is TreeItemRow.DocAliasRow -> selectedRow.parentId
            else -> null
        }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().background(colors.surfaceSidebar),
        ) {
            // Toolbar header with quick tree controls
            Row(
                modifier = Modifier.fillMaxWidth().height(30.dp).padding(horizontal = spacing.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "WORKSPACE ROOTS",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    // Join Shared Root
                    Box(
                        modifier =
                            Modifier.size(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .clickable {
                                    state.eventSink(TreeNavigatorScreen.Event.OpenJoinRootDialog)
                                }
                                .padding(2.dp)
                                .testTag("btn_join_shared_root"),
                        contentAlignment = Alignment.Center,
                    ) {
                        TreeShareIcon(tint = colors.textMuted, size = 14.dp)
                    }

                    // New Menu (All "new" items in a dropdown)
                    var isNewMenuOpen by remember { mutableStateOf(false) }

                    Box(
                        modifier = Modifier.wrapContentSize(Alignment.TopStart),
                    ) {
                        Box(
                            modifier =
                                Modifier.size(20.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .clickable { isNewMenuOpen = true }
                                    .padding(2.dp)
                                    .testTag("btn_new_menu"),
                            contentAlignment = Alignment.Center,
                        ) {
                            TreeAddIcon(tint = colors.textMuted, size = 14.dp)
                        }

                        DropdownMenu(
                            expanded = isNewMenuOpen,
                            onDismissRequest = { isNewMenuOpen = false },
                            modifier =
                                Modifier.background(colors.surfaceElevated)
                                    .testTag("menu_new_items"),
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New personal root",
                                        style = typography.bodySmall,
                                        color = colors.textPrimary,
                                    )
                                },
                                leadingIcon = {
                                    TreePersonalRootIcon(tint = colors.accentPrimary, size = 14.dp)
                                },
                                onClick = {
                                    isNewMenuOpen = false
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.CreateRoot(
                                            name = "New Root",
                                            isShared = false,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("menu_item_new_personal_root"),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New shared root",
                                        style = typography.bodySmall,
                                        color = colors.textPrimary,
                                    )
                                },
                                leadingIcon = {
                                    TreeSharedRootIcon(tint = colors.accentPrimary, size = 14.dp)
                                },
                                onClick = {
                                    isNewMenuOpen = false
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.CreateRoot(
                                            name = "Shared Root",
                                            isShared = true,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("menu_item_new_shared_root"),
                            )
                            HorizontalDivider(
                                color = colors.borderSubtle,
                                modifier = Modifier.padding(vertical = spacing.xxs),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New folder",
                                        style = typography.bodySmall,
                                        color =
                                            if (activeRootId.isNotBlank()) colors.textPrimary
                                            else colors.textMuted,
                                    )
                                },
                                leadingIcon = {
                                    TreeFolderIcon(
                                        tint =
                                            if (activeRootId.isNotBlank()) colors.accentPrimary
                                            else colors.textMuted,
                                        size = 14.dp,
                                    )
                                },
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
                                modifier = Modifier.testTag("menu_item_new_folder"),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New Plain Text document",
                                        style = typography.bodySmall,
                                        color =
                                            if (activeRootId.isNotBlank()) colors.textPrimary
                                            else colors.textMuted,
                                    )
                                },
                                leadingIcon = {
                                    TreeTextDocumentIcon(
                                        tint =
                                            if (activeRootId.isNotBlank()) colors.accentPrimary
                                            else colors.textMuted,
                                        size = 14.dp,
                                    )
                                },
                                enabled = activeRootId.isNotBlank(),
                                onClick = {
                                    isNewMenuOpen = false
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.CreateDocument(
                                            rootId = activeRootId,
                                            title = "Untitled.txt",
                                            docTypeId = DocTypeIds.TEXT,
                                            parentFolderId = activeFolderId,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("menu_item_new_txt"),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New Markdown document",
                                        style = typography.bodySmall,
                                        color =
                                            if (activeRootId.isNotBlank()) colors.textPrimary
                                            else colors.textMuted,
                                    )
                                },
                                leadingIcon = {
                                    TreeMarkdownDocumentIcon(
                                        tint =
                                            if (activeRootId.isNotBlank()) colors.accentPrimary
                                            else colors.textMuted,
                                        size = 14.dp,
                                    )
                                },
                                enabled = activeRootId.isNotBlank(),
                                onClick = {
                                    isNewMenuOpen = false
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.CreateDocument(
                                            rootId = activeRootId,
                                            title = "Untitled.md",
                                            docTypeId = DocTypeIds.MARKDOWN,
                                            parentFolderId = activeFolderId,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("menu_item_new_md"),
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "New Markdown-LD document",
                                        style = typography.bodySmall,
                                        color =
                                            if (activeRootId.isNotBlank()) colors.textPrimary
                                            else colors.textMuted,
                                    )
                                },
                                leadingIcon = {
                                    TreeMarkdownLdDocumentIcon(
                                        tint =
                                            if (activeRootId.isNotBlank()) colors.accentPrimary
                                            else colors.textMuted,
                                        size = 14.dp,
                                    )
                                },
                                enabled = activeRootId.isNotBlank(),
                                onClick = {
                                    isNewMenuOpen = false
                                    state.eventSink(
                                        TreeNavigatorScreen.Event.CreateDocument(
                                            rootId = activeRootId,
                                            title = "Untitled.mdld",
                                            docTypeId = DocTypeIds.MARKDOWN_LD,
                                            parentFolderId = activeFolderId,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("menu_item_new_mdld"),
                            )
                        }
                    }

                    // Expand All
                    Box(
                        modifier =
                            Modifier.size(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .clickable { state.eventSink(TreeNavigatorScreen.Event.ExpandAll) }
                                .padding(2.dp)
                                .testTag("btn_expand_all"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChevronDownIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    // Collapse All
                    Box(
                        modifier =
                            Modifier.size(20.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .clickable {
                                    state.eventSink(TreeNavigatorScreen.Event.CollapseAll)
                                }
                                .padding(2.dp)
                                .testTag("btn_collapse_all"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                    }
                }
            }

            // Search / Filter Input Field
            if (state.searchQuery.isNotEmpty() || state.linearizedItems.size > 15) {
                Box(modifier = Modifier.padding(horizontal = spacing.sm, vertical = spacing.xxs)) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = {
                            state.eventSink(TreeNavigatorScreen.Event.UpdateSearchFilter(it))
                        },
                        placeholder = {
                            Text(
                                "Filter files...",
                                style = typography.bodySmall,
                                color = colors.textMuted,
                            )
                        },
                        modifier =
                            Modifier.fillMaxWidth().height(28.dp).testTag("tree_filter_input"),
                        textStyle = typography.bodySmall.copy(fontSize = 11.sp),
                        colors =
                            OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = colors.surfaceContainer,
                                unfocusedContainerColor = colors.surfaceContainer,
                                focusedBorderColor = colors.accentPrimary,
                                unfocusedBorderColor = colors.borderSubtle,
                            ),
                        singleLine = true,
                        shape = RoundedCornerShape(4.dp),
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
                        dropTarget = drag?.dropTarget,
                        isDragged = drag?.draggedNodeId == row.id,
                    )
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

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable { eventSink(TreeNavigatorScreen.Event.DismissJoinRootDialog) }
                .testTag("join_shared_root_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier =
                Modifier.width(440.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                    .clickable(enabled = false) {}
                    .padding(spacing.xl),
        ) {
            Text(
                text = "Join Shared Root",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    ),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text =
                    "Paste a lava:root?... invite link to mount the shared workspace and connect live sync.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = dialogState.uriInput,
                onValueChange = { eventSink(TreeNavigatorScreen.Event.UpdateJoinRootUriInput(it)) },
                placeholder = {
                    Text("lava:root?id=...&name=...&addr=...&key=...", style = typography.bodySmall)
                },
                modifier = Modifier.fillMaxWidth().testTag("join_root_input_field"),
                textStyle =
                    typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainer,
                        unfocusedContainerColor = colors.surfaceContainer,
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderDefault,
                    ),
                shape = RoundedCornerShape(6.dp),
            )

            dialogState.errorMessage?.let { err ->
                Spacer(modifier = Modifier.height(spacing.xs))
                Text(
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
                Button(
                    onClick = { eventSink(TreeNavigatorScreen.Event.DismissJoinRootDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = spacing.sm),
                ) {
                    Text(
                        text = "Cancel",
                        style = typography.bodyMedium.copy(color = colors.textPrimary),
                    )
                }

                Button(
                    onClick = {
                        eventSink(TreeNavigatorScreen.Event.SubmitJoinRoot(dialogState.uriInput))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_submit_join_root"),
                ) {
                    Text(
                        text = "Join Root",
                        style = typography.bodyMedium.copy(color = colors.textOnAccent),
                    )
                }
            }
        }
    }
}
