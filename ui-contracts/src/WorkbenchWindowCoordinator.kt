@file:Suppress("TooManyFunctions", "EmptyFunctionBlock")

package io.github.ptitjes.lava.ui.contracts

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.ThemeMode
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * App-scoped coordinator owning [WorkbenchGeometry], persistence, detached window lifecycle,
 * [ThemeMode], deep-link queuing, and multi-window document lease retention.
 */
public interface WorkbenchWindowCoordinator : AutoCloseable {
    public val geometry: StateFlow<WorkbenchGeometry>
    public val pendingDeepLinks: StateFlow<List<String>>

    public suspend fun restoreGeometry()

    public fun setThemeMode(themeMode: ThemeMode)

    public fun updateMainWindowBounds(bounds: WindowBounds)

    public fun updateDetachedWindowBounds(windowId: String, bounds: WindowBounds)

    public fun enqueueDeepLink(uri: String)

    public fun consumeDeepLink(uri: String)

    public fun openTab(
        rootId: RootId,
        docId: DocId,
        title: String,
        isPreview: Boolean = false,
        isPinned: Boolean = false,
        targetLeafId: String? = null,
        windowId: String? = null,
        docTypeId: String? = null,
    )

    public fun closeTab(tabId: String, windowId: String? = null)

    public fun closeOtherTabs(keepTabId: String, windowId: String? = null)

    public fun closeAllTabs(windowId: String? = null)

    public fun selectTab(tabId: String, leafId: String, windowId: String? = null)

    public fun pinTab(tabId: String, windowId: String? = null)

    public fun unpinTab(tabId: String, windowId: String? = null)

    public fun updateSingleDocTitle(rootId: RootId, docId: DocId, newTitle: String)

    public fun updateSingleDocTypeId(rootId: RootId, docId: DocId, docTypeId: String) {}

    public fun closeTabsForDoc(rootId: RootId, docId: DocId)

    public fun splitPane(
        leafId: String,
        orientation: SplitOrientation,
        windowId: String? = null,
    )

    public fun setSplitRatio(splitId: String, ratio: Float, windowId: String? = null)

    public fun focusPane(leafId: String, windowId: String? = null)

    public fun dockTab(
        tabId: String,
        targetLeafId: String,
        quadrant: DockQuadrant,
        windowId: String? = null,
    )

    public fun tearOffTab(
        tabId: String,
        bounds: WindowBounds = WindowBounds(x = 160, y = 160, width = 640, height = 480),
    ): DetachedWindow?

    public fun closeDetachedWindow(windowId: String)

    public fun dockDetachedWindow(
        windowId: String,
        targetLeafId: String,
        quadrant: DockQuadrant = DockQuadrant.CENTER,
    )

    public suspend fun flush() {}

    override fun close() {}
}

/**
 * In-memory implementation of [WorkbenchWindowCoordinator] for testing and preview environments.
 */
public class InMemoryWorkbenchWindowCoordinator(
    private val storage: WorkbenchGeometryStorage = InMemoryWorkbenchGeometryStorage(),
    initialGeometry: WorkbenchGeometry? = null,
) : WorkbenchWindowCoordinator {
    private val initialLeaf = PaneNode.Leaf(id = "leaf-main")
    private val _geometry =
        MutableStateFlow(
            initialGeometry
                ?: WorkbenchGeometry(
                    rootPane = initialLeaf,
                    activeLeafId = initialLeaf.id,
                ),
        )
    override val geometry: StateFlow<WorkbenchGeometry> = _geometry.asStateFlow()

    private val _pendingDeepLinks = MutableStateFlow<List<String>>(emptyList())
    override val pendingDeepLinks: StateFlow<List<String>> = _pendingDeepLinks.asStateFlow()

    override suspend fun restoreGeometry() {
        val loaded = storage.loadGeometry() ?: return
        _geometry.value = loaded
    }

    override fun setThemeMode(themeMode: ThemeMode) {
        updateGeometry { it.copy(themeMode = themeMode) }
    }

    override fun updateMainWindowBounds(bounds: WindowBounds) {
        updateGeometry { it.copy(mainWindowBounds = bounds) }
    }

    override fun updateDetachedWindowBounds(windowId: String, bounds: WindowBounds) {
        updateGeometry { current ->
            current.copy(
                detachedWindows =
                    current.detachedWindows.map { window ->
                        if (window.id == windowId) window.copy(bounds = bounds) else window
                    },
            )
        }
    }

    override fun enqueueDeepLink(uri: String) {
        if (uri.isBlank()) return
        _pendingDeepLinks.update { it + uri }
    }

    override fun consumeDeepLink(uri: String) {
        _pendingDeepLinks.update { list -> list.filterNot { it == uri } }
    }

    override fun openTab(
        rootId: RootId,
        docId: DocId,
        title: String,
        isPreview: Boolean,
        isPinned: Boolean,
        targetLeafId: String?,
        windowId: String?,
        docTypeId: String?,
    ) {
        val tab =
            EditorTab(
                id = "tab-${docId.value}-${Random.nextInt(10000)}",
                rootId = rootId,
                docId = docId,
                title = title,
                isPinned = isPinned,
                isPreview = isPreview,
                docTypeId = docTypeId,
            )
        updatePaneTree(windowId) { pane, activeLeafId ->
            val leafId = targetLeafId ?: activeLeafId ?: pane.allLeaves().firstOrNull()?.id
            val nextPane = pane.openTab(tab, leafId)
            val resolvedLeaf = leafId ?: nextPane.allLeaves().firstOrNull()?.id
            nextPane to resolvedLeaf
        }
    }

    override fun closeTab(tabId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, activeLeafId ->
            val nextPane = pane.closeTab(tabId).pruneEmptyLeaves()
            val nextLeafId =
                if (activeLeafId != null && nextPane.findLeaf(activeLeafId) != null) {
                    activeLeafId
                } else {
                    nextPane.allLeaves().firstOrNull()?.id
                }
            nextPane to nextLeafId
        }
    }

    override fun closeOtherTabs(keepTabId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, _ ->
            val nextPane = pane.closeOtherTabs(keepTabId).pruneEmptyLeaves()
            val nextLeafId =
                nextPane.findLeafContainingTab(keepTabId)?.id
                    ?: nextPane.allLeaves().firstOrNull()?.id
            nextPane to nextLeafId
        }
    }

    override fun closeAllTabs(windowId: String?) {
        if (windowId == null) {
            updateGeometry { current ->
                val nextRoot = current.rootPane.closeAllTabs().pruneEmptyLeaves()
                val nextLeafId = nextRoot.allLeaves().firstOrNull()?.id
                current.copy(
                    rootPane = nextRoot,
                    activeLeafId = nextLeafId,
                    activeTabId = null,
                    detachedWindows = emptyList(),
                )
            }
        } else {
            updatePaneTree(windowId) { pane, _ ->
                val nextPane = pane.closeAllTabs().pruneEmptyLeaves()
                val nextLeafId = nextPane.allLeaves().firstOrNull()?.id
                nextPane to nextLeafId
            }
        }
    }

    override fun selectTab(tabId: String, leafId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, _ ->
            pane.selectTab(leafId = leafId, tabId = tabId) to leafId
        }
    }

    override fun pinTab(tabId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, activeLeafId ->
            pane.pinTab(tabId) to activeLeafId
        }
    }

    override fun unpinTab(tabId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, activeLeafId ->
            pane.unpinTab(tabId) to activeLeafId
        }
    }

    override fun updateSingleDocTitle(rootId: RootId, docId: DocId, newTitle: String) {
        updateGeometry { current ->
            val updatedRoot = current.rootPane.updateTabTitle(rootId, docId, newTitle)
            val updatedDetached =
                current.detachedWindows.map { win ->
                    win.copy(rootPane = win.rootPane.updateTabTitle(rootId, docId, newTitle))
                }
            current.copy(rootPane = updatedRoot, detachedWindows = updatedDetached)
        }
    }

    override fun updateSingleDocTypeId(rootId: RootId, docId: DocId, docTypeId: String) {
        updateGeometry { current ->
            val updatedRoot = current.rootPane.updateTabDocTypeId(rootId, docId, docTypeId)
            val updatedDetached =
                current.detachedWindows.map { win ->
                    win.copy(rootPane = win.rootPane.updateTabDocTypeId(rootId, docId, docTypeId))
                }
            current.copy(rootPane = updatedRoot, detachedWindows = updatedDetached)
        }
    }

    override fun closeTabsForDoc(rootId: RootId, docId: DocId) {
        updateGeometry { current ->
            val matchingRootTabs =
                current.rootPane.allTabs().filter { it.rootId == rootId && it.docId == docId }
            var nextRoot = current.rootPane
            for (tab in matchingRootTabs) {
                nextRoot = nextRoot.closeTab(tab.id).pruneEmptyLeaves()
            }
            val currentActiveLeaf = current.activeLeafId
            val nextLeafId =
                if (currentActiveLeaf != null && nextRoot.findLeaf(currentActiveLeaf) != null) {
                    currentActiveLeaf
                } else {
                    nextRoot.allLeaves().firstOrNull()?.id
                }
            val nextDetached =
                current.detachedWindows.mapNotNull { win ->
                    val matchingWinTabs =
                        win.rootPane.allTabs().filter { it.rootId == rootId && it.docId == docId }
                    var nextWinPane = win.rootPane
                    for (tab in matchingWinTabs) {
                        nextWinPane = nextWinPane.closeTab(tab.id).pruneEmptyLeaves()
                    }
                    if (nextWinPane.allTabs().isEmpty()) {
                        null
                    } else {
                        win.copy(rootPane = nextWinPane)
                    }
                }
            current.copy(
                rootPane = nextRoot,
                activeLeafId = nextLeafId,
                detachedWindows = nextDetached,
            )
        }
    }

    override fun splitPane(
        leafId: String,
        orientation: SplitOrientation,
        windowId: String?,
    ) {
        updatePaneTree(windowId) { pane, _ ->
            pane.splitLeaf(leafId, orientation, newLeaf = PaneNode.Leaf()) to leafId
        }
    }

    override fun setSplitRatio(splitId: String, ratio: Float, windowId: String?) {
        updatePaneTree(windowId) { pane, activeLeafId ->
            pane.setSplitRatio(splitId, ratio) to activeLeafId
        }
    }

    override fun focusPane(leafId: String, windowId: String?) {
        updatePaneTree(windowId) { pane, _ ->
            pane to leafId
        }
    }

    override fun dockTab(
        tabId: String,
        targetLeafId: String,
        quadrant: DockQuadrant,
        windowId: String?,
    ) {
        updatePaneTree(windowId) { pane, _ ->
            val tab =
                pane.allTabs().firstOrNull { it.id == tabId }
                    ?: return@updatePaneTree pane to targetLeafId
            val nextPane = pane.dockTab(tab, targetLeafId, quadrant).pruneEmptyLeaves()
            val resolvedLeaf =
                nextPane.findLeafContainingTab(tab.id)?.id ?: nextPane.allLeaves().firstOrNull()?.id
            nextPane to resolvedLeaf
        }
    }

    override fun tearOffTab(
        tabId: String,
        bounds: WindowBounds,
    ): DetachedWindow? {
        var createdWindow: DetachedWindow? = null
        updateGeometry { current ->
            val tab =
                current.rootPane.allTabs().firstOrNull { it.id == tabId }
                    ?: return@updateGeometry current
            val nextRoot = current.rootPane.closeTab(tabId).pruneEmptyLeaves()
            val detached =
                DetachedWindow(
                    bounds = bounds,
                    rootPane = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id),
                    title = tab.title,
                )
            createdWindow = detached
            val currentActiveLeaf = current.activeLeafId
            val nextActiveLeaf =
                if (currentActiveLeaf != null && nextRoot.findLeaf(currentActiveLeaf) != null) {
                    currentActiveLeaf
                } else {
                    nextRoot.allLeaves().firstOrNull()?.id
                }
            val nextActiveTab =
                nextActiveLeaf?.let { nextRoot.findLeaf(it)?.activeTab?.id }
                    ?: nextRoot.allLeaves().firstOrNull()?.activeTab?.id
            current.copy(
                rootPane = nextRoot,
                activeLeafId = nextActiveLeaf,
                activeTabId = nextActiveTab,
                detachedWindows = current.detachedWindows + detached,
            )
        }
        return createdWindow
    }

    override fun closeDetachedWindow(windowId: String) {
        updateGeometry { current ->
            current.copy(
                detachedWindows = current.detachedWindows.filterNot { it.id == windowId },
            )
        }
    }

    override fun dockDetachedWindow(
        windowId: String,
        targetLeafId: String,
        quadrant: DockQuadrant,
    ) {
        updateGeometry { current ->
            val window =
                current.detachedWindows.firstOrNull { it.id == windowId }
                    ?: return@updateGeometry current
            var nextRoot = current.rootPane
            val tabs = window.rootPane.allTabs()
            for (tab in tabs) {
                nextRoot = nextRoot.dockTab(tab, targetLeafId, quadrant)
            }
            nextRoot = nextRoot.pruneEmptyLeaves()
            val resolvedLeaf =
                tabs.lastOrNull()?.let { nextRoot.findLeafContainingTab(it.id)?.id }
                    ?: nextRoot.allLeaves().firstOrNull()?.id
            val resolvedTab = resolvedLeaf?.let { nextRoot.findLeaf(it)?.activeTab?.id }
            current.copy(
                rootPane = nextRoot,
                activeLeafId = resolvedLeaf,
                activeTabId = resolvedTab,
                detachedWindows = current.detachedWindows.filterNot { it.id == windowId },
            )
        }
    }

    private inline fun updatePaneTree(
        windowId: String?,
        crossinline transform: (PaneNode, String?) -> Pair<PaneNode, String?>,
    ) {
        updateGeometry { current ->
            if (windowId == null) {
                val (nextRoot, nextLeaf) = transform(current.rootPane, current.activeLeafId)
                val nextActiveTab = nextLeaf?.let { nextRoot.findLeaf(it)?.activeTab?.id }
                current.copy(
                    rootPane = nextRoot,
                    activeLeafId = nextLeaf,
                    activeTabId = nextActiveTab,
                )
            } else {
                val updatedWindows =
                    current.detachedWindows.map { window ->
                        if (window.id == windowId) {
                            val (nextRoot, _) = transform(window.rootPane, null)
                            val nextTitle = nextRoot.allTabs().firstOrNull()?.title ?: window.title
                            window.copy(rootPane = nextRoot, title = nextTitle)
                        } else {
                            window
                        }
                    }
                current.copy(detachedWindows = updatedWindows)
            }
        }
    }

    private fun updateGeometry(transform: (WorkbenchGeometry) -> WorkbenchGeometry) {
        _geometry.update(transform)
    }

    override fun close() {}
}
