package io.github.ptitjes.lava.ui.screens.tree

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.circuit.TreeDropPosition
import io.github.ptitjes.lava.core.circuit.TreeDropTarget
import io.github.ptitjes.lava.core.circuit.TreeItemRow
import io.github.ptitjes.lava.core.circuit.calculateBaseNameSelection
import io.github.ptitjes.lava.core.circuit.calculateDropPosition
import io.github.ptitjes.lava.core.circuit.isAncestorOf
import io.github.ptitjes.lava.core.circuit.projectLinearizedTree
import io.github.ptitjes.lava.core.circuit.validateTreeDrop
import io.github.ptitjes.lava.core.repository.RootItemState
import kotlinx.serialization.Serializable

@Serializable
public data class TreeNavigatorScreen(
    val initialRootId: String? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class SelectNode(val nodeId: String) : Event
        public data class ToggleSelectNode(val nodeId: String) : Event
        public data class ToggleExpand(val nodeId: String) : Event
        public data object ExpandAll : Event
        public data object CollapseAll : Event

        public data class NavigateDown(val extendSelection: Boolean = false) : Event
        public data class NavigateUp(val extendSelection: Boolean = false) : Event
        public data object NavigateRight : Event
        public data object NavigateLeft : Event

        public data class QuickPreview(val docId: String? = null) : Event
        public data object ActivateSelected : Event

        public data class StartRenaming(val nodeId: String) : Event
        public data class SubmitRenaming(val rootId: String, val nodeId: String, val newName: String) : Event
        public data object CancelRenaming : Event

        public data class TogglePin(val rootId: String, val docId: String) : Event
        public data class CreateDocument(val rootId: String, val parentFolderId: String? = null, val title: String = "Untitled.md") : Event
        public data class CreateFolder(val rootId: String, val parentFolderId: String? = null, val name: String = "New Folder") : Event
        public data class DeleteNode(val rootId: String, val nodeId: String) : Event

        public data class StartDragging(val nodeId: String) : Event
        public data class UpdateDragTarget(val target: TreeDropTarget?) : Event
        public data object CancelDragging : Event
        public data class ExecuteDrop(
            val draggedNodeId: String,
            val target: TreeDropTarget,
            val isAltPressed: Boolean = false,
        ) : Event

        public data class RelinkAlias(val rootId: String, val aliasId: String, val newTargetDocId: String) : Event
        public data class RemoveBrokenAlias(val rootId: String, val aliasId: String) : Event

        public data object OpenJoinRootDialog : Event
        public data object DismissJoinRootDialog : Event
        public data class UpdateJoinRootUriInput(val uri: String) : Event
        public data class SubmitJoinRoot(val uri: String) : Event

        public data class OpenShareRoot(val rootId: String) : Event
        public data object DismissShareRoot : Event

        public data class UpdateSearchFilter(val query: String) : Event
    }

    public data class State(
        val roots: List<RootItemState> = emptyList(),
        val linearizedItems: List<TreeItemRow> = emptyList(),
        val expandedNodeIds: Set<String> = emptySet(),
        val selectedNodeId: String? = null,
        val selectedNodeIds: Set<String> = emptySet(),
        val previewDocId: String? = null,
        val pinnedDocIds: Set<String> = emptySet(),
        val renamingNodeId: String? = null,
        val renamingInitialText: String = "",
        val renamingSelectionStart: Int = 0,
        val renamingSelectionEnd: Int = 0,
        val draggedNodeId: String? = null,
        val dropTarget: TreeDropTarget? = null,
        val searchQuery: String = "",
        val isJoinRootDialogOpen: Boolean = false,
        val joinRootUriInput: String = "",
        val joinRootErrorMessage: String? = null,
        val isJoiningRoot: Boolean = false,
        val sharingRootId: String? = null,
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState
}

public typealias TreeNavigatorUiEvent = TreeNavigatorScreen.Event
public typealias TreeNavigatorUiState = TreeNavigatorScreen.State

// Re-export core circuit definitions for tree navigation
public typealias TreeItemRow = io.github.ptitjes.lava.core.circuit.TreeItemRow
public typealias TreeDropPosition = io.github.ptitjes.lava.core.circuit.TreeDropPosition
public typealias TreeDropTarget = io.github.ptitjes.lava.core.circuit.TreeDropTarget
