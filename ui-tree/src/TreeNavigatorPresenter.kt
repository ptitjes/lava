package io.github.ptitjes.lava.ui.tree

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.isDefaultPersonal
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentStageRegistry
import io.github.ptitjes.lava.ui.contracts.RootAccessPolicyScreen
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.TreeViewStateStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchTreeStateProducer
import io.github.ptitjes.lava.ui.contracts.name
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch

@AssistedInject
public class TreeNavigatorPresenter(
    private val treeStore: TreeStore,
    private val treeViewStateStore: TreeViewStateStore,
    private val workspaceTreeProducer: WorkbenchTreeStateProducer,
    private val stageRegistry: DocumentStageRegistry = DocumentStageRegistry(),
    @Assisted private val screen: TreeNavigatorScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<TreeNavigatorScreen.State> {

    public constructor(
        treeStore: TreeStore,
        treeViewStateStore: TreeViewStateStore,
        screen: TreeNavigatorScreen,
        navigator: Navigator,
    ) : this(
        treeStore = treeStore,
        treeViewStateStore = treeViewStateStore,
        workspaceTreeProducer = LavaWorkbenchTreeStateProducer(treeStore),
        stageRegistry = DocumentStageRegistry(),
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

        val treeState = workspaceTreeProducer()
        val roots = treeState.roots
        val treeNodesByRoot = treeState.treeNodesByRoot

        var expandedNodeIds by retain {
            mutableStateOf(screen.initialRootId?.let { setOf(it) } ?: emptySet())
        }

        val selectionState = retain {
            TreeSelectionStateHolder(
                initialSelectedNodeId =
                    if (screen.activeDocId == null) screen.initialRootId else null,
            )
        }

        val joinRootDialogHolder = retain {
            JoinRootDialogStateHolder(
                treeStore = treeStore,
                coroutineScope = scope,
                onRootJoined = { rootId ->
                    expandedNodeIds = expandedNodeIds + rootId
                },
            )
        }

        var previewDocId by retain { mutableStateOf<String?>(null) }
        var dragState by retain { mutableStateOf<TreeNavigatorScreen.TreeDragState?>(null) }
        var searchQuery by retain { mutableStateOf("") }
        var lastRevealedActiveDoc by retain { mutableStateOf<Pair<String?, String?>?>(null) }

        // Load persisted expansion on roots change
        LaunchedEffect(roots) {
            val updatedExpanded = expandedNodeIds.toMutableSet()
            for (r in roots) {
                val persisted = treeViewStateStore.getExpandedNodes(r.rootId)
                updatedExpanded.add(r.rootId.value)
                if (persisted.isNotEmpty()) {
                    updatedExpanded.addAll(persisted)
                }
            }
            if (updatedExpanded != expandedNodeIds) {
                expandedNodeIds = updatedExpanded
            }
        }

        // Expand ancestors and select the top-most matching node when an active document is passed
        LaunchedEffect(roots, treeNodesByRoot, screen.activeRootId, screen.activeDocId) {
            val targetDocId = screen.activeDocId ?: return@LaunchedEffect
            val targetKey = screen.activeRootId to targetDocId
            if (lastRevealedActiveDoc == targetKey) return@LaunchedEffect

            val match =
                findTopMostDocumentNode(
                    roots = roots,
                    nodesByRoot = treeNodesByRoot,
                    docId = targetDocId,
                    preferredRootId = screen.activeRootId,
                )
            if (match != null) {
                if (!expandedNodeIds.containsAll(match.ancestorIdsToExpand)) {
                    expandedNodeIds = expandedNodeIds + match.ancestorIdsToExpand
                }
                selectionState.selectNode(match.nodeId)
                lastRevealedActiveDoc = targetKey
            }
        }

        // Derive pinned doc IDs synchronously from tree nodes
        val pinnedDocIds =
            remember(treeNodesByRoot) {
                val pinned = mutableSetOf<String>()
                for ((_, items) in treeNodesByRoot) {
                    for (item in items) {
                        if (item.isPinned) {
                            when (item) {
                                is TreeNodeItemState.DocRef -> pinned.add(item.docId.value)
                                is TreeNodeItemState.DocAlias -> pinned.add(item.docId.value)
                                else -> {}
                            }
                        }
                    }
                }
                pinned
            }

        val linearizedItems =
            remember(
                roots,
                treeNodesByRoot,
                expandedNodeIds,
                searchQuery,
            ) {
                val projected =
                    projectLinearizedTree(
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
            selectedNodeId = selectionState.selectedNodeId,
            selectedNodeIds = selectionState.selectedNodeIds,
            previewDocId = previewDocId,
            pinnedDocIds = pinnedDocIds,
            renaming = selectionState.renaming,
            drag = dragState,
            joinRootDialog = joinRootDialogHolder.state,
            searchQuery = searchQuery,
            stageAdapters = stageRegistry.all,
            eventSink = { event ->
                when (event) {
                    is TreeNavigatorScreen.Event.SelectNode -> {
                        selectionState.selectNode(event.nodeId)
                        val row = linearizedItems.firstOrNull { it.id == event.nodeId }
                        when (row) {
                            is TreeItemRow.DocRefRow -> {
                                navigator.goTo(
                                    DocumentEditorScreen(
                                        rootId = row.rootId.toRootId(),
                                        docId = row.docId.toDocId(),
                                    ),
                                )
                            }
                            is TreeItemRow.DocAliasRow -> {
                                if (!row.isBroken) {
                                    navigator.goTo(
                                        DocumentEditorScreen(
                                            rootId = row.rootId.toRootId(),
                                            docId = row.docId.toDocId(),
                                        ),
                                    )
                                }
                            }
                            else -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.ToggleSelectNode -> {
                        selectionState.toggleSelectNode(event.nodeId)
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
                                treeViewStateStore.setNodeExpanded(
                                    row.rootId.toRootId(),
                                    event.nodeId,
                                    isNowExpanded,
                                )
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.ExpandAll -> {
                        val allNodeIds = mutableSetOf<String>()
                        roots.forEach { allNodeIds.add(it.rootId.value) }
                        treeNodesByRoot.values.forEach { list ->
                            list.filterIsInstance<TreeNodeItemState.Folder>().forEach {
                                allNodeIds.add(it.nodeId)
                            }
                        }
                        expandedNodeIds = allNodeIds
                    }
                    is TreeNavigatorScreen.Event.CollapseAll -> {
                        expandedNodeIds = emptySet()
                    }
                    is TreeNavigatorScreen.Event.RevealActiveDocument -> {}
                    is TreeNavigatorScreen.Event.NavigateDown -> {
                        selectionState.navigateDown(linearizedItems, event.extendSelection)
                    }
                    is TreeNavigatorScreen.Event.NavigateUp -> {
                        selectionState.navigateUp(linearizedItems, event.extendSelection)
                    }
                    is TreeNavigatorScreen.Event.NavigateRight -> {
                        selectionState.navigateRight(linearizedItems) { rootId, nodeId ->
                            expandedNodeIds = expandedNodeIds + nodeId
                            scope.launch {
                                treeViewStateStore.setNodeExpanded(rootId.toRootId(), nodeId, true)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.NavigateLeft -> {
                        selectionState.navigateLeft(linearizedItems) { rootId, nodeId ->
                            expandedNodeIds = expandedNodeIds - nodeId
                            scope.launch {
                                treeViewStateStore.setNodeExpanded(rootId.toRootId(), nodeId, false)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.QuickPreview -> {
                        val targetDocId =
                            event.docId
                                ?: (linearizedItems.firstOrNull {
                                        it.id == selectionState.selectedNodeId
                                    } as? TreeItemRow.DocRefRow)
                                    ?.docId
                        previewDocId = targetDocId
                    }
                    is TreeNavigatorScreen.Event.ActivateSelected -> {
                        val row = linearizedItems.firstOrNull {
                            it.id == selectionState.selectedNodeId
                        }
                        when (row) {
                            is TreeItemRow.DocRefRow -> {
                                navigator.goTo(
                                    DocumentEditorScreen(
                                        rootId = row.rootId.toRootId(),
                                        docId = row.docId.toDocId(),
                                    ),
                                )
                            }
                            is TreeItemRow.DocAliasRow -> {
                                if (!row.isBroken) {
                                    navigator.goTo(
                                        DocumentEditorScreen(
                                            rootId = row.rootId.toRootId(),
                                            docId = row.docId.toDocId(),
                                        ),
                                    )
                                }
                            }
                            is TreeItemRow.RootRow -> {
                                val isNowExpanded = !expandedNodeIds.contains(row.id)
                                expandedNodeIds =
                                    if (isNowExpanded) expandedNodeIds + row.id
                                    else expandedNodeIds - row.id
                                scope.launch {
                                    treeViewStateStore.setNodeExpanded(
                                        row.rootId.toRootId(),
                                        row.id,
                                        isNowExpanded,
                                    )
                                }
                            }
                            is TreeItemRow.FolderRow -> {
                                val isNowExpanded = !expandedNodeIds.contains(row.id)
                                expandedNodeIds =
                                    if (isNowExpanded) expandedNodeIds + row.id
                                    else expandedNodeIds - row.id
                                scope.launch {
                                    treeViewStateStore.setNodeExpanded(
                                        row.rootId.toRootId(),
                                        row.id,
                                        isNowExpanded,
                                    )
                                }
                            }
                            null -> {}
                        }
                    }
                    is TreeNavigatorScreen.Event.StartRenaming -> {
                        selectionState.startRenaming(linearizedItems, event.nodeId)
                    }
                    is TreeNavigatorScreen.Event.SubmitRenaming -> {
                        val targetNodeId = event.nodeId
                        val newName = event.newName.trim()
                        if (newName.isNotBlank()) {
                            scope.launch {
                                treeStore.renameNode(event.rootId.toRootId(), targetNodeId, newName)
                            }
                        }
                        selectionState.finishRenaming()
                    }
                    is TreeNavigatorScreen.Event.CancelRenaming -> {
                        selectionState.cancelRenaming()
                    }
                    is TreeNavigatorScreen.Event.TogglePin -> {
                        val isPinned = pinnedDocIds.contains(event.docId)
                        scope.launch {
                            treeStore.setPinned(event.rootId.toRootId(), event.docId, !isPinned)
                        }
                    }
                    is TreeNavigatorScreen.Event.CreateRoot -> {
                        scope.launch {
                            val newRoot = treeStore.createRoot(name = event.name)
                            if (event.isShared) {
                                treeStore.setRootShared(newRoot.rootId, true)
                            }
                        }
                    }
                    is TreeNavigatorScreen.Event.CreateDocument -> {
                        scope.launch {
                            val docId = DocId.random().value
                            val effectiveAdapter = stageRegistry.adapterForOrNull(event.docTypeId)
                            val effectiveTitle =
                                if (event.title.equals("Untitled", ignoreCase = true)) {
                                    effectiveAdapter?.defaultUntitledName ?: event.title
                                } else {
                                    event.title
                                }
                            val newDoc =
                                treeStore.createDocRef(
                                    rootId = event.rootId.toRootId(),
                                    docId = docId.toDocId(),
                                    name = effectiveTitle,
                                    docTypeId = event.docTypeId.toDocTypeId(),
                                    parentFolderId = event.parentFolderId,
                                )
                            navigator.goTo(
                                DocumentEditorScreen(
                                    rootId = event.rootId.toRootId(),
                                    docId = newDoc.docId,
                                ),
                            )
                        }
                    }
                    is TreeNavigatorScreen.Event.CreateFolder -> {
                        scope.launch {
                            treeStore.createFolder(
                                rootId = event.rootId.toRootId(),
                                name = event.name,
                                parentFolderId = event.parentFolderId,
                            )
                        }
                    }
                    is TreeNavigatorScreen.Event.DeleteNode -> {
                        scope.launch {
                            treeStore.deleteNode(event.rootId.toRootId(), event.nodeId)
                        }
                    }
                    is TreeNavigatorScreen.Event.StartDragging -> {
                        dragState = TreeNavigatorScreen.TreeDragState(draggedNodeId = event.nodeId)
                    }
                    is TreeNavigatorScreen.Event.UpdateDragTarget -> {
                        dragState = dragState?.copy(dropTarget = event.target)
                    }
                    is TreeNavigatorScreen.Event.CancelDragging -> {
                        dragState = null
                    }
                    is TreeNavigatorScreen.Event.ExecuteDrop -> {
                        val target = event.target
                        val draggedId = event.draggedNodeId
                        if (target.isValid) {
                            scope.launch {
                                executeTreeDrop(
                                    treeStore = treeStore,
                                    linearizedItems = linearizedItems,
                                    draggedNodeId = draggedId,
                                    target = target,
                                    isAltPressed = event.isAltPressed,
                                )
                            }
                        }
                        dragState = null
                    }
                    is TreeNavigatorScreen.Event.RelinkAlias -> {
                        scope.launch {
                            treeStore.relinkAlias(
                                rootId = event.rootId.toRootId(),
                                nodeId = event.aliasId,
                                newDocId = event.newTargetDocId.toDocId(),
                            )
                        }
                    }
                    is TreeNavigatorScreen.Event.RemoveBrokenAlias -> {
                        scope.launch {
                            treeStore.deleteNode(event.rootId.toRootId(), event.aliasId)
                        }
                    }
                    is TreeNavigatorScreen.Event.OpenJoinRootDialog -> {
                        joinRootDialogHolder.open()
                    }
                    is TreeNavigatorScreen.Event.DismissJoinRootDialog -> {
                        joinRootDialogHolder.dismiss()
                    }
                    is TreeNavigatorScreen.Event.UpdateJoinRootUriInput -> {
                        joinRootDialogHolder.updateUriInput(event.uri)
                    }
                    is TreeNavigatorScreen.Event.SubmitJoinRoot -> {
                        joinRootDialogHolder.submit(event.uri)
                    }
                    is TreeNavigatorScreen.Event.OpenShareRoot -> {
                        val rootId = event.rootId.toRootId()
                        if (!rootId.isDefaultPersonal()) {
                            scope.launch {
                                treeStore.setRootShared(rootId, true)
                            }
                            navigator.goTo(RootAccessPolicyScreen(event.rootId))
                        }
                    }
                    is TreeNavigatorScreen.Event.UpdateSearchFilter -> {
                        searchQuery = event.query
                    }
                }
            },
        )
    }
}
