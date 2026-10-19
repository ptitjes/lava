package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiState
import io.github.ptitjes.lava.theme.LavaTheme
import io.github.ptitjes.lava.ui.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.workbench.ChevronRightIcon

@Composable
public fun TreeNavigatorView(
    state: TreeNavigatorUiState,
    modifier: Modifier = Modifier,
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

    Column(
        modifier = modifier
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
                    dropTarget = state.dropTarget,
                    isDragged = state.draggedNodeId == row.id,
                )
            }
        }
    }
}
