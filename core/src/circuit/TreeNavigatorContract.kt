package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data class TreeNavigatorScreen(
    val initialRootId: String? = null,
) : CircuitScreen

public sealed interface TreeNavigatorUiEvent : CircuitUiEvent {
    public data class SelectRoot(val rootId: String) : TreeNavigatorUiEvent
    public data class SelectNode(val nodeId: String) : TreeNavigatorUiEvent
    public data class ToggleExpand(val nodeId: String) : TreeNavigatorUiEvent
    public data class CreateFolder(val rootId: String, val name: String, val parentFolderId: String? = null) : TreeNavigatorUiEvent
    public data class CreateDoc(val rootId: String, val name: String, val docTypeId: String = "lava:type:markdown-ld", val parentFolderId: String? = null) : TreeNavigatorUiEvent
    public data class MoveNode(val rootId: String, val nodeId: String, val newParentId: String, val sortOrder: Double) : TreeNavigatorUiEvent
    public data class RenameNode(val rootId: String, val nodeId: String, val newName: String) : TreeNavigatorUiEvent
    public data class DeleteNode(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
    public data class TogglePin(val rootId: String, val nodeId: String) : TreeNavigatorUiEvent
}

public data class TreeNavigatorUiState(
    val roots: List<RootItemState> = emptyList(),
    val activeRootId: String? = null,
    val treeNodes: List<TreeNodeItemState> = emptyList(),
    val expandedNodeIds: Set<String> = emptySet(),
    val selectedNodeId: String? = null,
    val eventSink: (TreeNavigatorUiEvent) -> Unit,
) : CircuitUiState

public class TreeNavigatorPresenter(
    private val repository: TreeRepository,
    private val screen: TreeNavigatorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<TreeNavigatorUiState> {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun present(scope: CoroutineScope): StateFlow<TreeNavigatorUiState> {
        val activeRootFlow = MutableStateFlow(screen.initialRootId)
        val expandedNodesFlow = MutableStateFlow<Set<String>>(emptySet())
        val selectedNodeFlow = MutableStateFlow<String?>(null)

        val eventSink: (TreeNavigatorUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is TreeNavigatorUiEvent.SelectRoot -> {
                        activeRootFlow.value = event.rootId
                    }
                    is TreeNavigatorUiEvent.SelectNode -> {
                        selectedNodeFlow.value = event.nodeId
                    }
                    is TreeNavigatorUiEvent.ToggleExpand -> {
                        val current = expandedNodesFlow.value
                        expandedNodesFlow.value = if (current.contains(event.nodeId)) {
                            current - event.nodeId
                        } else {
                            current + event.nodeId
                        }
                    }
                    is TreeNavigatorUiEvent.CreateFolder -> {
                        repository.createFolder(event.rootId, event.name, event.parentFolderId)
                    }
                    is TreeNavigatorUiEvent.CreateDoc -> {
                        val docId = "doc-${event.name.lowercase().replace(" ", "-")}-${kotlin.random.Random.nextInt(1000, 9999)}"
                        repository.createDocRef(event.rootId, docId, event.name, event.docTypeId, event.parentFolderId)
                    }
                    is TreeNavigatorUiEvent.MoveNode -> {
                        repository.moveNode(event.rootId, event.nodeId, event.newParentId, event.sortOrder)
                    }
                    is TreeNavigatorUiEvent.RenameNode -> {
                        repository.renameNode(event.rootId, event.nodeId, event.newName)
                    }
                    is TreeNavigatorUiEvent.DeleteNode -> {
                        repository.deleteNode(event.rootId, event.nodeId)
                    }
                    is TreeNavigatorUiEvent.TogglePin -> {
                        val isPinned = repository.isPinned(event.rootId, event.nodeId)
                        repository.setPinned(event.rootId, event.nodeId, !isPinned)
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            TreeNavigatorUiState(
                activeRootId = screen.initialRootId,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            val combinedFlow = activeRootFlow.flatMapLatest { activeRootId ->
                val treeNodesFlow = if (activeRootId != null) {
                    repository.observeTree(activeRootId)
                } else {
                    flowOf(emptyList())
                }

                combine(
                    repository.roots,
                    treeNodesFlow,
                    expandedNodesFlow,
                    selectedNodeFlow,
                ) { roots, nodes, expanded, selected ->
                    val resolvedRootId = activeRootId ?: roots.firstOrNull()?.rootId
                    TreeNavigatorUiState(
                        roots = roots,
                        activeRootId = resolvedRootId,
                        treeNodes = nodes,
                        expandedNodeIds = expanded,
                        selectedNodeId = selected,
                        eventSink = eventSink,
                    )
                }
            }

            combinedFlow.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
