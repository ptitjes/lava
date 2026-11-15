package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometryStorage
import io.github.ptitjes.lava.core.workspace.allTabs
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
import io.github.ptitjes.lava.ui.screens.tree.WorkspaceTreeStateProducer
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain

@AssistedInject
public class EditorGridPresenter(
    private val documentStore: DocumentStore,
    private val storage: WorkspaceGeometryStorage,
    private val treeStore: TreeStore,
    private val treeProducer: WorkspaceTreeStateProducer,
    @Assisted private val screen: EditorGridScreen,
    @Assisted private val navigator: Navigator? = null,
) : Presenter<EditorGridScreen.State> {

    public constructor(
        documentStore: DocumentStore,
        storage: WorkspaceGeometryStorage,
        treeStore: TreeStore,
        screen: EditorGridScreen,
        navigator: Navigator? = null,
    ) : this(
        documentStore = documentStore,
        storage = storage,
        treeStore = treeStore,
        treeProducer = WorkspaceTreeStateProducer(treeStore),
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

        val initialTab =
            remember(screen.initialRootId, screen.initialDocId) {
                if (!screen.initialRootId.isNullOrBlank() && !screen.initialDocId.isNullOrBlank()) {
                    val initialTitle =
                        treeStore.peekDocumentTitle(
                            screen.initialRootId.toRootId(),
                            screen.initialDocId.toDocId(),
                        )
                    EditorTab(
                        id = "tab-init",
                        rootId = screen.initialRootId.toRootId(),
                        docId = screen.initialDocId.toDocId(),
                        title = initialTitle,
                        isPreview = false,
                    )
                } else null
            }

        val stateHolder = retain {
            EditorGridStateHolder(
                initialTab = initialTab,
                documentStore = documentStore,
                storage = storage,
                coroutineScope = scope,
                initialScreenDoc = screen.initialRootId to screen.initialDocId,
            )
        }

        val extraRootIds =
            remember(stateHolder.rootPane, stateHolder.detachedWindows, screen.initialRootId) {
                (stateHolder.rootPane.allTabs().map { it.rootId.value } +
                        stateHolder.detachedWindows.flatMap { w ->
                            w.rootPane.allTabs().map { it.rootId.value }
                        } +
                        listOfNotNull(screen.initialRootId))
                    .filter { it.isNotBlank() }
                    .toSet()
            }
        val treeState = treeProducer(extraRootIds)

        HydrateGeometryEffect(stateHolder, initialTab, treeState::resolveTitle)
        SyncScreenSelectionEffect(stateHolder, treeState::resolveTitle)
        SyncLiveDocumentTitlesEffect(
            stateHolder,
            treeState.treeNodesByRoot,
            treeState::resolveTitle,
        )
        ListenTreeEventsEffect(stateHolder)
        DisposeSessionHandlesEffect(stateHolder)

        return EditorGridScreen.State(
            rootPane = stateHolder.rootPane,
            activeLeafId = stateHolder.activeLeafId,
            activeTab = stateHolder.activeTab,
            tabDrag = stateHolder.tabDrag,
            detachedWindows = stateHolder.detachedWindows,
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
                        stateHolder.openTab(
                            rootId = event.rootId,
                            docId = event.docId,
                            title = resolvedTitle,
                            leafId = event.leafId,
                            isPreview = event.isPreview,
                            isPinned = event.isPinned,
                        )
                    }
                    is CloseTab -> {
                        val currentActiveTab = stateHolder.activeTab
                        val nextActiveTab = stateHolder.closeTab(event.tabId)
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
                    is SelectTab -> {
                        val nextActiveTab = stateHolder.selectTab(event.leafId, event.tabId)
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
                        val nextActiveTab = stateHolder.focusPane(event.leafId)
                        if (nextActiveTab != null) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is PinTab -> stateHolder.pinTab(event.tabId)
                    is UnpinTab -> stateHolder.unpinTab(event.tabId)
                    is SplitPane -> stateHolder.splitPane(event.leafId, event.orientation)
                    is SetSplitRatio -> stateHolder.setSplitRatio(event.splitId, event.ratio)
                    is StartTabDrag -> stateHolder.startTabDrag(event.tab)
                    is UpdateTabDrag ->
                        stateHolder.updateTabDrag(event.targetLeafId, event.quadrant)
                    is EndTabDrag -> {
                        val nextActiveTab =
                            stateHolder.endTabDrag(event.targetLeafId, event.quadrant)
                        if (
                            nextActiveTab != null &&
                                event.targetLeafId != null &&
                                event.quadrant != null
                        ) {
                            navigator?.goTo(
                                DocumentEditorScreen(
                                    rootId = nextActiveTab.rootId,
                                    docId = nextActiveTab.docId,
                                ),
                            )
                        }
                    }
                    is TearOffTab -> stateHolder.tearOffTab(event.tabId, event.bounds)
                    is CloseDetachedWindow -> stateHolder.closeDetachedWindow(event.windowId)
                    is DockDetachedWindow ->
                        stateHolder.dockDetachedWindow(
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

    @Composable
    private fun SyncLiveDocumentTitlesEffect(
        stateHolder: EditorGridStateHolder,
        treeNodesByRoot: Map<String, List<TreeNodeItemState>>,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        LaunchedEffect(treeNodesByRoot) {
            stateHolder.updateTabTitles(resolveTitle)
        }
    }

    @Composable
    private fun ListenTreeEventsEffect(
        stateHolder: EditorGridStateHolder,
    ) {
        LaunchedEffect(treeStore) {
            treeStore.treeEvents.collect { event ->
                when (event) {
                    is TreeChangeEvent.NodeMutated -> {
                        val dId = event.docId
                        val title = event.title
                        if (dId != null && title != null) {
                            stateHolder.updateSingleDocTitle(event.rootId.value, dId.value, title)
                        }
                    }
                    is TreeChangeEvent.DocRefCreated -> {
                        stateHolder.updateSingleDocTitle(
                            event.rootId.value,
                            event.docId.value,
                            event.title,
                        )
                    }
                    is TreeChangeEvent.NodeDeleted -> {
                        val dId = event.docId
                        if (dId != null) {
                            stateHolder.closeTabsForDoc(event.rootId.value, dId.value)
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
