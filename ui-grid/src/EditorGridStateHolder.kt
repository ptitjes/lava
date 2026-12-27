@file:Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "TooManyFunctions",
    "LongParameterList",
    "LargeClass",
)

package io.github.ptitjes.lava.ui.grid

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.SplitOrientation
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.contracts.closeAllTabs
import io.github.ptitjes.lava.ui.contracts.closeOtherTabs
import io.github.ptitjes.lava.ui.contracts.closeTab
import io.github.ptitjes.lava.ui.contracts.dockTab
import io.github.ptitjes.lava.ui.contracts.findLeaf
import io.github.ptitjes.lava.ui.contracts.findLeafContainingTab
import io.github.ptitjes.lava.ui.contracts.findLeafForDoc
import io.github.ptitjes.lava.ui.contracts.openTab
import io.github.ptitjes.lava.ui.contracts.pinTab
import io.github.ptitjes.lava.ui.contracts.selectTab
import io.github.ptitjes.lava.ui.contracts.setSplitRatio
import io.github.ptitjes.lava.ui.contracts.splitLeaf
import io.github.ptitjes.lava.ui.contracts.tearOffTab
import io.github.ptitjes.lava.ui.contracts.unpinTab
import io.github.ptitjes.lava.ui.contracts.updateTabDocTypeId
import io.github.ptitjes.lava.ui.contracts.updateTabTitle
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

internal class EditorGridStateHolder(
    initialLeaf: PaneNode.Leaf,
    private val documentStore: DocumentStore,
    private val storage: WorkbenchGeometryStorage,
    private val coroutineScope: CoroutineScope,
    initialScreenDoc: Pair<String?, String?> = null to null,
) {
    public constructor(
        initialTab: EditorTab?,
        documentStore: DocumentStore,
        storage: WorkbenchGeometryStorage,
        coroutineScope: CoroutineScope,
        initialScreenDoc: Pair<String?, String?> = null to null,
    ) : this(
        initialLeaf =
            PaneNode.Leaf(
                id = "leaf-main",
                tabs = listOfNotNull(initialTab),
                activeTabId = initialTab?.id,
            ),
        documentStore = documentStore,
        storage = storage,
        coroutineScope = coroutineScope,
        initialScreenDoc = initialScreenDoc,
    )

    public var rootPane: PaneNode by mutableStateOf(initialLeaf)
        private set

    public var activeLeafId: String? by mutableStateOf(initialLeaf.id)
        private set

    public var activeTab: EditorTab? by mutableStateOf(initialLeaf.activeTab)
        private set

    public var tabDrag: EditorGridScreen.TabDragState? by mutableStateOf(null)
        private set

    public var detachedWindows: List<DetachedWindow> by mutableStateOf(emptyList())
        private set

    public var isLoaded: Boolean by mutableStateOf(false)
        private set

    public var lastAppliedScreenDoc: Pair<String?, String?> by mutableStateOf(initialScreenDoc)
        private set

    public var lastSeenScreenProps: Pair<String?, String?> by mutableStateOf(initialScreenDoc)
        private set

    private val sessionHandles = mutableMapOf<String, DocumentLease>()
    private val sessionSyncMutex = Mutex()

    public suspend fun acquireSession(rootId: String, docId: String): DocumentLease {
        sessionSyncMutex.lock()
        try {
            val key = "$rootId:$docId"
            var lease = sessionHandles[key]
            if (lease == null) {
                lease = documentStore.acquireLease(docId.toDocId())
                sessionHandles[key] = lease
            }
            return lease
        } finally {
            sessionSyncMutex.unlock()
        }
    }

    public suspend fun releaseSession(rootId: String, docId: String) {
        sessionSyncMutex.lock()
        try {
            val key = "$rootId:$docId"
            sessionHandles.remove(key)?.release()
        } finally {
            sessionSyncMutex.unlock()
        }
    }

    public fun extractAllDocKeys(
        currentRoot: PaneNode = rootPane,
        currentDetached: List<DetachedWindow> = detachedWindows,
    ): Set<Pair<String, String>> {
        val mainTabs = currentRoot.allTabs()
        val detachedTabs = currentDetached.flatMap { it.rootPane.allTabs() }
        return (mainTabs + detachedTabs).map { it.rootId.value to it.docId.value }.toSet()
    }

    public suspend fun syncSessionHandles(
        currentRoot: PaneNode = rootPane,
        currentDetached: List<DetachedWindow> = detachedWindows,
    ) {
        val allDocKeys = extractAllDocKeys(currentRoot, currentDetached)
        val currentKeys = allDocKeys.map { "${it.first}:${it.second}" }.toSet()
        val toRemove = sessionHandles.keys.filter { it !in currentKeys }
        for (key in toRemove) {
            val parts = key.split(":", limit = 2)
            if (parts.size == 2) {
                releaseSession(parts[0], parts[1])
            } else {
                sessionHandles.remove(key)?.release()
            }
        }
        for ((rootId, docId) in allDocKeys) {
            acquireSession(rootId, docId)
        }
    }

    public fun releaseAllSessions() {
        for (lease in sessionHandles.values) {
            lease.release()
        }
        sessionHandles.clear()
    }

    public fun updateStateAndPersist(
        newRootPane: PaneNode,
        newDetachedWindows: List<DetachedWindow>,
        newActiveLeafId: String?,
        newActiveTab: EditorTab?,
        newTabDrag: EditorGridScreen.TabDragState? = null,
    ) {
        rootPane = newRootPane
        detachedWindows = newDetachedWindows
        activeLeafId = newActiveLeafId
        activeTab = newActiveTab
        tabDrag = newTabDrag
        lastAppliedScreenDoc = newActiveTab?.rootId?.value to newActiveTab?.docId?.value

        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            syncSessionHandles(newRootPane, newDetachedWindows)
            storage.saveGeometry(
                WorkbenchGeometry(
                    rootPane = newRootPane,
                    activeLeafId = newActiveLeafId,
                    activeTabId = newActiveTab?.id,
                    detachedWindows = newDetachedWindows,
                ),
            )
        }
    }

    public fun markLoaded() {
        isLoaded = true
    }

    public fun updateLastSeenScreenProps(props: Pair<String?, String?>) {
        lastSeenScreenProps = props
    }

    public fun updateLastAppliedScreenDoc(doc: Pair<String?, String?>) {
        lastAppliedScreenDoc = doc
    }

    public fun hydrateSavedGeometry(
        saved: WorkbenchGeometry,
        initialRootId: String?,
        initialDocId: String?,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        val leaf =
            saved.activeLeafId?.let { saved.rootPane.findLeaf(it) }
                ?: saved.rootPane.allLeaves().firstOrNull()
        if (!initialRootId.isNullOrBlank() && !initialDocId.isNullOrBlank()) {
            rootPane = saved.rootPane
            detachedWindows = saved.detachedWindows
            activeLeafId = leaf?.id
            activeTab = leaf?.activeTab
            lastAppliedScreenDoc = initialRootId to initialDocId
            val title = resolveTitle(initialRootId, initialDocId, initialDocId)
            applyDocumentSelection(initialRootId, initialDocId, title)
        } else {
            rootPane = saved.rootPane
            detachedWindows = saved.detachedWindows
            activeLeafId = leaf?.id
            activeTab = leaf?.activeTab
            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                syncSessionHandles(saved.rootPane, saved.detachedWindows)
            }
        }
    }

    public fun hydrateInitialTab(
        initialTab: EditorTab,
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        val resolved =
            resolveTitle(initialTab.rootId.value, initialTab.docId.value, initialTab.docId.value)
        if (resolved != initialTab.title) {
            rootPane = rootPane.updateTabTitle(initialTab.rootId, initialTab.docId, resolved)
            activeTab = rootPane.findLeaf(activeLeafId ?: "")?.activeTab
        }
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            syncSessionHandles(rootPane, detachedWindows)
        }
    }

    private fun resolveFallbackTitle(
        resolvedTitle: String,
        targetDocId: String,
        currentTitle: String,
    ): String =
        if (resolvedTitle != targetDocId && resolvedTitle.isNotBlank()) resolvedTitle
        else currentTitle

    public fun applyDocumentSelection(
        targetRootId: String,
        targetDocId: String,
        resolvedTitle: String = targetDocId,
        resolvedDocTypeId: String? = null,
    ) {
        val currentLeaf =
            activeLeafId?.let { rootPane.findLeaf(it) } ?: rootPane.allLeaves().firstOrNull()
        val currentActive = currentLeaf?.activeTab
        if (
            currentActive?.rootId?.value == targetRootId && currentActive.docId.value == targetDocId
        ) {
            val titleToApply = resolveFallbackTitle(resolvedTitle, targetDocId, currentActive.title)
            var updatedPane =
                rootPane.updateTabTitle(
                    targetRootId.toRootId(),
                    targetDocId.toDocId(),
                    titleToApply,
                )
            if (resolvedDocTypeId != null) {
                updatedPane =
                    updatedPane.updateTabDocTypeId(
                        targetRootId.toRootId(),
                        targetDocId.toDocId(),
                        resolvedDocTypeId,
                    )
            }
            val updatedLeaf =
                updatedPane.findLeaf(currentLeaf.id) ?: updatedPane.allLeaves().firstOrNull()
            updateStateAndPersist(
                newRootPane = updatedPane,
                newDetachedWindows = detachedWindows,
                newActiveLeafId = updatedLeaf?.id,
                newActiveTab = updatedLeaf?.activeTab,
            )
            return
        }

        val leafWithDoc =
            if (
                currentLeaf != null &&
                    currentLeaf.tabs.any {
                        it.rootId.value == targetRootId && it.docId.value == targetDocId
                    }
            ) {
                currentLeaf
            } else {
                rootPane.findLeafForDoc(targetRootId.toRootId(), targetDocId.toDocId())
            }

        if (leafWithDoc != null) {
            val existingTab =
                leafWithDoc.tabs.first {
                    it.rootId.value == targetRootId && it.docId.value == targetDocId
                }
            val titleToApply = resolveFallbackTitle(resolvedTitle, targetDocId, existingTab.title)
            var selectedGrid =
                rootPane
                    .selectTab(leafWithDoc.id, existingTab.id)
                    .updateTabTitle(targetRootId.toRootId(), targetDocId.toDocId(), titleToApply)
            if (resolvedDocTypeId != null) {
                selectedGrid =
                    selectedGrid.updateTabDocTypeId(
                        targetRootId.toRootId(),
                        targetDocId.toDocId(),
                        resolvedDocTypeId,
                    )
            }
            val updatedLeaf = selectedGrid.findLeaf(leafWithDoc.id)
            updateStateAndPersist(
                newRootPane = selectedGrid,
                newDetachedWindows = detachedWindows,
                newActiveLeafId = updatedLeaf?.id,
                newActiveTab = updatedLeaf?.activeTab,
            )
        } else {
            val newTab =
                EditorTab(
                    id = "tab-${Random.nextLong().toString(16)}",
                    rootId = targetRootId.toRootId(),
                    docId = targetDocId.toDocId(),
                    title = resolvedTitle,
                    isPreview = false,
                    docTypeId = resolvedDocTypeId,
                )
            val targetLeafId = currentLeaf?.id ?: rootPane.allLeaves().firstOrNull()?.id
            val updatedGrid = rootPane.openTab(newTab, targetLeafId)
            val updatedLeaf =
                updatedGrid.findLeafForDoc(targetRootId.toRootId(), targetDocId.toDocId())
                    ?: updatedGrid.findLeaf(targetLeafId ?: "")
                    ?: updatedGrid.allLeaves().firstOrNull()
            updateStateAndPersist(
                newRootPane = updatedGrid,
                newDetachedWindows = detachedWindows,
                newActiveLeafId = updatedLeaf?.id,
                newActiveTab = updatedLeaf?.activeTab,
            )
        }
    }

    public fun updateTabTitles(
        resolveTitle: (rootId: String, docId: String, fallback: String) -> String,
    ) {
        var updatedGrid = rootPane
        var gridChanged = false
        for (tab in rootPane.allTabs()) {
            val resolved = resolveTitle(tab.rootId.value, tab.docId.value, tab.title)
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
                val resolved = resolveTitle(tab.rootId.value, tab.docId.value, tab.title)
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
            val leaf =
                activeLeafId?.let { updatedGrid.findLeaf(it) }
                    ?: updatedGrid.allLeaves().firstOrNull()
            updateStateAndPersist(
                newRootPane = updatedGrid,
                newDetachedWindows = updatedDetached,
                newActiveLeafId = leaf?.id,
                newActiveTab = leaf?.activeTab,
                newTabDrag = tabDrag,
            )
        }
    }

    public fun updateTabDocTypeIds(
        resolveDocTypeId: (rootId: String, docId: String) -> String?,
    ) {
        var updatedGrid = rootPane
        var gridChanged = false
        for (tab in rootPane.allTabs()) {
            val resolved = resolveDocTypeId(tab.rootId.value, tab.docId.value)
            if (resolved != null && resolved != tab.docTypeId) {
                updatedGrid = updatedGrid.updateTabDocTypeId(tab.rootId, tab.docId, resolved)
                gridChanged = true
            }
        }
        var detachedChanged = false
        val updatedDetached = detachedWindows.map { window ->
            var winPane = window.rootPane
            for (tab in window.rootPane.allTabs()) {
                val resolved = resolveDocTypeId(tab.rootId.value, tab.docId.value)
                if (resolved != null && resolved != tab.docTypeId) {
                    winPane = winPane.updateTabDocTypeId(tab.rootId, tab.docId, resolved)
                    detachedChanged = true
                }
            }
            if (winPane !== window.rootPane) {
                window.copy(rootPane = winPane)
            } else {
                window
            }
        }
        if (gridChanged || detachedChanged) {
            val leaf =
                activeLeafId?.let { updatedGrid.findLeaf(it) }
                    ?: updatedGrid.allLeaves().firstOrNull()
            updateStateAndPersist(
                newRootPane = updatedGrid,
                newDetachedWindows = updatedDetached,
                newActiveLeafId = leaf?.id,
                newActiveTab = leaf?.activeTab,
                newTabDrag = tabDrag,
            )
        }
    }

    public fun updateSingleDocTitle(rootId: String, docId: String, newTitle: String) {
        val updatedGrid = rootPane.updateTabTitle(rootId.toRootId(), docId.toDocId(), newTitle)
        val updatedDetached = detachedWindows.map { win ->
            val newWinPane =
                win.rootPane.updateTabTitle(rootId.toRootId(), docId.toDocId(), newTitle)
            val newWinTitle =
                if (
                    win.rootPane.allTabs().any {
                        it.rootId.value == rootId && it.docId.value == docId
                    }
                )
                    newTitle
                else win.title
            win.copy(rootPane = newWinPane, title = newWinTitle)
        }
        if (updatedGrid != rootPane || updatedDetached != detachedWindows) {
            val leaf =
                activeLeafId?.let { updatedGrid.findLeaf(it) }
                    ?: updatedGrid.allLeaves().firstOrNull()
            updateStateAndPersist(
                newRootPane = updatedGrid,
                newDetachedWindows = updatedDetached,
                newActiveLeafId = leaf?.id,
                newActiveTab = leaf?.activeTab,
                newTabDrag = tabDrag,
            )
        }
    }

    public fun closeTabsForDoc(rootId: String, docId: String) {
        val matchingTabs =
            rootPane.allTabs().filter { it.rootId.value == rootId && it.docId.value == docId }
        for (tab in matchingTabs) {
            closeTab(tab.id)
        }
        val matchingDetached = detachedWindows.filter { w ->
            w.rootPane.allTabs().any { it.rootId.value == rootId && it.docId.value == docId }
        }
        if (matchingDetached.isNotEmpty()) {
            val newDetached = detachedWindows.mapNotNull { w ->
                val remainingTabs =
                    w.rootPane.allTabs().filterNot {
                        it.rootId.value == rootId && it.docId.value == docId
                    }
                if (remainingTabs.isEmpty()) null
                else {
                    var updated = w.rootPane
                    for (tab in
                        w.rootPane.allTabs().filter {
                            it.rootId.value == rootId && it.docId.value == docId
                        }) {
                        updated = updated.closeTab(tab.id)
                    }
                    w.copy(rootPane = updated)
                }
            }
            updateStateAndPersist(
                newRootPane = rootPane,
                newDetachedWindows = newDetached,
                newActiveLeafId = activeLeafId,
                newActiveTab = activeTab,
            )
        }
    }

    public fun openTab(
        rootId: String,
        docId: String,
        title: String,
        leafId: String? = null,
        isPreview: Boolean = false,
        isPinned: Boolean = false,
        docTypeId: String? = null,
    ): EditorTab? {
        val newTab =
            EditorTab(
                id = "tab-${Random.nextLong().toString(16)}",
                rootId = rootId.toRootId(),
                docId = docId.toDocId(),
                title = title,
                isPreview = isPreview,
                isPinned = isPinned,
                docTypeId = docTypeId,
            )
        val targetLeaf = leafId ?: activeLeafId ?: rootPane.allLeaves().firstOrNull()?.id
        val updatedGrid = rootPane.openTab(newTab, targetLeaf)
        val activeLeaf =
            updatedGrid.findLeafForDoc(rootId.toRootId(), docId.toDocId())
                ?: updatedGrid.findLeafContainingTab(newTab.id)
                ?: updatedGrid.findLeaf(targetLeaf ?: "")
                ?: updatedGrid.allLeaves().firstOrNull()
        val nextActiveTab = activeLeaf?.activeTab
        if (nextActiveTab != null) {
            lastAppliedScreenDoc = nextActiveTab.rootId.value to nextActiveTab.docId.value
        }
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun closeTab(tabId: String): EditorTab? {
        val updatedGrid = rootPane.closeTab(tabId)
        val activeLeaf =
            updatedGrid.findLeaf(activeLeafId ?: "") ?: updatedGrid.allLeaves().firstOrNull()
        val nextActiveTab = activeLeaf?.activeTab
        lastAppliedScreenDoc = nextActiveTab?.rootId?.value to nextActiveTab?.docId?.value
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun closeOtherTabs(keepTabId: String): EditorTab? {
        val updatedGrid = rootPane.closeOtherTabs(keepTabId)
        val activeLeaf =
            updatedGrid.findLeaf(activeLeafId ?: "") ?: updatedGrid.allLeaves().firstOrNull()
        val nextActiveTab = activeLeaf?.activeTab
        lastAppliedScreenDoc = nextActiveTab?.rootId?.value to nextActiveTab?.docId?.value
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun closeAllTabs(): EditorTab? {
        val updatedGrid = rootPane.closeAllTabs()
        val activeLeaf =
            updatedGrid.findLeaf(activeLeafId ?: "") ?: updatedGrid.allLeaves().firstOrNull()
        val nextActiveTab = activeLeaf?.activeTab
        lastAppliedScreenDoc = nextActiveTab?.rootId?.value to nextActiveTab?.docId?.value
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun selectTab(leafId: String, tabId: String): EditorTab? {
        val updatedGrid = rootPane.selectTab(leafId, tabId)
        val activeLeaf = updatedGrid.findLeaf(leafId)
        val nextActiveTab = activeLeaf?.activeTab
        if (nextActiveTab != null) {
            lastAppliedScreenDoc = nextActiveTab.rootId.value to nextActiveTab.docId.value
        }
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = leafId,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun focusPane(leafId: String): EditorTab? {
        val targetLeaf = rootPane.findLeaf(leafId) ?: return null
        val nextActiveTab = targetLeaf.activeTab
        if (nextActiveTab != null) {
            lastAppliedScreenDoc = nextActiveTab.rootId.value to nextActiveTab.docId.value
        }
        updateStateAndPersist(
            newRootPane = rootPane,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = targetLeaf.id,
            newActiveTab = nextActiveTab,
        )
        return nextActiveTab
    }

    public fun pinTab(tabId: String) {
        val updatedGrid = rootPane.pinTab(tabId)
        val activeLeaf =
            updatedGrid.findLeaf(activeLeafId ?: "") ?: updatedGrid.allLeaves().firstOrNull()
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = activeLeaf?.activeTab,
        )
    }

    public fun unpinTab(tabId: String) {
        val updatedGrid = rootPane.unpinTab(tabId)
        val activeLeaf =
            updatedGrid.findLeaf(activeLeafId ?: "") ?: updatedGrid.allLeaves().firstOrNull()
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = activeLeaf?.activeTab,
        )
    }

    public fun splitPane(leafId: String, orientation: SplitOrientation) {
        val targetLeaf = rootPane.findLeaf(leafId) ?: return
        val newLeaf =
            PaneNode.Leaf(
                tabs = emptyList(),
                activeTabId = null,
            )
        val updatedGrid =
            rootPane.splitLeaf(
                targetLeafId = leafId,
                orientation = orientation,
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

    public fun setSplitRatio(splitId: String, ratio: Float) {
        val updatedGrid = rootPane.setSplitRatio(splitId, ratio)
        updateStateAndPersist(
            newRootPane = updatedGrid,
            newDetachedWindows = detachedWindows,
            newActiveLeafId = activeLeafId,
            newActiveTab = activeTab,
        )
    }

    public fun startTabDrag(tab: EditorTab) {
        tabDrag = EditorGridScreen.TabDragState(tab = tab)
    }

    public fun updateTabDrag(targetLeafId: String?, quadrant: DockQuadrant?) {
        tabDrag =
            tabDrag?.copy(
                hoveredLeafId = targetLeafId,
                quadrant = quadrant,
            )
    }

    public fun endTabDrag(targetLeafId: String?, quadrant: DockQuadrant?): EditorTab? {
        val currentDrag = tabDrag
        val tab = currentDrag?.tab
        if (tab != null && targetLeafId != null && quadrant != null) {
            val updatedGrid =
                rootPane.dockTab(
                    sourceTabId = tab.id,
                    targetLeafId = targetLeafId,
                    quadrant = quadrant,
                )
            val activeLeaf =
                updatedGrid.findLeafContainingTab(tab.id)
                    ?: updatedGrid.findLeafForDoc(tab.rootId, tab.docId)
                    ?: updatedGrid.findLeaf(targetLeafId)
                    ?: updatedGrid.allLeaves().firstOrNull()
            val nextActiveTab = activeLeaf?.activeTab
            if (nextActiveTab != null) {
                lastAppliedScreenDoc = nextActiveTab.rootId.value to nextActiveTab.docId.value
            }
            updateStateAndPersist(
                newRootPane = updatedGrid,
                newDetachedWindows = detachedWindows,
                newActiveLeafId = activeLeaf?.id,
                newActiveTab = nextActiveTab,
                newTabDrag = null,
            )
            return nextActiveTab
        } else {
            tabDrag = null
            return activeTab
        }
    }

    public fun tearOffTab(tabId: String, bounds: WindowBounds = WindowBounds()): DetachedWindow? {
        val (updatedGrid, detachedWindow) = rootPane.tearOffTab(tabId, bounds)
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
        return detachedWindow
    }

    public fun closeDetachedWindow(windowId: String) {
        val newDetached = detachedWindows.filter { it.windowId != windowId }
        updateStateAndPersist(
            newRootPane = rootPane,
            newDetachedWindows = newDetached,
            newActiveLeafId = activeLeafId,
            newActiveTab = activeTab,
        )
    }

    public fun dockDetachedWindow(
        windowId: String,
        targetLeafId: String,
        quadrant: DockQuadrant = DockQuadrant.CENTER,
    ) {
        val window = detachedWindows.firstOrNull { it.windowId == windowId } ?: return
        var grid = rootPane
        for (tab in window.rootPane.allTabs()) {
            grid = grid.dockTab(tab, targetLeafId, quadrant)
        }
        val newDetached = detachedWindows.filter { it.windowId != windowId }
        val activeLeaf = grid.findLeaf(targetLeafId) ?: grid.allLeaves().firstOrNull()
        updateStateAndPersist(
            newRootPane = grid,
            newDetachedWindows = newDetached,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = activeLeaf?.activeTab,
        )
    }

    public fun restoreGeometry(geometry: WorkbenchGeometry) {
        val activeLeaf = geometry.rootPane.allLeaves().firstOrNull()
        updateStateAndPersist(
            newRootPane = geometry.rootPane,
            newDetachedWindows = geometry.detachedWindows,
            newActiveLeafId = activeLeaf?.id,
            newActiveTab = activeLeaf?.activeTab,
        )
    }
}
