package io.github.ptitjes.lava.oldui.tree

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyPresenter
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.oldui.access.RootAccessPolicyView
import io.github.ptitjes.lava.oldui.workbench.ChevronDownIcon
import io.github.ptitjes.lava.oldui.workbench.ChevronRightIcon

@Composable
public fun TreeNavigatorView(
    state: TreeNavigatorUiState,
    modifier: Modifier = Modifier,
    accessPolicyPresenterFactory: RootAccessPolicyPresenter.Factory? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val focusRequester = remember { FocusRequester() }
    val lazyListState = rememberLazyListState()

    // Scroll selected item into view if selected
    LaunchedEffect(state.selectedNodeId) {
        val selectedId = state.selectedNodeId ?: return@LaunchedEffect
        val idx = state.linearizedItems.indexOfFirst { it.id == selectedId }
        if (idx != -1) {
            lazyListState.animateScrollToItem(idx)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.surfaceSidebar)
        ) {
            // Toolbar header with quick tree controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .padding(horizontal = spacing.md),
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
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable { state.eventSink(TreeNavigatorUiEvent.OpenJoinRootDialog) }
                            .padding(2.dp)
                            .testTag("btn_join_shared_root"),
                        contentAlignment = Alignment.Center,
                    ) {
                        TreeDocumentAliasIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    // New Document
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable {
                                val activeRoot = state.activeRootId ?: state.roots.firstOrNull()?.rootId
                                if (activeRoot != null) {
                                    state.eventSink(
                                        TreeNavigatorUiEvent.CreateDoc(
                                            rootId = activeRoot,
                                            name = "Untitled.md",
                                        )
                                    )
                                }
                            }
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        TreeNewDocumentIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    // New Folder
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable {
                                val activeRoot = state.activeRootId ?: state.roots.firstOrNull()?.rootId
                                if (activeRoot != null) {
                                    state.eventSink(
                                        TreeNavigatorUiEvent.CreateFolder(
                                            rootId = activeRoot,
                                            name = "New Folder",
                                        )
                                    )
                                }
                            }
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        TreeNewFolderIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    // Expand All
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable { state.eventSink(TreeNavigatorUiEvent.ExpandAll()) }
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChevronDownIcon(tint = colors.textMuted, size = 12.dp)
                    }

                    // Collapse All
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .clickable { state.eventSink(TreeNavigatorUiEvent.CollapseAll()) }
                            .padding(2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ChevronRightIcon(tint = colors.textMuted, size = 12.dp)
                    }
                }
            }

            // Virtualized Linearized Tree Item List with full Keyboard Navigation
            LazyColumn(
                state = lazyListState,
                contentPadding = PaddingValues(horizontal = spacing.xs, vertical = spacing.xxs),
                verticalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(focusRequester)
                    .focusable()
                    .onKeyEvent { keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (keyEvent.key) {
                            Key.DirectionDown -> {
                                state.eventSink(TreeNavigatorUiEvent.NavigateDown(extendSelection = keyEvent.isShiftPressed))
                                true
                            }
                            Key.DirectionUp -> {
                                state.eventSink(TreeNavigatorUiEvent.NavigateUp(extendSelection = keyEvent.isShiftPressed))
                                true
                            }
                            Key.DirectionRight -> {
                                state.eventSink(TreeNavigatorUiEvent.NavigateRight)
                                true
                            }
                            Key.DirectionLeft -> {
                                state.eventSink(TreeNavigatorUiEvent.NavigateLeft)
                                true
                            }
                            Key.Spacebar -> {
                                state.eventSink(TreeNavigatorUiEvent.QuickPreview())
                                true
                            }
                            Key.Enter -> {
                                state.eventSink(TreeNavigatorUiEvent.ActivateSelected)
                                true
                            }
                            Key.F2 -> {
                                val selectedId = state.selectedNodeId
                                if (selectedId != null && state.renamingNodeId == null) {
                                    state.eventSink(TreeNavigatorUiEvent.StartRenaming(selectedId))
                                    true
                                } else false
                            }
                            else -> false
                        }
                    }
            ) {
                items(
                    items = state.linearizedItems,
                    key = { it.id },
                ) { row ->
                    val isSelected = state.selectedNodeId == row.id || state.selectedNodeIds.contains(row.id)
                    val isPreview = state.previewDocId != null && (
                        (row is io.github.ptitjes.lava.core.circuit.TreeItemRow.DocRefRow && row.docId == state.previewDocId) ||
                        (row is io.github.ptitjes.lava.core.circuit.TreeItemRow.DocAliasRow && row.docId == state.previewDocId)
                    )
                    val isRenaming = state.renamingNodeId == row.id

                    TreeItemRowView(
                        row = row,
                        isSelected = isSelected,
                        isPreview = isPreview,
                        onSelect = {
                            state.eventSink(TreeNavigatorUiEvent.SelectNode(row.id))
                        },
                        onToggleExpand = {
                            state.eventSink(TreeNavigatorUiEvent.ToggleExpand(row.id))
                        },
                        isRenaming = isRenaming,
                        renamingInitialText = if (isRenaming) state.renamingInitialText else null,
                        renamingSelectionStart = if (isRenaming) state.renamingSelectionStart else 0,
                        renamingSelectionEnd = if (isRenaming) state.renamingSelectionEnd else 0,
                        onRenameSubmit = { newName ->
                            state.eventSink(TreeNavigatorUiEvent.SubmitRenaming(row.rootId, row.id, newName))
                        },
                        onRenameCancel = {
                            state.eventSink(TreeNavigatorUiEvent.CancelRenaming)
                        },
                        onRelinkAlias = { newTargetDocId ->
                            state.eventSink(TreeNavigatorUiEvent.RelinkAlias(row.rootId, row.id, newTargetDocId))
                        },
                        onRemoveAlias = {
                            state.eventSink(TreeNavigatorUiEvent.RemoveBrokenAlias(row.rootId, row.id))
                        },
                        onShareRoot = {
                            state.eventSink(TreeNavigatorUiEvent.OpenShareRoot(row.rootId))
                        },
                        dropTarget = state.dropTarget,
                        isDragged = state.draggedNodeId == row.id,
                    )
                }
            }
        }

        // Join Shared Root Dialog
        if (state.isJoinRootDialogOpen) {
            JoinSharedRootDialog(state = state)
        }

        // Sharing Dialog (Root Access Policy)
        state.sharingRootId?.let { rootId ->
            if (accessPolicyPresenterFactory != null) {
                RootAccessPolicyHost(
                    rootId = rootId,
                    factory = accessPolicyPresenterFactory,
                    onDismiss = { state.eventSink(TreeNavigatorUiEvent.DismissShareRoot) },
                )
            }
        }
    }
}

@Composable
private fun RootAccessPolicyHost(
    rootId: String,
    factory: RootAccessPolicyPresenter.Factory,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val presenter = remember(rootId, factory) {
        factory.create(RootAccessPolicyScreen(rootId), "self")
    }
    val stateFlow = remember(presenter, scope) { presenter.present(scope) }
    val accessState by stateFlow.collectAsState()

    RootAccessPolicyView(
        state = accessState,
        onDismiss = onDismiss,
    )
}

@Composable
private fun JoinSharedRootDialog(
    state: TreeNavigatorUiState,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable { state.eventSink(TreeNavigatorUiEvent.DismissJoinRootDialog) }
            .testTag("join_shared_root_dialog"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(12.dp))
                .clickable(enabled = false) {}
                .padding(spacing.xl),
        ) {
            Text(
                text = "Join Shared Root",
                style = typography.titleMedium.copy(fontWeight = FontWeight.Bold, color = colors.textPrimary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = "Paste a lava:root?... invite link to mount the shared workspace and connect live sync.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )

            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = state.joinRootUriInput,
                onValueChange = { state.eventSink(TreeNavigatorUiEvent.UpdateJoinRootUriInput(it)) },
                placeholder = { Text("lava:root?id=...&name=...&addr=...&key=...", style = typography.bodySmall) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("join_root_input_field"),
                textStyle = typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainer,
                    unfocusedContainerColor = colors.surfaceContainer,
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderDefault,
                ),
                shape = RoundedCornerShape(6.dp),
            )

            state.joinRootErrorMessage?.let { err ->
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
                    onClick = { state.eventSink(TreeNavigatorUiEvent.DismissJoinRootDialog) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceElevated),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = spacing.sm),
                ) {
                    Text(text = "Cancel", style = typography.bodyMedium.copy(color = colors.textPrimary))
                }

                Button(
                    onClick = { state.eventSink(TreeNavigatorUiEvent.SubmitJoinRoot(state.joinRootUriInput)) },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.testTag("btn_submit_join_root"),
                ) {
                    Text(text = "Join Root", style = typography.bodyMedium.copy(color = colors.textOnAccent))
                }
            }
        }
    }
}
