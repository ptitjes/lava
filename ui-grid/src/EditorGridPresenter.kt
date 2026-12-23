@file:Suppress("LongMethod", "CyclomaticComplexMethod", "TooManyFunctions", "LongParameterList")

package io.github.ptitjes.lava.ui.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.rememberRetained
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.TreeChangeEvent
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseAllTabs
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseDetachedWindow
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseOtherTabs
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.DockDetachedWindow
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.EndTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.FocusPane
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.OpenTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.PinTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.RestoreGeometry
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SelectTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SetSplitRatio
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SplitPane
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.StartTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.TearOffTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.UnpinTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.UpdateTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.WorkbenchTreeStateProducer
import io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.contracts.findLeaf

@AssistedInject
public class EditorGridPresenter(
    private val documentStore: DocumentStore,
    private val storage: WorkbenchGeometryStorage,
    private val treeStore: TreeStore,
    private val treeProducer: WorkbenchTreeStateProducer,
    private val coordinator: WorkbenchWindowCoordinator,
    @Assisted private val screen: EditorGridScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<EditorGridScreen.State> {

    public constructor(
        documentStore: DocumentStore,
        storage: WorkbenchGeometryStorage,
        treeStore: TreeStore,
        screen: EditorGridScreen,
        navigator: Navigator? = null,
        coordinator: WorkbenchWindowCoordinator = InMemoryWorkbenchWindowCoordinator(storage),
    ) : this(
        documentStore = documentStore,
        storage = storage,
        treeStore = treeStore,
        treeProducer =
            object : WorkbenchTreeStateProducer {
                @Composable
                override fun produce(extraRootIds: Set<String>): WorkbenchTreeStateProducer.State {
                    return WorkbenchTreeStateProducer.State(
                        titleResolver = { rootId, docId, fallback ->
                            treeStore.peekDocumentTitle(rootId.toRootId(), docId.toDocId())
                        },
                    )
                }
            },
        coordinator = coordinator,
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
        val scope = rememberCoroutineScope()
        val coordinator = rememberRetained { coordinator }

        val initRootId = screen.initialRootId
        val initDocId = screen.initialDocId
        val initialTab =
            remember(initRootId, initDocId) {
                if (!initRootId.isNullOrBlank() && !initDocId.isNullOrBlank()) {
                    val initialTitle =
                        treeStore.peekDocumentTitle(
                            initRootId.toRootId(),
                            initDocId.toDocId(),
                        )
                    EditorTab(
                        id = "tab-init",
                        rootId = initRootId.toRootId(),
                        docId = initDocId.toDocId(),
                        title = initialTitle,
                        isPreview = false,
                    )
                } else null
            }

        val stateHolder = rememberRetained {
            EditorGridStateHolder(
                initialTab = initialTab,
                documentStore = documentStore,
                storage = storage,
                coroutineScope = scope,
                initialScreenDoc = screen.initialRootId to screen.initialDocId,
            )
        }

        val screenInitialRootId = screen.initialRootId
        val extraRootIds =
            remember(stateHolder.rootPane, stateHolder.detachedWindows, screenInitialRootId) {
                (stateHolder.rootPane.allTabs().map { it.rootId.value } +
                        stateHolder.detachedWindows.flatMap { w ->
                            w.rootPane.allTabs().map { it.rootId.value }
                        } +
                        listOfNotNull(screenInitialRootId))
                    .filter { it.isNotBlank() }
                    .toSet()
            }
        val treeState = treeProducer(extraRootIds)

        var isRestored by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            coordinator.restoreGeometry()
            if (initialTab != null && coordinator.geometry.value.rootPane.allTabs().isEmpty()) {
                coordinator.openTab(
                    rootId = initialTab.rootId,
                    docId = initialTab.docId,
                    title = initialTab.title,
                    isPreview = initialTab.isPreview,
                    docTypeId =
                        initialTab.docTypeId
                            ?: resolveDocTypeId(
                                treeState.treeNodesByRoot,
                                initialTab.rootId.value,
                                initialTab.docId.value,
                            ),
                )
            }
            isRestored = true
        }
        LaunchedEffect(isRestored, screen.initialRootId, screen.initialDocId) {
            if (!isRestored) return@LaunchedEffect
            val targetRootId = screen.initialRootId
            val targetDocId = screen.initialDocId
            if (!targetRootId.isNullOrBlank() && !targetDocId.isNullOrBlank()) {
                val title = treeState.resolveTitle(targetRootId, targetDocId, targetDocId)
                val docTypeId =
                    resolveDocTypeId(treeState.treeNodesByRoot, targetRootId, targetDocId)
                coordinator.openTab(
                    rootId = targetRootId.toRootId(),
                    docId = targetDocId.toDocId(),
                    title = title,
                    isPreview = false,
                    docTypeId = docTypeId,
                )
            }
        }
        SyncLiveDocumentTitlesEffect(
            stateHolder = stateHolder,
            coordinator = coordinator,
            treeNodesByRoot = treeState.treeNodesByRoot,
            resolveTitle = treeState::resolveTitle,
        )
        ListenTreeEventsEffect(coordinator)
        DisposeSessionHandlesEffect(stateHolder)

        val coordinatorGeometry by coordinator.geometry.collectAsState()
        var tabDrag by remember { mutableStateOf<EditorGridScreen.TabDragState?>(null) }

        val activeTab =
            remember(coordinatorGeometry) {
                coordinatorGeometry.activeLeafId?.let {
                    coordinatorGeometry.rootPane.findLeaf(it)?.activeTab
                } ?: coordinatorGeometry.rootPane.allLeaves().firstOrNull()?.activeTab
            }

        return EditorGridScreen.State(
            rootPane = coordinatorGeometry.rootPane,
            activeLeafId = coordinatorGeometry.activeLeafId,
            activeTab = activeTab,
            detachedWindows = coordinatorGeometry.detachedWindows,
            tabDrag = tabDrag,
            eventSink = { event ->
                when (event) {
                    is OpenTab -> {
                        val resolvedTitle =
                            if (event.title == event.docId || event.title.isBlank()) {
                                treeState.resolveTitle(
                                    event.rootId,
                                    event.docId,
                                    event.title.ifBlank { event.docId },
                                )
                            } else {
                                event.title
                            }
                        coordinator.openTab(
                            rootId = event.rootId.toRootId(),
                            docId = event.docId.toDocId(),
                            title = resolvedTitle,
                            isPreview = event.isPreview,
                            isPinned = event.isPinned,
                            targetLeafId = event.leafId,
                            docTypeId =
                                event.docTypeId
                                    ?: resolveDocTypeId(
                                        treeState.treeNodesByRoot,
                                        event.rootId,
                                        event.docId,
                                    ),
                        )
                    }
                    is CloseTab -> {
                        val currentActiveTab = activeTab
                        coordinator.closeTab(event.tabId)
                        val nextActiveTab =
                            coordinator.geometry.value.activeLeafId?.let {
                                coordinator.geometry.value.rootPane.findLeaf(it)?.activeTab
                            }
                                ?: coordinator.geometry.value.rootPane
                                    .allLeaves()
                                    .firstOrNull()
                                    ?.activeTab
                        if (nextActiveTab == null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = RootId(""),
                                    docId = DocId(""),
                                ),
                            )
                        } else if (currentActiveTab?.id == event.tabId) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is CloseOtherTabs -> {
                        val currentActiveTab = activeTab
                        coordinator.closeOtherTabs(event.keepTabId)
                        val nextActiveTab =
                            coordinator.geometry.value.activeLeafId?.let {
                                coordinator.geometry.value.rootPane.findLeaf(it)?.activeTab
                            }
                                ?: coordinator.geometry.value.rootPane
                                    .allLeaves()
                                    .firstOrNull()
                                    ?.activeTab
                        if (nextActiveTab == null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = RootId(""),
                                    docId = DocId(""),
                                ),
                            )
                        } else if (currentActiveTab?.id != nextActiveTab.id) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is CloseAllTabs -> {
                        coordinator.closeAllTabs()
                        navigator?.goTo(
                            DocumentEditorScreen(
                                rootId = RootId(""),
                                docId = DocId(""),
                            ),
                        )
                    }
                    is SelectTab -> {
                        coordinator.selectTab(event.tabId, event.leafId)
                        val nextActiveTab =
                            coordinator.geometry.value.rootPane.findLeaf(event.leafId)?.activeTab
                        if (nextActiveTab != null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is FocusPane -> {
                        coordinator.focusPane(event.leafId)
                        val nextActiveTab =
                            coordinator.geometry.value.rootPane.findLeaf(event.leafId)?.activeTab
                        if (nextActiveTab != null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is PinTab -> coordinator.pinTab(event.tabId)
                    is UnpinTab -> coordinator.unpinTab(event.tabId)
                    is SplitPane -> coordinator.splitPane(event.leafId, event.orientation)
                    is SetSplitRatio -> coordinator.setSplitRatio(event.splitId, event.ratio)
                    is StartTabDrag -> tabDrag = EditorGridScreen.TabDragState(tab = event.tab)
                    is UpdateTabDrag ->
                        tabDrag =
                            tabDrag?.copy(
                                hoveredLeafId = event.targetLeafId,
                                quadrant = event.quadrant,
                            )
                    is EndTabDrag -> {
                        val currentDrag = tabDrag
                        tabDrag = null
                        val targetLeafId = event.targetLeafId
                        val quadrant = event.quadrant
                        if (currentDrag != null && targetLeafId != null && quadrant != null) {
                            coordinator.dockTab(
                                tabId = currentDrag.tab.id,
                                targetLeafId = targetLeafId,
                                quadrant = quadrant,
                            )
                            val nextActiveTab =
                                coordinator.geometry.value.rootPane
                                    .findLeaf(targetLeafId)
                                    ?.activeTab
                            if (nextActiveTab != null) {
                                navigator?.goTo(
                                    DocumentEditorScreen(
                                        rootId = nextActiveTab.rootId,
                                        docId = nextActiveTab.docId,
                                    ),
                                )
                            }
                        }
                    }
                    is TearOffTab -> coordinator.tearOffTab(event.tabId, event.bounds)
                    is CloseDetachedWindow -> coordinator.closeDetachedWindow(event.windowId)
                    is DockDetachedWindow ->
                        coordinator.dockDetachedWindow(
                            event.windowId,
                            event.targetLeafId,
                            event.quadrant,
                        )
                    is RestoreGeometry -> stateHolder.restoreGeometry(event.geometry)
                }
            },
        )
    }

    @Composable
    private fun HydrateGeometryEffect(
        stateHolder: EditorGridStateHolder,
        initialTab: EditorTab?,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        LaunchedEffect(Unit) {
            val saved = storage.loadGeometry()
            if (saved != null) {
                stateHolder.hydrateSavedGeometry(
                    saved = saved,
                    initialRootId = screen.initialRootId,
                    initialDocId = screen.initialDocId,
                    resolveTitle = resolveTitle,
                )
            } else if (initialTab != null) {
                stateHolder.hydrateInitialTab(
                    initialTab = initialTab,
                    resolveTitle = resolveTitle,
                )
            }
            stateHolder.markLoaded()
        }
    }

    @Composable
    private fun SyncScreenSelectionEffect(
        stateHolder: EditorGridStateHolder,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        LaunchedEffect(screen.initialRootId, screen.initialDocId) {
            val targetRootId = screen.initialRootId
            val targetDocId = screen.initialDocId
            val nextScreenDoc = targetRootId to targetDocId
            if (
                nextScreenDoc == stateHolder.lastSeenScreenProps &&
                    nextScreenDoc == stateHolder.lastAppliedScreenDoc
            )
                return@LaunchedEffect
            if (!stateHolder.isLoaded && nextScreenDoc == stateHolder.lastSeenScreenProps)
                return@LaunchedEffect
            stateHolder.updateLastSeenScreenProps(nextScreenDoc)
            if (nextScreenDoc == stateHolder.lastAppliedScreenDoc) return@LaunchedEffect
            stateHolder.updateLastAppliedScreenDoc(nextScreenDoc)

            if (!targetRootId.isNullOrBlank() && !targetDocId.isNullOrBlank()) {
                val title = resolveTitle(targetRootId, targetDocId, targetDocId)
                stateHolder.applyDocumentSelection(
                    targetRootId = targetRootId,
                    targetDocId = targetDocId,
                    resolvedTitle = title,
                )
            }
        }
    }

    private fun resolveDocTypeId(
        treeNodesByRoot: Map<String, List<TreeNodeItemState>>,
        rootId: String,
        docId: String,
    ): String? {
        return treeNodesByRoot[rootId]?.firstNotNullOfOrNull { node ->
            when (node) {
                is TreeNodeItemState.DocRef ->
                    if (node.docId.value == docId) node.docTypeId.value else null
                is TreeNodeItemState.DocAlias ->
                    if (node.docId.value == docId) node.docTypeId.value else null
                else -> null
            }
        } ?: treeStore.peekDocumentTypeId(rootId.toRootId(), docId.toDocId())?.value
    }

    @Composable
    private fun SyncLiveDocumentTitlesEffect(
        stateHolder: EditorGridStateHolder,
        coordinator: WorkbenchWindowCoordinator,
        treeNodesByRoot: Map<String, List<TreeNodeItemState>>,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        LaunchedEffect(treeNodesByRoot) {
            stateHolder.updateTabTitles(resolveTitle)
            stateHolder.updateTabDocTypeIds { rootId, docId ->
                resolveDocTypeId(treeNodesByRoot, rootId, docId)
            }
            val currentGeometry = coordinator.geometry.value
            val allTabs =
                currentGeometry.rootPane.allTabs() +
                    currentGeometry.detachedWindows.flatMap { it.rootPane.allTabs() }
            for (tab in allTabs) {
                val resolved = resolveTitle(tab.rootId.value, tab.docId.value, tab.title)
                if (resolved.isNotBlank() && resolved != tab.title) {
                    coordinator.updateSingleDocTitle(tab.rootId, tab.docId, resolved)
                }
                val resolvedDocTypeId =
                    resolveDocTypeId(treeNodesByRoot, tab.rootId.value, tab.docId.value)
                if (resolvedDocTypeId != null && resolvedDocTypeId != tab.docTypeId) {
                    coordinator.updateSingleDocTypeId(tab.rootId, tab.docId, resolvedDocTypeId)
                }
            }
        }
    }

    @Composable
    private fun ListenTreeEventsEffect(
        coordinator: WorkbenchWindowCoordinator,
    ) {
        LaunchedEffect(treeStore) {
            treeStore.treeEvents.collect { event ->
                when (event) {
                    is TreeChangeEvent.NodeMutated -> {
                        val dId = event.docId
                        val title = event.title
                        if (dId != null && title != null) {
                            coordinator.updateSingleDocTitle(event.rootId, dId, title)
                        }
                    }
                    is TreeChangeEvent.DocRefCreated -> {
                        coordinator.updateSingleDocTitle(
                            event.rootId,
                            event.docId,
                            event.title,
                        )
                    }
                    is TreeChangeEvent.NodeDeleted -> {
                        val dId = event.docId
                        if (dId != null) {
                            coordinator.closeTabsForDoc(event.rootId, dId)
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    @Composable
    private fun DisposeSessionHandlesEffect(stateHolder: EditorGridStateHolder) {
        DisposableEffect(Unit) {
            onDispose {
                stateHolder.releaseAllSessions()
            }
        }
    }
}
