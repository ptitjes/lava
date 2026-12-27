@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.workbench

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.ThemeMode
import io.github.ptitjes.lava.ui.contracts.AppLifecycle
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.SplitOrientation
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.allDocIds
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.contracts.closeAllTabs
import io.github.ptitjes.lava.ui.contracts.closeOtherTabs
import io.github.ptitjes.lava.ui.contracts.closeTab
import io.github.ptitjes.lava.ui.contracts.dockTab
import io.github.ptitjes.lava.ui.contracts.findLeaf
import io.github.ptitjes.lava.ui.contracts.findLeafContainingTab
import io.github.ptitjes.lava.ui.contracts.openTab
import io.github.ptitjes.lava.ui.contracts.pinTab
import io.github.ptitjes.lava.ui.contracts.pruneEmptyLeaves
import io.github.ptitjes.lava.ui.contracts.selectTab
import io.github.ptitjes.lava.ui.contracts.setSplitRatio
import io.github.ptitjes.lava.ui.contracts.splitLeaf
import io.github.ptitjes.lava.ui.contracts.unpinTab
import io.github.ptitjes.lava.ui.contracts.updateTabDocTypeId
import io.github.ptitjes.lava.ui.contracts.updateTabTitle
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * App-scoped coordinator owning [WorkbenchGeometry], debounced persistence to
 * [WorkbenchGeometryStorage], detached window lifecycle, [ThemeMode], deep-link queuing, and
 * multi-window [DocumentLease] retention.
 */
@SingleIn(AppScope::class)
@Inject
internal class WorkbenchWindowCoordinator(
    private val documentStore: DocumentStore,
    private val storage: WorkbenchGeometryStorage,
    coroutineContext: CoroutineContext = Dispatchers.Default,
    lifecycle: AppLifecycle = AppLifecycle(),
) : io.github.ptitjes.lava.ui.contracts.WorkbenchWindowCoordinator {

    init {
        lifecycle.registerCloseable { close() }
    }

    private val scope = CoroutineScope(coroutineContext + SupervisorJob())
    private val leaseMutex = Mutex()
    private val activeLeases = mutableMapOf<DocId, DocumentLease>()
    private var saveJob: Job? = null
    private var isRestored = false

    private val initialLeaf = PaneNode.Leaf(id = "leaf-main")

    private val _geometry =
        MutableStateFlow(
            WorkbenchGeometry(
                rootPane = initialLeaf,
                activeLeafId = initialLeaf.id,
            ),
        )
    override val geometry: StateFlow<WorkbenchGeometry> = _geometry.asStateFlow()

    private val _pendingDeepLinks = MutableStateFlow<List<String>>(emptyList())
    override val pendingDeepLinks: StateFlow<List<String>> = _pendingDeepLinks.asStateFlow()

    override suspend fun restoreGeometry() {
        if (isRestored) return
        isRestored = true
        val loaded = storage.loadGeometry() ?: return
        _geometry.value = loaded
        syncLeases(loaded)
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
                id = "tab-${docId.value}-${kotlin.random.Random.nextInt(10000)}",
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
        val updated = _geometry.updateAndGet(transform)
        scheduleSave(updated)
        scope.launch { syncLeases(updated) }
    }

    private fun MutableStateFlow<WorkbenchGeometry>.updateAndGet(
        transform: (WorkbenchGeometry) -> WorkbenchGeometry,
    ): WorkbenchGeometry {
        while (true) {
            val prev = value
            val next = transform(prev)
            if (compareAndSet(prev, next)) return next
        }
    }

    private fun scheduleSave(geometry: WorkbenchGeometry) {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DEBOUNCE_MS)
            storage.saveGeometry(geometry)
        }
    }

    private suspend fun syncLeases(geometry: WorkbenchGeometry) {
        val requiredDocIds = buildSet {
            addAll(geometry.rootPane.allDocIds())
            for (window in geometry.detachedWindows) {
                addAll(window.rootPane.allDocIds())
            }
        }
        leaseMutex.withLock {
            val toRelease = activeLeases.keys.filter { it !in requiredDocIds }
            for (docId in toRelease) {
                activeLeases.remove(docId)?.release()
            }
            for (docId in requiredDocIds) {
                if (docId !in activeLeases) {
                    activeLeases[docId] = documentStore.acquireLease(docId)
                }
            }
        }
    }

    public fun activeLeaseDocIds(): Set<DocId> = activeLeases.keys.toSet()

    override suspend fun flush() {
        saveJob?.cancel()
        storage.saveGeometry(_geometry.value)
    }

    override fun close() {
        scope.cancel()
        for (lease in activeLeases.values) {
            lease.release()
        }
        activeLeases.clear()
    }

    private companion object {
        private const val SAVE_DEBOUNCE_MS = 500L
    }
}
