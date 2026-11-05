package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.projection.SearchQueryService
import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.tree.TreeViewStateStore
import io.github.ptitjes.lava.ui.screens.access.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlin.random.Random

public val TreeItemRow.name: String
    get() = when (this) {
        is TreeItemRow.RootRow -> name
        is TreeItemRow.FolderRow -> name
        is TreeItemRow.DocRefRow -> name
        is TreeItemRow.DocAliasRow -> name
    }

@AssistedInject
public class TreeNavigatorPresenter(
    private val treeRepository: TreeRepository,
    private val accessRepository: AccessRepository,
    private val identityRepository: IdentityRepository,
    private val syncRepository: SyncRepository,
    @Assisted private val screen: TreeNavigatorScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<TreeNavigatorScreen.State> {

    public constructor(
        treeStore: TreeStore,
        treeViewStateStore: TreeViewStateStore,
        searchQueryService: SearchQueryService,
        accessRepository: AccessRepository,
        identityRepository: IdentityRepository,
        syncRepository: SyncRepository,
        screen: TreeNavigatorScreen,
        navigator: Navigator,
    ) : this(
        treeRepository = LavaTreeRepository(treeStore, treeViewStateStore, searchQueryService),
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        syncRepository = syncRepository,
        screen = screen,
        navigator = navigator,
    )

    public constructor(
        treeRepository: TreeRepository,
        accessRepository: AccessRepository,
        identityRepository: IdentityRepository,
        screen: TreeNavigatorScreen,
        navigator: Navigator,
    ) : this(
        treeRepository = treeRepository,
        accessRepository = accessRepository,
        identityRepository = identityRepository,
        syncRepository = io.github.ptitjes.lava.core.repository.NoOpSyncRepository,
        screen = screen,
        navigator = navigator,
    )

    @CircuitInject(TreeNavigatorScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: TreeNavigatorScreen,
            navigator: Navigator,
        ): TreeNavigatorPresenter
    }

    @Composable
    override fun present(): TreeNavigatorScreen.State {
        val scope = rememberStableCoroutineScope()

        var expandedNodeIds by retain {
            mutableStateOf(screen.initialRootId?.let { setOf(it) } ?: emptySet())
        }
        var selectedNodeId by retain { mutableStateOf(screen.initialRootId) }
        var selectedNodeIds by retain {
            mutableStateOf(screen.initialRootId?.let { setOf(it) } ?: emptySet())
        }
        var previewDocId by retain { mutableStateOf<String?>(null) }
        var pinnedDocIds by retain { mutableStateOf<Set<String>>(emptySet()) }

        var renamingNodeId by retain { mutableStateOf<String?>(null) }
        var renamingInitialText by retain { mutableStateOf("") }
        var renamingSelectionStart by retain { mutableStateOf(0) }
        var renamingSelectionEnd by retain { mutableStateOf(0) }

        var draggedNodeId by retain { mutableStateOf<String?>(null) }
        var dropTarget by retain { mutableStateOf<TreeDropTarget?>(null) }
        var searchQuery by retain { mutableStateOf("") }

        var isJoinRootDialogOpen by retain { mutableStateOf(false) }
        var joinRootUriInput by retain { mutableStateOf("") }
        var joinRootErrorMessage by retain { mutableStateOf<String?>(null) }
        var isJoiningRoot by retain { mutableStateOf(false) }

        var sharingRootId by retain { mutableStateOf<String?>(null) }

        val roots by treeRepository.roots.collectAsRetainedState(initial = emptyList())

        // Load persisted expansion on roots change
        LaunchedEffect(roots) {
            val updatedExpanded = expandedNodeIds.toMutableSet()
            for (r in roots) {
                val persisted = treeRepository.getExpandedNodes(r.rootId)
                updatedExpanded.add(r.rootId)
                if (persisted.isNotEmpty()) {
                    updatedExpanded.addAll(persisted)
                }
            }
            if (updatedExpanded != expandedNodeIds) {
                expandedNodeIds = updatedExpanded
            }
        }

        // Observe tree nodes for all roots
        val treeNodesFlow = remember(roots) {
            if (roots.isEmpty()) {
                flowOf(emptyMap<String, List<TreeNodeItemState>>())
            } else {
                val flows = roots.map { root ->
                    treeRepository.observeTree(root.rootId)
                }
                combine(flows) { arrays ->
                    roots.mapIndexed { idx, root ->
                        root.rootId to arrays[idx]
                    }.toMap()
                }
            }
        }
        val treeNodesByRoot by treeNodesFlow.collectAsRetainedState(initial = emptyMap())

        // Update pinned doc IDs from tree nodes
        LaunchedEffect(treeNodesByRoot) {
            val pinned = mutableSetOf<String>()
            for ((_, items) in treeNodesByRoot) {
                for (item in items) {
                    if (item.isPinned) {
                        when (item) {
                            is TreeNodeItemState.DocRef -> pinned.add(item.docId)
                            is TreeNodeItemState.DocAlias -> pinned.add(item.docId)
                            else -> {}
                        }
                    }
                }
            }
            pinnedDocIds = pinned
        }

        val linearizedItems = remember(
            roots,
            treeNodesByRoot,
            expandedNodeIds,
            searchQuery,
        ) {
            val projected = projectLinearizedTree(
                roots = roots,
                nodesByRoot = treeNodesByRoot,
                expandedNodeIds = expandedNodeIds,
            )
            if (searchQuery.isBlank()) {
                projected
            } else {
                val q = searchQuery.lowercase()
                projected.filter { it.name.lowercase().contains(q) }
            }
        }

        return TreeNavigatorScreen.State(
            roots = roots,
            linearizedItems = linearizedItems,
            expandedNodeIds = expandedNodeIds,
            selectedNodeId = selectedNodeId,
            selectedNodeIds = selectedNodeIds,
            previewDocId = previewDocId,
            pinnedDocIds = pinnedDocIds,
            renamingNodeId = renamingNodeId,
            renamingInitialText = renamingInitialText,
            renamingSelectionStart = renamingSelectionStart,
            renamingSelectionEnd = renamingSelectionEnd,
            draggedNodeId = draggedNodeId,
            dropTarget = dropTarget,
            searchQuery = searchQuery,
            isJoinRootDialogOpen = isJoinRootDialogOpen,
            joinRootUriInput = joinRootUriInput,
            joinRootErrorMessage = joinRootErrorMessage,
            isJoiningRoot = isJoiningRoot,
            sharingRootId = sharingRootId,
            eventSink = { event ->
                when (event) {
                    is TreeNavigatorScreen.Event.SelectNode -> {
                        selectedNodeId = event.nodeId
                        selectedNodeIds = setOf(event.nodeId)
                        val row = linearizedItems.firstOrNull { it.id == event.nodeId }
                        when (row) {
                            is TreeItemRow.DocRefRow -> {
                                navigator.goTo(DocumentEditorScreen(rootId = row.rootId, docId = row.docId))
                            }
                            is TreeItemRow.DocAliasRow -> {
                                if (!row.isBroken) {
                                    navigator.goTo(DocumentEditorScreen(rootId = row.rootId, docId = row.docId))
                                }
                            }
                            else -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.ToggleSelectNode -> {
                        val current = selectedNodeIds.toMutableSet()
                        if (current.contains(event.nodeId)) {
                            current.remove(event.nodeId)
                        } else {
                            current.add(event.nodeId)
                        }
                        selectedNodeIds = current
                        selectedNodeId = event.nodeId
                    }
                    is TreeNavigatorScreen.Event.ToggleExpand -> {
                        val current = expandedNodeIds.toMutableSet()
                        val isNowExpanded = !current.contains(event.nodeId)
                        if (isNowExpanded) {
                            current.add(event.nodeId)
                        } else {
                            current.remove(event.nodeId)
                        }
                        expandedNodeIds = current
                        val row = linearizedItems.firstOrNull { it.id == event.nodeId }
                        if (row != null) {
                            scope.launch {
                                treeRepository.setNodeExpanded(row.rootId, event.nodeId, isNowExpanded)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.ExpandAll -> {
                        val allNodeIds = mutableSetOf<String>()
                        roots.forEach { allNodeIds.add(it.rootId) }
                        treeNodesByRoot.values.forEach { list ->
                            list.filterIsInstance<TreeNodeItemState.Folder>().forEach { allNodeIds.add(it.nodeId) }
                        }
                        expandedNodeIds = allNodeIds
                    }
                    is TreeNavigatorScreen.Event.CollapseAll -> {
                        expandedNodeIds = emptySet()
                    }
                    is TreeNavigatorScreen.Event.NavigateDown -> {
                        val currentIndex = linearizedItems.indexOfFirst { it.id == selectedNodeId }
                        if (currentIndex < linearizedItems.size - 1) {
                            val nextRow = linearizedItems[currentIndex + 1]
                            selectedNodeId = nextRow.id
                            if (event.extendSelection) {
                                selectedNodeIds = selectedNodeIds + nextRow.id
                            } else {
                                selectedNodeIds = setOf(nextRow.id)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.NavigateUp -> {
                        val currentIndex = linearizedItems.indexOfFirst { it.id == selectedNodeId }
                        if (currentIndex > 0) {
                            val prevRow = linearizedItems[currentIndex - 1]
                            selectedNodeId = prevRow.id
                            if (event.extendSelection) {
                                selectedNodeIds = selectedNodeIds + prevRow.id
                            } else {
                                selectedNodeIds = setOf(prevRow.id)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.NavigateRight -> {
                        val row = linearizedItems.firstOrNull { it.id == selectedNodeId }
                        when (row) {
                            is TreeItemRow.RootRow -> {
                                if (!row.isExpanded) {
                                    expandedNodeIds = expandedNodeIds + row.id
                                    scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, true) }
                                } else {
                                    val idx = linearizedItems.indexOfFirst { it.id == row.id }
                                    if (idx + 1 < linearizedItems.size && linearizedItems[idx + 1].depth > row.depth) {
                                        val firstChild = linearizedItems[idx + 1]
                                        selectedNodeId = firstChild.id
                                        selectedNodeIds = setOf(firstChild.id)
                                    }
                                }
                            }
                            is TreeItemRow.FolderRow -> {
                                if (!row.isExpanded) {
                                    expandedNodeIds = expandedNodeIds + row.id
                                    scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, true) }
                                } else {
                                    val idx = linearizedItems.indexOfFirst { it.id == row.id }
                                    if (idx + 1 < linearizedItems.size && linearizedItems[idx + 1].depth > row.depth) {
                                        val firstChild = linearizedItems[idx + 1]
                                        selectedNodeId = firstChild.id
                                        selectedNodeIds = setOf(firstChild.id)
                                    }
                                }
                            }
                            else -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.NavigateLeft -> {
                        val row = linearizedItems.firstOrNull { it.id == selectedNodeId }
                        when (row) {
                            is TreeItemRow.RootRow -> {
                                if (row.isExpanded) {
                                    expandedNodeIds = expandedNodeIds - row.id
                                    scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, false) }
                                }
                            }
                            is TreeItemRow.FolderRow -> {
                                if (row.isExpanded) {
                                    expandedNodeIds = expandedNodeIds - row.id
                                    scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, false) }
                                } else {
                                    val parentId = row.parentId
                                    if (parentId != null) {
                                        selectedNodeId = parentId
                                        selectedNodeIds = setOf(parentId)
                                    } else {
                                        selectedNodeId = row.rootId
                                        selectedNodeIds = setOf(row.rootId)
                                    }
                                }
                            }
                            is TreeItemRow.DocRefRow -> {
                                val parentId = row.parentId
                                if (parentId != null) {
                                    selectedNodeId = parentId
                                    selectedNodeIds = setOf(parentId)
                                } else {
                                    selectedNodeId = row.rootId
                                    selectedNodeIds = setOf(row.rootId)
                                }
                            }
                            is TreeItemRow.DocAliasRow -> {
                                val parentId = row.parentId
                                if (parentId != null) {
                                    selectedNodeId = parentId
                                    selectedNodeIds = setOf(parentId)
                                } else {
                                    selectedNodeId = row.rootId
                                    selectedNodeIds = setOf(row.rootId)
                                }
                            }
                            null -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.QuickPreview -> {
                        val targetDocId = event.docId ?: (linearizedItems.firstOrNull { it.id == selectedNodeId } as? TreeItemRow.DocRefRow)?.docId
                        previewDocId = targetDocId
                    }
                    is TreeNavigatorScreen.Event.ActivateSelected -> {
                        val row = linearizedItems.firstOrNull { it.id == selectedNodeId }
                        when (row) {
                            is TreeItemRow.DocRefRow -> {
                                navigator.goTo(DocumentEditorScreen(rootId = row.rootId, docId = row.docId))
                            }
                            is TreeItemRow.DocAliasRow -> {
                                if (!row.isBroken) {
                                    navigator.goTo(DocumentEditorScreen(rootId = row.rootId, docId = row.docId))
                                }
                            }
                            is TreeItemRow.RootRow -> {
                                val isNowExpanded = !expandedNodeIds.contains(row.id)
                                expandedNodeIds = if (isNowExpanded) expandedNodeIds + row.id else expandedNodeIds - row.id
                                scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, isNowExpanded) }
                            }
                            is TreeItemRow.FolderRow -> {
                                val isNowExpanded = !expandedNodeIds.contains(row.id)
                                expandedNodeIds = if (isNowExpanded) expandedNodeIds + row.id else expandedNodeIds - row.id
                                scope.launch { treeRepository.setNodeExpanded(row.rootId, row.id, isNowExpanded) }
                            }
                            null -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.StartRenaming -> {
                        val row = linearizedItems.firstOrNull { it.id == event.nodeId }
                        if (row != null) {
                            renamingNodeId = event.nodeId
                            renamingInitialText = row.name
                            val (start, end) = calculateBaseNameSelection(row.name)
                            renamingSelectionStart = start
                            renamingSelectionEnd = end
                        }
                    }
                    is TreeNavigatorScreen.Event.SubmitRenaming -> {
                        val targetNodeId = event.nodeId
                        val newName = event.newName.trim()
                        if (newName.isNotBlank()) {
                            scope.launch {
                                treeRepository.renameNode(event.rootId, targetNodeId, newName)
                            }
                        }
                        renamingNodeId = null
                    }
                    is TreeNavigatorScreen.Event.CancelRenaming -> {
                        renamingNodeId = null
                    }
                    is TreeNavigatorScreen.Event.TogglePin -> {
                        val isPinned = pinnedDocIds.contains(event.docId)
                        scope.launch {
                            treeRepository.setPinned(event.rootId, event.docId, !isPinned)
                        }
                    }
                    is TreeNavigatorScreen.Event.CreateDocument -> {
                        scope.launch {
                            val randomSuffix = Random.nextInt(1000, 9999)
                            val docId = "doc-${randomSuffix}"
                            val newDoc = treeRepository.createDocRef(
                                rootId = event.rootId,
                                docId = docId,
                                name = event.title,
                                parentFolderId = event.parentFolderId,
                            )
                            navigator.goTo(DocumentEditorScreen(rootId = event.rootId, docId = newDoc.docId))
                        }
                    }
                    is TreeNavigatorScreen.Event.CreateFolder -> {
                        scope.launch {
                            treeRepository.createFolder(
                                rootId = event.rootId,
                                name = event.name,
                                parentFolderId = event.parentFolderId,
                            )
                        }
                    }
                    is TreeNavigatorScreen.Event.DeleteNode -> {
                        scope.launch {
                            treeRepository.deleteNode(event.rootId, event.nodeId)
                        }
                    }
                    is TreeNavigatorScreen.Event.StartDragging -> {
                        draggedNodeId = event.nodeId
                    }
                    is TreeNavigatorScreen.Event.UpdateDragTarget -> {
                        dropTarget = event.target
                    }
                    is TreeNavigatorScreen.Event.CancelDragging -> {
                        draggedNodeId = null
                        dropTarget = null
                    }
                    is TreeNavigatorScreen.Event.ExecuteDrop -> {
                        val target = event.target
                        val draggedId = event.draggedNodeId
                        if (target.isValid) {
                            scope.launch {
                                val draggedRow = linearizedItems.firstOrNull { it.id == draggedId }
                                val targetRow = linearizedItems.firstOrNull { it.id == target.targetNodeId }
                                if (draggedRow != null && targetRow != null) {
                                    val targetParentId = when (target.position) {
                                        TreeDropPosition.Into -> targetRow.id
                                        TreeDropPosition.Above, TreeDropPosition.Below -> when (targetRow) {
                                            is TreeItemRow.FolderRow -> targetRow.parentId
                                            is TreeItemRow.DocRefRow -> targetRow.parentId
                                            is TreeItemRow.DocAliasRow -> targetRow.parentId
                                            is TreeItemRow.RootRow -> null
                                        }
                                    }
                                    if (target.isAliasCreation || event.isAltPressed) {
                                        if (draggedRow.rootId != targetRow.rootId) {
                                            treeRepository.createCrossRootAlias(
                                                sourceRootId = draggedRow.rootId,
                                                nodeId = draggedId,
                                                targetRootId = targetRow.rootId,
                                                targetParentId = targetParentId,
                                            )
                                        } else {
                                            val docId = when (draggedRow) {
                                                is TreeItemRow.DocRefRow -> draggedRow.docId
                                                is TreeItemRow.DocAliasRow -> draggedRow.docId
                                                else -> draggedId
                                            }
                                            treeRepository.createDocAlias(
                                                rootId = targetRow.rootId,
                                                docId = docId,
                                                name = draggedRow.name,
                                                parentFolderId = targetParentId,
                                            )
                                        }
                                    } else {
                                        if (draggedRow.rootId != targetRow.rootId) {
                                            treeRepository.moveNodeAcrossRoots(
                                                sourceRootId = draggedRow.rootId,
                                                nodeId = draggedId,
                                                targetRootId = targetRow.rootId,
                                                targetParentId = targetParentId,
                                            )
                                        } else {
                                            treeRepository.moveNode(
                                                rootId = targetRow.rootId,
                                                nodeId = draggedId,
                                                newParentId = targetParentId ?: targetRow.rootId,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        draggedNodeId = null
                        dropTarget = null
                    }
                    is TreeNavigatorScreen.Event.RelinkAlias -> {
                        scope.launch {
                            treeRepository.relinkAlias(
                                rootId = event.rootId,
                                nodeId = event.aliasId,
                                newDocId = event.newTargetDocId,
                            )
                        }
                    }
                    is TreeNavigatorScreen.Event.RemoveBrokenAlias -> {
                        scope.launch {
                            treeRepository.deleteNode(event.rootId, event.aliasId)
                        }
                    }
                    is TreeNavigatorScreen.Event.OpenJoinRootDialog -> {
                        isJoinRootDialogOpen = true
                        joinRootUriInput = ""
                        joinRootErrorMessage = null
                    }
                    is TreeNavigatorScreen.Event.DismissJoinRootDialog -> {
                        isJoinRootDialogOpen = false
                        joinRootUriInput = ""
                        joinRootErrorMessage = null
                    }
                    is TreeNavigatorScreen.Event.UpdateJoinRootUriInput -> {
                        joinRootUriInput = event.uri
                    }
                    is TreeNavigatorScreen.Event.SubmitJoinRoot -> {
                        scope.launch {
                            isJoiningRoot = true
                            try {
                                val uri = event.uri.ifBlank { joinRootUriInput }.trim()
                                val parsed = LavaRendezvous.parseRootInviteUri(uri)
                                val created = if (parsed != null && syncRepository !== io.github.ptitjes.lava.core.repository.NoOpSyncRepository) {
                                    syncRepository.joinSharedRoot(parsed)
                                } else {
                                    val (targetRootId, targetRootName) = if (parsed != null) {
                                        parsed.rootId to parsed.name
                                    } else if (uri.isNotBlank()) {
                                        uri to uri
                                    } else {
                                        null to "Joined Root"
                                    }
                                    val c = treeRepository.createRoot(name = targetRootName, rootId = targetRootId)
                                    treeRepository.setRootShared(c.rootId, true)
                                    c.copy(isShared = true)
                                }
                                expandedNodeIds = expandedNodeIds + created.rootId
                                isJoinRootDialogOpen = false
                                joinRootUriInput = ""
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                joinRootErrorMessage = e.message ?: "Failed to join root"
                            } finally {
                                isJoiningRoot = false
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.OpenShareRoot -> {
                        scope.launch {
                            if (syncRepository !== io.github.ptitjes.lava.core.repository.NoOpSyncRepository) {
                                syncRepository.hostSharedRoot(event.rootId)
                            } else {
                                treeRepository.setRootShared(event.rootId, true)
                            }
                        }
                        navigator.goTo(RootAccessPolicyScreen(event.rootId))
                    }
                    is TreeNavigatorScreen.Event.DismissShareRoot -> {
                        sharingRootId = null
                    }
                    is TreeNavigatorScreen.Event.UpdateSearchFilter -> {
                        searchQuery = event.query
                    }
                }
            },
        )
    }
}
