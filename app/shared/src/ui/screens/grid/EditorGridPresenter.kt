package io.github.ptitjes.lava.ui.screens.grid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitContext
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.circuit.DetachedWindow
import io.github.ptitjes.lava.core.circuit.DockQuadrant
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.PaneNode
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometry
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometryStorage
import io.github.ptitjes.lava.core.circuit.allLeaves
import io.github.ptitjes.lava.core.circuit.allTabs
import io.github.ptitjes.lava.core.circuit.closeTab
import io.github.ptitjes.lava.core.circuit.dockTab
import io.github.ptitjes.lava.core.circuit.findLeaf
import io.github.ptitjes.lava.core.circuit.findLeafContainingTab
import io.github.ptitjes.lava.core.circuit.findLeafForDoc
import io.github.ptitjes.lava.core.circuit.openTab
import io.github.ptitjes.lava.core.circuit.pinTab
import io.github.ptitjes.lava.core.circuit.selectTab
import io.github.ptitjes.lava.core.circuit.setSplitRatio
import io.github.ptitjes.lava.core.circuit.splitLeaf
import io.github.ptitjes.lava.core.circuit.tearOffTab
import io.github.ptitjes.lava.core.circuit.unpinTab
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.*
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch
import kotlin.random.Random

@AssistedInject
public class EditorGridPresenter(
    private val sessionManager: DocumentSessionManager,
    private val storage: WorkspaceGeometryStorage,
    @Assisted private val screen: EditorGridScreen,
) : Presenter<EditorGridScreen.State> {

    @CircuitInject(EditorGridScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: EditorGridScreen,
        ): EditorGridPresenter
    }

    @ContributesIntoSet(AppScope::class)
    @Inject
    public class CircuitPresenterFactory(
        private val factory: Factory,
    ) : Presenter.Factory {
        override fun create(
            screen: Screen,
            navigator: Navigator,
            context: CircuitContext,
        ): Presenter<*>? = when (screen) {
            is EditorGridScreen -> factory.create(screen)
            else -> null
        }
    }

    @Composable
    override fun present(): EditorGridScreen.State {
        val scope = rememberStableCoroutineScope()
        val sessionHandles = retain { mutableMapOf<String, DocumentSessionHandle>() }

        val initialTab = if (screen.initialRootId != null && screen.initialDocId != null) {
            EditorTab(
                id = "tab-init",
                rootId = screen.initialRootId,
                docId = screen.initialDocId,
                title = screen.initialDocId,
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

        fun extractAllDocKeys(currentRoot: PaneNode, currentDetached: List<DetachedWindow>): Set<Pair<String, String>> {
            val mainTabs = currentRoot.allTabs()
            val detachedTabs = currentDetached.flatMap { it.rootPane.allTabs() }
            return (mainTabs + detachedTabs).map { it.rootId to it.docId }.toSet()
        }

        suspend fun syncSessionHandles(currentRoot: PaneNode, currentDetached: List<DetachedWindow>) {
            val allDocKeys = extractAllDocKeys(currentRoot, currentDetached)
            for ((rootId, docId) in allDocKeys) {
                val key = "$rootId:$docId"
                if (!sessionHandles.containsKey(key)) {
                    val handle = sessionManager.acquireSession(rootId, docId)
                    sessionHandles[key] = handle
                }
            }
            val currentKeys = allDocKeys.map { "${it.first}:${it.second}" }.toSet()
            val toRemove = sessionHandles.keys.filter { it !in currentKeys }
            for (key in toRemove) {
                sessionHandles.remove(key)?.close()
            }
        }

        LaunchedEffect(Unit) {
            val saved = storage.loadGeometry()
            if (saved != null) {
                rootPane = saved.rootPane
                detachedWindows = saved.detachedWindows
                val leaf = saved.rootPane.allLeaves().firstOrNull()
                activeLeafId = leaf?.id
                activeTab = leaf?.activeTab
                syncSessionHandles(saved.rootPane, saved.detachedWindows)
            } else if (initialTab != null) {
                syncSessionHandles(initialLeaf, emptyList())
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

            scope.launch {
                syncSessionHandles(newRootPane, newDetachedWindows)
                storage.saveGeometry(
                    WorkspaceGeometry(
                        rootPane = newRootPane,
                        detachedWindows = newDetachedWindows,
                    )
                )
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
                        val newTab = EditorTab(
                            id = "tab-${Random.nextLong().toString(16)}",
                            rootId = event.rootId,
                            docId = event.docId,
                            title = event.title,
                            isPreview = event.isPreview,
                            isPinned = event.isPinned,
                        )
                        val targetLeaf = event.leafId ?: activeLeafId ?: rootPane.allLeaves().firstOrNull()?.id
                        val updatedGrid = rootPane.openTab(newTab, targetLeaf)
                        val activeLeaf = updatedGrid.findLeafForDoc(event.rootId, event.docId)
                            ?: updatedGrid.findLeafContainingTab(newTab.id)
                            ?: updatedGrid.findLeaf(targetLeaf ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = activeLeaf?.activeTab,
                        )
                    }
                    is CloseTab -> {
                        val updatedGrid = rootPane.closeTab(event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(activeLeafId ?: "")
                            ?: updatedGrid.allLeaves().firstOrNull()
                        updateStateAndPersist(
                            newRootPane = updatedGrid,
                            newDetachedWindows = detachedWindows,
                            newActiveLeafId = activeLeaf?.id,
                            newActiveTab = activeLeaf?.activeTab,
                        )
                    }
                    is SelectTab -> {
                        val updatedGrid = rootPane.selectTab(event.leafId, event.tabId)
                        val activeLeaf = updatedGrid.findLeaf(event.leafId)
                        rootPane = updatedGrid
                        activeLeafId = event.leafId
                        activeTab = activeLeaf?.activeTab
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
