package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.core.workspace.DetachedWindow
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.PaneNode
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometry
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometryStorage
import io.github.ptitjes.lava.core.workspace.allLeaves
import io.github.ptitjes.lava.core.workspace.allTabs
import io.github.ptitjes.lava.core.workspace.closeTab
import io.github.ptitjes.lava.core.workspace.dockTab
import io.github.ptitjes.lava.core.workspace.findLeaf
import io.github.ptitjes.lava.core.workspace.findLeafContainingTab
import io.github.ptitjes.lava.core.workspace.findLeafForDoc
import io.github.ptitjes.lava.core.workspace.openTab
import io.github.ptitjes.lava.core.workspace.pinTab
import io.github.ptitjes.lava.core.workspace.selectTab
import io.github.ptitjes.lava.core.workspace.setSplitRatio
import io.github.ptitjes.lava.core.workspace.splitLeaf
import io.github.ptitjes.lava.core.workspace.tearOffTab
import io.github.ptitjes.lava.core.workspace.unpinTab
import io.github.ptitjes.lava.core.workspace.updateTabTitle
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.CloseDetachedWindow
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.CloseTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.DockDetachedWindow
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.EndTabDrag
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.FocusPane
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.OpenTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.PinTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.RestoreGeometry
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SelectTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SetSplitRatio
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SplitPane
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.StartTabDrag
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.TearOffTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.UnpinTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.UpdateTabDrag
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlin.random.Random

@AssistedInject
public class EditorGridPresenter(
    private val sessionManager: DocumentSessionManager,
    private val storage: WorkspaceGeometryStorage,
    private val treeRepository: TreeRepository,
    @Assisted private val screen: EditorGridScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<EditorGridScreen.State> {

    public constructor(
        sessionManager: DocumentSessionManager,
        storage: WorkspaceGeometryStorage,
        screen: EditorGridScreen,
        navigator: Navigator? = null,
    ) : this(
        sessionManager = sessionManager,
        storage = storage,
        treeRepository = sessionManager.treeRepository ?: error("TreeRepository is required for EditorGridPresenter"),
        screen = screen,
        navigator = navigator,
    )

    @CircuitInject(EditorGridScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: EditorGridScreen,
            navigator: Navigator?,
        ): EditorGridPresenter
    }

    @Composable
    override fun present(): EditorGridScreen.State {
        val scope = rememberStableCoroutineScope()
        val sessionHandles = retain { mutableMapOf<String, DocumentSessionHandle>() }
        val sessionSyncMutex = retain { kotlinx.coroutines.sync.Mutex() }

        val roots by treeRepository.roots.collectAsRetainedState(initial = emptyList())

        val initialTab = if (!screen.initialRootId.isNullOrBlank() && !screen.initialDocId.isNullOrBlank()) {
            val initialTitle = sessionManager.getSession(screen.initialDocId)?.title
                ?: (treeRepository as? LavaTreeRepository)?.peekDocumentTitle(screen.initialRootId, screen.initialDocId)
                ?: screen.initialDocId
            EditorTab(
                id = "tab-init",
                rootId = screen.initialRootId,
                docId = screen.initialDocId,
                title = initialTitle,
                isPreview = false,
            )
        } else null

        val initialLeaf = retain {
            PaneNode.Leaf(
                id = "leaf-main",
                tabs = listOfNotNull(initialTab),
                activeTabId = initialTab?.id,
            )
        }

        var rootPane by retain { mutableStateOf<PaneNode>(initialLeaf) }
        var activeLeafId by retain { mutableStateOf<String?>(initialLeaf.id) }
        var activeTab by retain { mutableStateOf<EditorTab?>(initialLeaf.activeTab) }
        var draggedTab by retain { mutableStateOf<EditorTab?>(null) }
        var draggedTabQuadrant by retain { mutableStateOf<DockQuadrant?>(null) }
        var hoveredLeafId by retain { mutableStateOf<String?>(null) }
        var detachedWindows by retain { mutableStateOf<List<DetachedWindow>>(emptyList()) }
        var isLoaded by retain { mutableStateOf(false) }
        var lastAppliedScreenDoc by retain { mutableStateOf(screen.initialRootId to screen.initialDocId) }
        var lastSeenScreenProps by retain { mutableStateOf(screen.initialRootId to screen.initialDocId) }

        val observedRootIds = remember(roots, rootPane, detachedWindows, screen.initialRootId) {
            (roots.map { it.rootId } +
                rootPane.allTabs().map { it.rootId } +
                detachedWindows.flatMap { w -> w.rootPane.allTabs().map { it.rootId } } +
                listOfNotNull(screen.initialRootId))
                .filter { it.isNotBlank() }
                .distinct()
        }

        val treeNodesFlow = remember(observedRootIds) {
            if (observedRootIds.isEmpty()) {
                flowOf(emptyMap<String, List<TreeNodeItemState>>())
            } else {
                val flows = observedRootIds.map { rootId ->
                    treeRepository.observeTree(rootId)
                }
                combine(flows) { arrays ->
                    observedRootIds.mapIndexed { idx, rootId ->
                        rootId to arrays[idx]
                    }.toMap()
                }
            }
        }
        val treeNodesByRoot by treeNodesFlow.collectAsRetainedState(initial = emptyMap())

        fun resolveTitleFromTree(rootId: String, docId: String, fallback: String = docId): String {
            val nodes = treeNodesByRoot[rootId]
            if (nodes != null) {
                val docRef = nodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull { it.docId == docId }
                if (docRef != null && docRef.name.isNotBlank()) return docRef.name
                val docAlias = nodes.filterIsInstance<TreeNodeItemState.DocAlias>().firstOrNull { it.docId == docId }
                if (docAlias != null && docAlias.name.isNotBlank()) return docAlias.name
            }
            val sessionTitle = sessionManager.getSession(docId)?.title
            if (!sessionTitle.isNullOrBlank() && sessionTitle != docId) return sessionTitle
            val treeTitle = (treeRepository as? LavaTreeRepository)?.peekDocumentTitle(rootId, docId)
            if (!treeTitle.isNullOrBlank() && treeTitle != docId) return treeTitle
            return fallback
        }

        fun extractAllDocKeys(currentRoot: PaneNode, currentDetached: List<DetachedWindow>): Set<Pair<String, String>> {
            val mainTabs = currentRoot.allTabs()
            val detachedTabs = currentDetached.flatMap { it.rootPane.allTabs() }
            return (mainTabs + detachedTabs).map { it.rootId to it.docId }.toSet()
        }

        suspend fun syncSessionHandles(currentRoot: PaneNode, currentDetached: List<DetachedWindow>) {
            val allDocKeys = extractAllDocKeys(currentRoot, currentDetached)
            val currentKeys = allDocKeys.map { "${it.first}:${it.second}" }.toSet()
            val toRemove = sessionHandles.keys.filter { it !in currentKeys }
            for (key in toRemove) {
                sessionHandles.remove(key)?.close()
            }
            sessionSyncMutex.lock()
            try {
                for ((rootId, docId) in allDocKeys) {
                    val key = "$rootId:$docId"
                    if (!sessionHandles.containsKey(key)) {
                        val handle = sessionManager.acquireSession(rootId, docId)
                        sessionHandles[key] = handle
                    }
                }
            } finally {
                sessionSyncMutex.unlock()
            }
        }

        fun updateStateAndPersist(
            newRootPane: PaneNode,
            newDetachedWindows: List<DetachedWindow>,
            newActiveLeafId: String?,
            newActiveTab: EditorTab?,
            newDraggedTab: EditorTab? = null,
            newDraggedTabQuadrant: DockQuadrant? = null,
            newHoveredLeafId: String? = null,
        ) {
            rootPane = newRootPane
            detachedWindows = newDetachedWindows
            activeLeafId = newActiveLeafId
            activeTab = newActiveTab
            draggedTab = newDraggedTab
            draggedTabQuadrant = newDraggedTabQuadrant
            hoveredLeafId = newHoveredLeafId

            scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                syncSessionHandles(newRootPane, newDetachedWindows)
                storage.saveGeometry(
                    WorkspaceGeometry(
                        rootPane = newRootPane,
                        activeLeafId = newActiveLeafId,
                        activeTabId = newActiveTab?.id,
                        detachedWindows = newDetachedWindows,
                    )
                )
            }
        }

        suspend fun applyDocumentSelection(
            baseRootPane: PaneNode,
            baseDetached: List<DetachedWindow>,
            baseActiveLeafId: String?,
            targetRootId: String,
            targetDocId: String,
        ) {
            val currentLeaf = baseActiveLeafId?.let { baseRootPane.findLeaf(it) }
                ?: baseRootPane.allLeaves().firstOrNull()
            val currentActive = currentLeaf?.activeTab
            if (currentActive?.rootId == targetRootId && currentActive.docId == targetDocId) {
                val resolvedTitle = resolveTitleFromTree(
                    targetRootId,
                    targetDocId,
                    targetDocId,
                )
                val updatedPane = baseRootPane.updateTabTitle(targetRootId, targetDocId, resolvedTitle)
                val updatedLeaf = updatedPane.findLeaf(currentLeaf.id) ?: updatedPane.allLeaves().firstOrNull()
                updateStateAndPersist(
                    newRootPane = updatedPane,
                    newDetachedWindows = baseDetached,
                    newActiveLeafId = updatedLeaf?.id,
                    newActiveTab = updatedLeaf?.activeTab,
                )
                return
            }

            val leafWithDoc = if (currentLeaf != null && currentLeaf.tabs.any { it.rootId == targetRootId && it.docId == targetDocId }) {
                currentLeaf
            } else {
                baseRootPane.findLeafForDoc(targetRootId, targetDocId)
            }

            val resolvedTitle = resolveTitleFromTree(
                targetRootId,
                targetDocId,
                targetDocId,
            )

            if (leafWithDoc != null) {
                val existingTab = leafWithDoc.tabs.first { it.rootId == targetRootId && it.docId == targetDocId }
                val selectedGrid = baseRootPane
                    .selectTab(leafWithDoc.id, existingTab.id)
                    .updateTabTitle(targetRootId, targetDocId, resolvedTitle)
                val updatedLeaf = selectedGrid.findLeaf(leafWithDoc.id)
                updateStateAndPersist(
                    newRootPane = selectedGrid,
                    newDetachedWindows = baseDetached,
                    newActiveLeafId = updatedLeaf?.id,
                    newActiveTab = updatedLeaf?.activeTab,
                )
            } else {
                val newTab = EditorTab(
                    id = "tab-${Random.nextLong().toString(16)}",
                    rootId = targetRootId,
                    docId = targetDocId,
                    title = resolvedTitle,
                    isPreview = false,
                )
                val targetLeafId = currentLeaf?.id ?: baseRootPane.allLeaves().firstOrNull()?.id
                val updatedGrid = baseRootPane.openTab(newTab, targetLeafId)
                val updatedLeaf = updatedGrid.findLeafForDoc(targetRootId, targetDocId)
                    ?: updatedGrid.findLeaf(targetLeafId ?: "")
                    ?: updatedGrid.allLeaves().firstOrNull()
                updateStateAndPersist(
                    newRootPane = updatedGrid,
                    newDetachedWindows = baseDetached,
                    newActiveLeafId = updatedLeaf?.id,
                    newActiveTab = updatedLeaf?.activeTab,
                )
            }
        }

        LaunchedEffect(Unit) {
            val saved = storage.loadGeometry()
            if (saved != null) {
                val leaf = saved.activeLeafId?.let { saved.rootPane.findLeaf(it) }
                    ?: saved.rootPane.allLeaves().firstOrNull()
                val initRootId = screen.initialRootId
                val initDocId = screen.initialDocId
                if (!initRootId.isNullOrBlank() && !initDocId.isNullOrBlank()) {
                    lastAppliedScreenDoc = initRootId to initDocId
                    applyDocumentSelection(
                        baseRootPane = saved.rootPane,
                        baseDetached = saved.detachedWindows,
                        baseActiveLeafId = leaf?.id,
                        targetRootId = initRootId,
                        targetDocId = initDocId,
                    )
                } else {
                    rootPane = saved.rootPane
                    detachedWindows = saved.detachedWindows
                    activeLeafId = leaf?.id
                    activeTab = leaf?.activeTab
                    syncSessionHandles(saved.rootPane, saved.detachedWindows)
                }
            } else if (initialTab != null) {
                val resolved = resolveTitleFromTree(
                    initialTab.rootId,
                    initialTab.docId,
                    initialTab.docId,
                )
                if (resolved != initialTab.title) {
                    rootPane = rootPane.updateTabTitle(initialTab.rootId, initialTab.docId, resolved)
                    activeTab = rootPane.findLeaf(activeLeafId ?: "")?.activeTab
                }
                syncSessionHandles(rootPane, detachedWindows)
            }
            isLoaded = true
        }

        LaunchedEffect(screen.initialRootId, screen.initialDocId) {
            val targetRootId = screen.initialRootId
            val targetDocId = screen.initialDocId
            val nextScreenDoc = targetRootId to targetDocId
            if (nextScreenDoc == lastSeenScreenProps && nextScreenDoc == lastAppliedScreenDoc) return@LaunchedEffect
            if (!isLoaded && nextScreenDoc == lastSeenScreenProps) return@LaunchedEffect
            lastSeenScreenProps = nextScreenDoc
            if (nextScreenDoc == lastAppliedScreenDoc) return@LaunchedEffect
            lastAppliedScreenDoc = nextScreenDoc

            if (!targetRootId.isNullOrBlank() && !targetDocId.isNullOrBlank()) {
                applyDocumentSelection(
                    baseRootPane = rootPane,
                    baseDetached = detachedWindows,
                    baseActiveLeafId = activeLeafId,
                    targetRootId = targetRootId,
                    targetDocId = targetDocId,
                )
            }
        }

        // Reactively update open tab titles when TreeRepository nodes change or documents are renamed
        LaunchedEffect(treeNodesByRoot) {
            var updatedGrid = rootPane
            var gridChanged = false
            for (tab in rootPane.allTabs()) {
                val resolved = resolveTitleFromTree(tab.rootId, tab.docId, tab.title)
                if (resolved != tab.title) {
                    updatedGrid = updatedGrid.updateTabTitle(tab.rootId, tab.docId, resolved)
                    gridChanged = true
                }
            }
            var detachedChanged = false
            val updatedDetached = detachedWindows.map { window ->
                var winPane = window.rootPane
                var winTitle = window.title
                for (tab in window.rootPane.allTabs()) {
                    val resolved = resolveTitleFromTree(tab.rootId, tab.docId, tab.title)
                    if (resolved != tab.title) {
                        winPane = winPane.updateTabTitle(tab.rootId, tab.docId, resolved)
                        winTitle = resolved
                        detachedChanged = true
                    }
                }
                if (winPane !== window.rootPane || winTitle != window.title) {
                    window.copy(rootPane = winPane, title = winTitle)
                } else {
                    window
                }
            }
            if (gridChanged || detachedChanged) {
                val leaf = activeLeafId?.let { updatedGrid.findLeaf(it) }
                    ?: updatedGrid.allLeaves().firstOrNull()
                updateStateAndPersist(
                    newRootPane = updatedGrid,
                    newDetachedWindows = updatedDetached,
                    newActiveLeafId = leaf?.id,
                    newActiveTab = leaf?.activeTab,
                    newDraggedTab = draggedTab,
                    newDraggedTabQuadrant = draggedTabQuadrant,
                    newHoveredLeafId = hoveredLeafId,
                )
            }
        }

        LaunchedEffect(treeRepository) {
            treeRepository.treeEvents.collect { event ->
                val (docId, rootId, newTitle) = when (event) {
                    is TreeChangeEvent.NodeMutated -> {
                        val dId = event.docId
                        val title = event.title
                        if (dId != null && title != null) {
                            Triple(dId, event.rootId, title)
                        } else null
                    }
                    is TreeChangeEvent.DocRefCreated -> {
                        Triple(event.docId, event.rootId, event.title)
                    }
                    else -> null
                } ?: return@collect

                val updatedGrid = rootPane.updateTabTitle(rootId, docId, newTitle)
                val updatedDetached = detachedWindows.map { win ->
                    val newWinPane = win.rootPane.updateTabTitle(rootId, docId, newTitle)
                    val newWinTitle = if (win.rootPane.allTabs().any { it.rootId == rootId && it.docId == docId }) newTitle else win.title
                    win.copy(rootPane = newWinPane, title = newWinTitle)
                }
                if (updatedGrid != rootPane || updatedDetached != detachedWindows) {
                    val leaf = activeLeafId?.let { updatedGrid.findLeaf(it) }
                        ?: updatedGrid.allLeaves().firstOrNull()
                    updateStateAndPersist(
                        newRootPane = updatedGrid,
                        newDetachedWindows = updatedDetached,
                        newActiveLeafId = leaf?.id,
                        newActiveTab = leaf?.activeTab,
                        newDraggedTab = draggedTab,
                        newDraggedTabQuadrant = draggedTabQuadrant,
                        newHoveredLeafId = hoveredLeafId,
                    )
                }
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                for (handle in sessionHandles.values) {
                    handle.close()
                }
                sessionHandles.clear()
            }
        }

        return EditorGridScreen.State(
            rootPane = rootPane,
            activeLeafId = activeLeafId,
            activeTab = activeTab,
            draggedTab = draggedTab,
            draggedTabQuadrant = draggedTabQuadrant,
            hoveredLeafId = hoveredLeafId,
            detachedWindows = detachedWindows,
            eventSink = { event ->
                when (event) {
                    is OpenTab -> {
                        val resolvedTitle = if (event.title == event.docId || event.title.isBlank()) {
                            resolveTitleFromTree(event.rootId, event.docId, event.title.ifBlank { event.docId })
                        } else {
                            event.title
                        }
                        val newTab = EditorTab(
                            id = "tab-${Random.nextLong().toString(16)}",
                            rootId = event.rootId,
                            docId = event.docId,
                            title = resolvedTitle,
                            isPreview = event.isPreview,
                            isPinned = event.isPinned,
                        )
                        val targetLeaf = event.leafId ?: activeLeafId ?: rootPane.allLeaves().firstOrNull()?.id
                        val updatedGrid = rootPane.openTab(newTab, targetLeaf)
                        val activeLeaf = updatedGrid.findLeafForDoc(event.rootId, event.docId)
                            ?: updatedGrid.findLeafContainingTab(newTab.id)
                            ?: updatedGrid.findLeaf(targetLeaf ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        val nextActiveTab = activeLeaf?.activeTab
                        if (nextActiveTab != null) {
                            lastAppliedScreenDoc = nextActiveTab.rootId to nextActiveTab.docId
                        }
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = nextActiveTab,
                        )
                    }
                    is CloseTab -> {
                        val updatedGrid = rootPane.closeTab(event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(activeLeafId ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        val nextActiveTab = activeLeaf?.activeTab
                        lastAppliedScreenDoc = nextActiveTab?.rootId to nextActiveTab?.docId
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = nextActiveTab,
                        )
                        if (nextActiveTab != null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                )
                            )
                        }
                    }
                    is SelectTab -> {
                        val updatedGrid = rootPane.selectTab(event.leafId, event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(event.leafId)
                        val nextActiveTab = activeLeaf?.activeTab
                        if (nextActiveTab != null) {
                            lastAppliedScreenDoc = nextActiveTab.rootId to nextActiveTab.docId
                        }
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = event.leafId,
                            newActiveTab = nextActiveTab,
                        )
                        if (nextActiveTab != null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                )
                            )
                        }
                    }
                    is FocusPane -> {
                        val targetLeaf = rootPane.findLeaf(event.leafId)
                        if (targetLeaf != null) {
                            val nextActiveTab = targetLeaf.activeTab
                            if (nextActiveTab != null) {
                                lastAppliedScreenDoc = nextActiveTab.rootId to nextActiveTab.docId
                            }
                            updateStateAndPersist(
                                newRootPane = rootPane,
                                newDetachedWindows = detachedWindows,
                                newActiveLeafId = targetLeaf.id,
                                newActiveTab = nextActiveTab,
                            )
                            if (nextActiveTab != null) {
                                navigator?.goTo(
                                    DocumentEditorScreen(
                                        rootId = nextActiveTab.rootId,
                                        docId = nextActiveTab.docId,
                                    )
                                )
                            }
                        }
                    }
                    is PinTab -> {
                        val updatedGrid = rootPane.pinTab(event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(activeLeafId ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = activeLeaf?.activeTab,
                        )
                    }
                    is UnpinTab -> {
                        val updatedGrid = rootPane.unpinTab(event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(activeLeafId ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = activeLeaf?.activeTab,
                        )
                    }
                    is SplitPane -> {
                        val targetLeaf = rootPane.findLeaf(event.leafId)
                        if (targetLeaf != null) {
                            val newLeaf = PaneNode.Leaf(
                                tabs = emptyList(),
                                activeTabId = null,
                            )
                            val updatedGrid = rootPane.splitLeaf(
                                targetLeafId = event.leafId,
                                orientation = event.orientation,
                                newLeaf = newLeaf,
                                positionFirst = false,
                            )
                            updateStateAndPersist(
                                newRootPane = updatedGrid,
                                newDetachedWindows = detachedWindows,
                                newActiveLeafId = activeLeafId,
                                newActiveTab = activeTab,
                            )
                        }
                    }
                    is SetSplitRatio -> {
                        val updatedGrid = rootPane.setSplitRatio(event.splitId, event.ratio)
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeafId,
                            newActiveTab = activeTab,
                        )
                    }
                    is StartTabDrag -> {
                        draggedTab = event.tab
                    }
                    is UpdateTabDrag -> {
                        hoveredLeafId = event.targetLeafId
                        draggedTabQuadrant = event.quadrant
                    }
                    is EndTabDrag -> {
                        val tab = draggedTab
                        if (tab != null && event.targetLeafId != null && event.quadrant != null) {
                            val updatedGrid = rootPane.dockTab(
                                sourceTabId = tab.id,
                                targetLeafId = event.targetLeafId,
                                quadrant = event.quadrant,
                            )
                            val activeLeaf = updatedGrid.findLeafContainingTab(tab.id)
                            updateStateAndPersist(
                                newRootPane = updatedGrid,
                                newDetachedWindows = detachedWindows,
                                newActiveLeafId = activeLeaf?.id,
                                newActiveTab = activeLeaf?.activeTab,
                                newDraggedTab = null,
                                newDraggedTabQuadrant = null,
                                newHoveredLeafId = null,
                            )
                        } else {
                            draggedTab = null
                            draggedTabQuadrant = null
                            hoveredLeafId = null
                        }
                    }
                    is TearOffTab -> {
                        val (updatedGrid, detachedWindow) = rootPane.tearOffTab(event.tabId, event.bounds)
                        if (detachedWindow != null) {
                            val newDetached = detachedWindows + detachedWindow
                            val activeLeaf = updatedGrid.allLeaves().firstOrNull()
                            updateStateAndPersist(
                                newRootPane = updatedGrid,
                                newDetachedWindows = newDetached,
                                newActiveLeafId = activeLeaf?.id,
                                newActiveTab = activeLeaf?.activeTab,
                            )
                        }
                    }
                    is CloseDetachedWindow -> {
                        val newDetached = detachedWindows.filter { it.windowId != event.windowId }
                        updateStateAndPersist(
                            newRootPane = rootPane,
                            newDetachedWindows = newDetached,
                            newActiveLeafId = activeLeafId,
                            newActiveTab = activeTab,
                        )
                    }
                    is DockDetachedWindow -> {
                        val window = detachedWindows.firstOrNull { it.windowId == event.windowId }
                        if (window != null) {
                            var grid = rootPane
                            for (tab in window.rootPane.allTabs()) {
                                grid = grid.dockTab(tab, event.targetLeafId, event.quadrant)
                            }
                            val newDetached = detachedWindows.filter { it.windowId != event.windowId }
                            val activeLeaf = grid.findLeaf(event.targetLeafId) ?: grid.allLeaves().firstOrNull()
                            updateStateAndPersist(
                                newRootPane = grid,
                                newDetachedWindows = newDetached,
                                newActiveLeafId = activeLeaf?.id,
                                newActiveTab = activeLeaf?.activeTab,
                            )
                        }
                    }
                    is RestoreGeometry -> {
                        val activeLeaf = event.geometry.rootPane.allLeaves().firstOrNull()
                        updateStateAndPersist(
                            newRootPane = event.geometry.rootPane,
                            newDetachedWindows = event.geometry.detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = activeLeaf?.activeTab,
                        )
                    }
                }
            }
        )
    }
}
