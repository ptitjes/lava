package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.tree.RootItemState
import kotlinx.serialization.Serializable

@Serializable
public sealed class TreeItemRow {
    public abstract val id: String
    public abstract val rootId: String
    public abstract val depth: Int
    public abstract val isPinned: Boolean
    public abstract val isInheritedPin: Boolean
    public abstract val activeGuidelineDepths: Set<Int>
    public abstract val isLastSibling: Boolean

    @Serializable
    public data class RootRow(
        override val id: String,
        override val rootId: String,
        val name: String,
        val isExpanded: Boolean,
        val isShared: Boolean = false,
        val role: AccessRole = AccessRole.Owner,
        override val depth: Int = 0,
        override val isPinned: Boolean = false,
        override val isInheritedPin: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class FolderRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val isExpanded: Boolean,
        val childCount: Int,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val isInheritedPin: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class DocRefRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val docId: String,
        val docTypeId: String,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val isInheritedPin: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()

    @Serializable
    public data class DocAliasRow(
        override val id: String,
        override val rootId: String,
        val parentId: String?,
        val name: String,
        val docId: String,
        val docTypeId: String,
        val isBroken: Boolean = false,
        val targetPath: String? = null,
        override val depth: Int,
        override val isPinned: Boolean = false,
        override val isInheritedPin: Boolean = false,
        override val activeGuidelineDepths: Set<Int> = emptySet(),
        override val isLastSibling: Boolean = false,
    ) : TreeItemRow()
}

public fun calculateBaseNameSelection(name: String): Pair<Int, Int> {
    val lastDot = name.lastIndexOf('.')
    return if (lastDot > 0) {
        0 to lastDot
    } else {
        0 to name.length
    }
}

public val TreeItemRow.name: String
    get() =
        when (this) {
            is TreeItemRow.RootRow -> name
            is TreeItemRow.FolderRow -> name
            is TreeItemRow.DocRefRow -> name
            is TreeItemRow.DocAliasRow -> name
        }

@Serializable
public enum class TreeDropPosition {
    Above,
    Into,
    Below,
}

@Serializable
public data class TreeDropTarget(
    val targetRootId: String,
    val targetNodeId: String,
    val position: TreeDropPosition,
    val isValid: Boolean = true,
    val errorMessage: String? = null,
    val isCrossRoot: Boolean = false,
    val isAliasCreation: Boolean = false,
)

@CircuitSerializable(AppScope::class)
public data class TreeNavigatorScreen(
    val initialRootId: String? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class SelectNode(val nodeId: String) : Event

        public data class ToggleSelectNode(val nodeId: String) : Event

        public data class ToggleExpand(val nodeId: String) : Event

        public data object ExpandAll : Event

        public data object CollapseAll : Event

        public data object RevealActiveDocument : Event

        public data class NavigateDown(val extendSelection: Boolean = false) : Event

        public data class NavigateUp(val extendSelection: Boolean = false) : Event

        public data object NavigateRight : Event

        public data object NavigateLeft : Event

        public data class QuickPreview(val docId: String? = null) : Event

        public data object ActivateSelected : Event

        public data class StartRenaming(val nodeId: String) : Event

        public data class SubmitRenaming(
            val rootId: String,
            val nodeId: String,
            val newName: String,
        ) : Event

        public data object CancelRenaming : Event

        public data class TogglePin(val rootId: String, val docId: String) : Event

        public data class CreateRoot(
            val name: String = "New Root",
            val isShared: Boolean = false,
        ) : Event

        public data class CreateDocument(
            val rootId: String,
            val parentFolderId: String? = null,
            val title: String = "Untitled.mdld",
            val docTypeId: String = DocTypeIds.MARKDOWN_LD,
        ) : Event

        public data class CreateFolder(
            val rootId: String,
            val parentFolderId: String? = null,
            val name: String = "New Folder",
        ) : Event

        public data class DeleteNode(val rootId: String, val nodeId: String) : Event

        public data class StartDragging(val nodeId: String) : Event

        public data class UpdateDragTarget(val target: TreeDropTarget?) : Event

        public data object CancelDragging : Event

        public data class ExecuteDrop(
            val draggedNodeId: String,
            val target: TreeDropTarget,
            val isAltPressed: Boolean = false,
        ) : Event

        public data class RelinkAlias(
            val rootId: String,
            val aliasId: String,
            val newTargetDocId: String,
        ) : Event

        public data class RemoveBrokenAlias(val rootId: String, val aliasId: String) : Event

        public data object OpenJoinRootDialog : Event

        public data object DismissJoinRootDialog : Event

        public data class UpdateJoinRootUriInput(val uri: String) : Event

        public data class SubmitJoinRoot(val uri: String) : Event

        public data class OpenShareRoot(val rootId: String) : Event

        public data class UpdateSearchFilter(val query: String) : Event
    }

    public data class RenamingState(
        val nodeId: String,
        val initialText: String = "",
        val selectionStart: Int = 0,
        val selectionEnd: Int = 0,
    )

    public data class TreeDragState(
        val draggedNodeId: String,
        val dropTarget: TreeDropTarget? = null,
    )

    public data class JoinRootDialogState(
        val uriInput: String = "",
        val errorMessage: String? = null,
        val isJoining: Boolean = false,
    )

    public data class State(
        val roots: List<RootItemState> = emptyList(),
        val linearizedItems: List<TreeItemRow> = emptyList(),
        val expandedNodeIds: Set<String> = emptySet(),
        val selectedNodeId: String? = null,
        val selectedNodeIds: Set<String> = emptySet(),
        val previewDocId: String? = null,
        val pinnedDocIds: Set<String> = emptySet(),
        val renaming: RenamingState? = null,
        val drag: TreeDragState? = null,
        val joinRootDialog: JoinRootDialogState? = null,
        val searchQuery: String = "",
        val stageAdapters: List<DocumentStageAdapter> = emptyList(),
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState
}
