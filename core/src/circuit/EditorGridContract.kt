package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.random.Random

/**
 * Orientation for binary space partitioning split nodes.
 */
@Serializable
public enum class SplitOrientation {
    HORIZONTAL, // Side-by-side (left / right)
    VERTICAL,   // Stacked (top / bottom)
}

/**
 * Visual quadrant docking targets for drag-and-drop tab rearrangement.
 */
@Serializable
public enum class DockQuadrant {
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
    CENTER,
}

/**
 * An individual editor tab within a leaf pane.
 *
 * @property id Unique tab identifier
 * @property rootId The Root owning the document
 * @property docId The immutable document identifier
 * @property title Human-readable document title
 * @property isPinned Whether the tab is permanently pinned
 * @property isPreview Whether the tab is a transient single-click preview
 */
@Serializable
public data class EditorTab(
    val id: String,
    val rootId: String,
    val docId: String,
    val title: String,
    val isPinned: Boolean = false,
    val isPreview: Boolean = false,
)

/**
 * Binary Space Partitioning (BSP) tree node representing the editor layout.
 */
@Serializable
public sealed interface PaneNode {
    public val id: String

    /**
     * A leaf container holding a stack of editor tabs.
     */
    @Serializable
    @SerialName("leaf")
    public data class Leaf(
        override val id: String = generatePaneId(),
        val tabs: List<EditorTab> = emptyList(),
        val activeTabId: String? = tabs.firstOrNull()?.id,
    ) : PaneNode {
        public val activeTab: EditorTab?
            get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    }

    /**
     * A binary split dividing screen real estate between two sub-panes.
     */
    @Serializable
    @SerialName("split")
    public data class Split(
        override val id: String = generatePaneId(),
        val orientation: SplitOrientation,
        val ratio: Float = 0.5f,
        val first: PaneNode,
        val second: PaneNode,
    ) : PaneNode
}

/**
 * Window position and dimensions for desktop windowing.
 */
@Serializable
public data class WindowBounds(
    val x: Int = 100,
    val y: Int = 100,
    val width: Int = 1200,
    val height: Int = 800,
)

/**
 * A detached desktop window hosting an independent BSP editor grid.
 */
@Serializable
public data class DetachedWindow(
    val windowId: String = generateWindowId(),
    val bounds: WindowBounds = WindowBounds(),
    val rootPane: PaneNode,
    val title: String = "Lava Editor",
)

/**
 * Comprehensive workspace geometry model persisted across application restarts.
 */
@Serializable
public data class WorkspaceGeometry(
    val mainWindowBounds: WindowBounds = WindowBounds(),
    val rootPane: PaneNode,
    val detachedWindows: List<DetachedWindow> = emptyList(),
    val sidebarWidthDp: Float = 260f,
    val inspectorWidthDp: Float = 280f,
    val isSidebarVisible: Boolean = true,
    val isInspectorVisible: Boolean = false,
)

/**
 * Pluggable persistence storage for workspace geometry.
 */
public interface WorkspaceGeometryStorage {
    public suspend fun loadGeometry(): WorkspaceGeometry?
    public suspend fun saveGeometry(geometry: WorkspaceGeometry)
}

/**
 * In-memory implementation of [WorkspaceGeometryStorage] for testing and non-file environments.
 */
public class InMemoryWorkspaceGeometryStorage(
    private var initialGeometry: WorkspaceGeometry? = null,
) : WorkspaceGeometryStorage {
    override suspend fun loadGeometry(): WorkspaceGeometry? = initialGeometry

    override suspend fun saveGeometry(geometry: WorkspaceGeometry) {
        initialGeometry = geometry
    }
}

/**
 * JSON serialization helper for [WorkspaceGeometry].
 */
public object WorkspaceGeometrySerializer {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    public fun encode(geometry: WorkspaceGeometry): String = json.encodeToString(geometry)

    public fun decode(jsonString: String): WorkspaceGeometry = json.decodeFromString(jsonString)
}

private fun generatePaneId(): String = "pane-${Random.nextLong().toString(16)}"
private fun generateWindowId(): String = "win-${Random.nextLong().toString(16)}"

// =========================================================================
// Pure Functional Operations on BSP Trees (PaneNode)
// =========================================================================

public fun PaneNode.allLeaves(): List<PaneNode.Leaf> = when (this) {
    is PaneNode.Leaf -> listOf(this)
    is PaneNode.Split -> first.allLeaves() + second.allLeaves()
}

public fun PaneNode.allTabs(): List<EditorTab> = allLeaves().flatMap { it.tabs }

public fun PaneNode.allDocIds(): Set<String> = allTabs().map { it.docId }.toSet()

public fun PaneNode.findLeaf(leafId: String): PaneNode.Leaf? = when (this) {
    is PaneNode.Leaf -> if (id == leafId) this else null
    is PaneNode.Split -> first.findLeaf(leafId) ?: second.findLeaf(leafId)
}

public fun PaneNode.findLeafContainingTab(tabId: String): PaneNode.Leaf? = when (this) {
    is PaneNode.Leaf -> if (tabs.any { it.id == tabId }) this else null
    is PaneNode.Split -> first.findLeafContainingTab(tabId) ?: second.findLeafContainingTab(tabId)
}

public fun PaneNode.findLeafForDoc(rootId: String, docId: String): PaneNode.Leaf? = when (this) {
    is PaneNode.Leaf -> if (tabs.any { it.rootId == rootId && it.docId == docId }) this else null
    is PaneNode.Split -> first.findLeafForDoc(rootId, docId) ?: second.findLeafForDoc(rootId, docId)
}

/**
 * Open a tab within the BSP tree.
 *
 * If [inLeafId] is specified, targets that leaf; otherwise targets the first available leaf.
 * If a tab for the same [docId] and [rootId] already exists in the target leaf, it is activated.
 * If [isPreview] is true and a transient preview tab exists in the target leaf, it is replaced.
 */
public fun PaneNode.openTab(
    tab: EditorTab,
    inLeafId: String? = null,
): PaneNode {
    return transformLeaves { leaf ->
        val isTarget = if (inLeafId != null) leaf.id == inLeafId else true
        if (!isTarget && inLeafId != null) return@transformLeaves leaf

        val existingIndex = leaf.tabs.indexOfFirst { it.rootId == tab.rootId && it.docId == tab.docId }
        if (existingIndex >= 0) {
            // Tab already present, activate it
            val existing = leaf.tabs[existingIndex]
            val updatedTab = if (!tab.isPreview && existing.isPreview) existing.copy(isPreview = false) else existing
            val updatedTabs = leaf.tabs.toMutableList()
            updatedTabs[existingIndex] = updatedTab
            return@transformLeaves leaf.copy(tabs = updatedTabs, activeTabId = updatedTab.id)
        }

        // Check if there is an unpinned preview tab to replace
        if (tab.isPreview) {
            val previewIndex = leaf.tabs.indexOfFirst { it.isPreview && !it.isPinned }
            if (previewIndex >= 0) {
                val updatedTabs = leaf.tabs.toMutableList()
                updatedTabs[previewIndex] = tab
                return@transformLeaves leaf.copy(tabs = updatedTabs, activeTabId = tab.id)
            }
        }

        // Add as a new tab
        val newTabs = leaf.tabs + tab
        leaf.copy(tabs = newTabs, activeTabId = tab.id)
    }
}

/**
 * Close a tab from the BSP tree.
 *
 * If the leaf becomes empty, and the leaf is a branch in a Split, the split is collapsed
 * and replaced by the sibling branch.
 */
public fun PaneNode.closeTab(tabId: String): PaneNode {
    val transformed = transformLeaves { leaf ->
        if (leaf.tabs.none { it.id == tabId }) return@transformLeaves leaf
        val newTabs = leaf.tabs.filter { it.id != tabId }
        val newActiveId = if (leaf.activeTabId == tabId) {
            val closedIndex = leaf.tabs.indexOfFirst { it.id == tabId }
            val nextTab = newTabs.getOrNull(closedIndex.coerceAtMost(newTabs.lastIndex))
            nextTab?.id
        } else {
            leaf.activeTabId
        }
        leaf.copy(tabs = newTabs, activeTabId = newActiveId)
    }

    return transformed.pruneEmptyLeaves()
}

/**
 * Select / focus a tab within a leaf pane.
 */
public fun PaneNode.selectTab(leafId: String, tabId: String): PaneNode {
    return transformLeaves { leaf ->
        if (leaf.id == leafId && leaf.tabs.any { it.id == tabId }) {
            leaf.copy(activeTabId = tabId)
        } else {
            leaf
        }
    }
}

/**
 * Pin an active or preview tab, making it permanent.
 */
public fun PaneNode.pinTab(tabId: String): PaneNode {
    return transformLeaves { leaf ->
        val index = leaf.tabs.indexOfFirst { it.id == tabId }
        if (index >= 0) {
            val tab = leaf.tabs[index]
            val updated = tab.copy(isPinned = true, isPreview = false)
            val newTabs = leaf.tabs.toMutableList().also { it[index] = updated }
            leaf.copy(tabs = newTabs)
        } else {
            leaf
        }
    }
}

/**
 * Unpin a pinned tab.
 */
public fun PaneNode.unpinTab(tabId: String): PaneNode {
    return transformLeaves { leaf ->
        val index = leaf.tabs.indexOfFirst { it.id == tabId }
        if (index >= 0) {
            val tab = leaf.tabs[index]
            val updated = tab.copy(isPinned = false)
            val newTabs = leaf.tabs.toMutableList().also { it[index] = updated }
            leaf.copy(tabs = newTabs)
        } else {
            leaf
        }
    }
}

/**
 * Split a leaf pane either horizontally or vertically.
 */
public fun PaneNode.splitLeaf(
    targetLeafId: String,
    orientation: SplitOrientation,
    newLeaf: PaneNode.Leaf,
    positionFirst: Boolean = false,
    ratio: Float = 0.5f,
): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> {
            if (id == targetLeafId) {
                val first = if (positionFirst) newLeaf else this
                val second = if (positionFirst) this else newLeaf
                PaneNode.Split(
                    orientation = orientation,
                    ratio = ratio.coerceIn(0.05f, 0.95f),
                    first = first,
                    second = second,
                )
            } else {
                this
            }
        }
        is PaneNode.Split -> {
            copy(
                first = first.splitLeaf(targetLeafId, orientation, newLeaf, positionFirst, ratio),
                second = second.splitLeaf(targetLeafId, orientation, newLeaf, positionFirst, ratio),
            )
        }
    }
}

/**
 * Update the split ratio of a split node.
 */
public fun PaneNode.setSplitRatio(splitId: String, ratio: Float): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> this
        is PaneNode.Split -> {
            val updatedRatio = if (id == splitId) ratio.coerceIn(0.05f, 0.95f) else this.ratio
            copy(
                ratio = updatedRatio,
                first = first.setSplitRatio(splitId, ratio),
                second = second.setSplitRatio(splitId, ratio),
            )
        }
    }
}

/**
 * Dock an [EditorTab] into a target leaf using visual quadrant docking.
 *
 * - [DockQuadrant.CENTER]: Appends tab into target leaf.
 * - [DockQuadrant.LEFT] / [DockQuadrant.RIGHT]: Splits target leaf horizontally.
 * - [DockQuadrant.TOP] / [DockQuadrant.BOTTOM]: Splits target leaf vertically.
 */
public fun PaneNode.dockTab(
    tab: EditorTab,
    targetLeafId: String,
    quadrant: DockQuadrant,
): PaneNode {
    // If tab is already in the tree somewhere, remove it first
    val withoutSource = if (allTabs().any { it.id == tab.id }) closeTab(tab.id) else this
    val target = withoutSource.findLeaf(targetLeafId)?.id ?: withoutSource.allLeaves().firstOrNull()?.id ?: targetLeafId

    return when (quadrant) {
        DockQuadrant.CENTER -> {
            withoutSource.transformLeaves { leaf ->
                if (leaf.id == target) {
                    val newTabs = leaf.tabs + tab
                    leaf.copy(tabs = newTabs, activeTabId = tab.id)
                } else {
                    leaf
                }
            }
        }
        DockQuadrant.LEFT -> {
            val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
            withoutSource.splitLeaf(target, SplitOrientation.HORIZONTAL, newLeaf, positionFirst = true)
        }
        DockQuadrant.RIGHT -> {
            val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
            withoutSource.splitLeaf(target, SplitOrientation.HORIZONTAL, newLeaf, positionFirst = false)
        }
        DockQuadrant.TOP -> {
            val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
            withoutSource.splitLeaf(target, SplitOrientation.VERTICAL, newLeaf, positionFirst = true)
        }
        DockQuadrant.BOTTOM -> {
            val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
            withoutSource.splitLeaf(target, SplitOrientation.VERTICAL, newLeaf, positionFirst = false)
        }
    }
}

/**
 * Dock a tab by identifier into a target leaf using visual quadrant docking.
 */
public fun PaneNode.dockTab(
    sourceTabId: String,
    targetLeafId: String,
    quadrant: DockQuadrant,
): PaneNode {
    val tab = allTabs().firstOrNull { it.id == sourceTabId }
    if (tab != null) {
        return dockTab(tab, targetLeafId, quadrant)
    }
    return this
}

/**
 * Tear off a tab from the main editor grid into a new detached window.
 */
public fun PaneNode.tearOffTab(
    tabId: String,
    bounds: WindowBounds = WindowBounds(),
): Pair<PaneNode, DetachedWindow?> {
    val sourceLeaf = findLeafContainingTab(tabId) ?: return this to null
    val tab = sourceLeaf.tabs.firstOrNull { it.id == tabId } ?: return this to null

    val newGrid = closeTab(tabId)
    val detachedLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
    val detachedWindow = DetachedWindow(
        bounds = bounds,
        rootPane = detachedLeaf,
        title = tab.title,
    )
    return newGrid to detachedWindow
}

// Helpers for tree transformation and pruning

private fun PaneNode.transformLeaves(fn: (PaneNode.Leaf) -> PaneNode.Leaf): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> fn(this)
        is PaneNode.Split -> copy(
            first = first.transformLeaves(fn),
            second = second.transformLeaves(fn),
        )
    }
}

public fun PaneNode.pruneEmptyLeaves(): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> this
        is PaneNode.Split -> {
            val prunedFirst = first.pruneEmptyLeaves()
            val prunedSecond = second.pruneEmptyLeaves()

            val firstIsEmptyLeaf = prunedFirst is PaneNode.Leaf && prunedFirst.tabs.isEmpty()
            val secondIsEmptyLeaf = prunedSecond is PaneNode.Leaf && prunedSecond.tabs.isEmpty()

            when {
                firstIsEmptyLeaf && secondIsEmptyLeaf -> prunedFirst
                firstIsEmptyLeaf -> prunedSecond
                secondIsEmptyLeaf -> prunedFirst
                else -> copy(first = prunedFirst, second = prunedSecond)
            }
        }
    }
}

// =========================================================================
// Circuit UI State & Event Contracts for Editor Grid
// =========================================================================

@Serializable
public data class EditorGridScreen(
    val initialRootId: String? = null,
    val initialDocId: String? = null,
) : CircuitScreen

public sealed interface EditorGridUiEvent : CircuitUiEvent {
    public data class OpenTab(
        val rootId: String,
        val docId: String,
        val title: String,
        val leafId: String? = null,
        val isPreview: Boolean = false,
        val isPinned: Boolean = false,
    ) : EditorGridUiEvent

    public data class CloseTab(val tabId: String) : EditorGridUiEvent
    public data class SelectTab(val leafId: String, val tabId: String) : EditorGridUiEvent
    public data class PinTab(val tabId: String) : EditorGridUiEvent
    public data class UnpinTab(val tabId: String) : EditorGridUiEvent
    public data class SplitPane(val leafId: String, val orientation: SplitOrientation) : EditorGridUiEvent
    public data class SetSplitRatio(val splitId: String, val ratio: Float) : EditorGridUiEvent
    public data class StartTabDrag(val tab: EditorTab) : EditorGridUiEvent
    public data class UpdateTabDrag(val targetLeafId: String?, val quadrant: DockQuadrant?) : EditorGridUiEvent
    public data class EndTabDrag(val targetLeafId: String?, val quadrant: DockQuadrant?) : EditorGridUiEvent
    public data class TearOffTab(val tabId: String, val bounds: WindowBounds = WindowBounds()) : EditorGridUiEvent
    public data class CloseDetachedWindow(val windowId: String) : EditorGridUiEvent
    public data class DockDetachedWindow(
        val windowId: String,
        val targetLeafId: String,
        val quadrant: DockQuadrant = DockQuadrant.CENTER,
    ) : EditorGridUiEvent
    public data class RestoreGeometry(val geometry: WorkspaceGeometry) : EditorGridUiEvent
}

public data class EditorGridUiState(
    val rootPane: PaneNode,
    val activeLeafId: String?,
    val activeTab: EditorTab?,
    val draggedTab: EditorTab? = null,
    val draggedTabQuadrant: DockQuadrant? = null,
    val hoveredLeafId: String? = null,
    val detachedWindows: List<DetachedWindow> = emptyList(),
    val eventSink: (EditorGridUiEvent) -> Unit,
) : CircuitUiState

/**
 * Circuit Presenter governing the Binary Space Partitioning editor grid,
 * tab lifecycle, multi-window tear-off, and session reference coordination.
 */
public class EditorGridPresenter @AssistedInject constructor(
    private val sessionManager: DocumentSessionManager,
    @Assisted private val storage: WorkspaceGeometryStorage = InMemoryWorkspaceGeometryStorage(),
    @Assisted private val initialScreen: EditorGridScreen = EditorGridScreen(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<EditorGridUiState> {

    public constructor(
        storage: WorkspaceGeometryStorage = InMemoryWorkspaceGeometryStorage(),
        initialScreen: EditorGridScreen = EditorGridScreen(),
    ) : this(
        sessionManager = DocumentSessionManager(LavaEngine(InMemoryDurableStore())),
        storage = storage,
        initialScreen = initialScreen,
        dispatcher = Dispatchers.Default,
    )

    @AssistedFactory
    public fun interface Factory {
        public fun create(
            storage: WorkspaceGeometryStorage,
            initialScreen: EditorGridScreen,
        ): EditorGridPresenter
    }

    private val sessionHandles = mutableMapOf<String, DocumentSessionHandle>()

    override fun present(scope: CoroutineScope): StateFlow<EditorGridUiState> {
        val initialTab = if (initialScreen.initialRootId != null && initialScreen.initialDocId != null) {
            EditorTab(
                id = "tab-init",
                rootId = initialScreen.initialRootId,
                docId = initialScreen.initialDocId,
                title = initialScreen.initialDocId,
                isPreview = false,
            )
        } else null

        val initialLeaf = PaneNode.Leaf(
            id = "leaf-main",
            tabs = listOfNotNull(initialTab),
            activeTabId = initialTab?.id,
        )

        lateinit var stateFlow: MutableStateFlow<EditorGridUiState>

        suspend fun syncSessionHandles(allDocKeys: Set<Pair<String, String>>) {
            val manager = sessionManager
            // Acquire sessions for newly opened documents
            for ((rootId, docId) in allDocKeys) {
                val key = "$rootId:$docId"
                if (!sessionHandles.containsKey(key)) {
                    val handle = manager.acquireSession(rootId, docId)
                    sessionHandles[key] = handle
                }
            }
            // Release sessions for closed documents
            val currentKeys = allDocKeys.map { "${it.first}:${it.second}" }.toSet()
            val toRemove = sessionHandles.keys.filter { it !in currentKeys }
            for (key in toRemove) {
                sessionHandles.remove(key)?.close()
            }
        }

        fun extractAllDocKeys(rootPane: PaneNode, detached: List<DetachedWindow>): Set<Pair<String, String>> {
            val mainTabs = rootPane.allTabs()
            val detachedTabs = detached.flatMap { it.rootPane.allTabs() }
            return (mainTabs + detachedTabs).map { it.rootId to it.docId }.toSet()
        }

        val eventSink: (EditorGridUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                stateFlow.update { current ->
                    when (event) {
                        is EditorGridUiEvent.OpenTab -> {
                            val newTab = EditorTab(
                                id = "tab-${Random.nextLong().toString(16)}",
                                rootId = event.rootId,
                                docId = event.docId,
                                title = event.title,
                                isPreview = event.isPreview,
                                isPinned = event.isPinned,
                            )
                            val targetLeaf = event.leafId ?: current.activeLeafId ?: current.rootPane.allLeaves().firstOrNull()?.id
                            val updatedGrid = current.rootPane.openTab(newTab, targetLeaf)
                            val activeLeaf = updatedGrid.findLeafForDoc(event.rootId, event.docId)
                                ?: updatedGrid.findLeafContainingTab(newTab.id)
                                ?: updatedGrid.findLeaf(targetLeaf ?: "")
                                ?: updatedGrid.allLeaves().firstOrNull()
                            current.copy(
                                rootPane = updatedGrid,
                                activeLeafId = activeLeaf?.id,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                        is EditorGridUiEvent.CloseTab -> {
                            val updatedGrid = current.rootPane.closeTab(event.tabId)
                            val activeLeaf = updatedGrid.findLeaf(current.activeLeafId ?: "")
                                ?: updatedGrid.allLeaves().firstOrNull()
                            current.copy(
                                rootPane = updatedGrid,
                                activeLeafId = activeLeaf?.id,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                        is EditorGridUiEvent.SelectTab -> {
                            val updatedGrid = current.rootPane.selectTab(event.leafId, event.tabId)
                            val activeLeaf = updatedGrid.findLeaf(event.leafId)
                            current.copy(
                                rootPane = updatedGrid,
                                activeLeafId = event.leafId,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                        is EditorGridUiEvent.PinTab -> {
                            val updatedGrid = current.rootPane.pinTab(event.tabId)
                            val activeLeaf = updatedGrid.findLeaf(current.activeLeafId ?: "")
                                ?: updatedGrid.allLeaves().firstOrNull()
                            current.copy(
                                rootPane = updatedGrid,
                                activeLeafId = activeLeaf?.id,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                        is EditorGridUiEvent.UnpinTab -> {
                            val updatedGrid = current.rootPane.unpinTab(event.tabId)
                            val activeLeaf = updatedGrid.findLeaf(current.activeLeafId ?: "")
                                ?: updatedGrid.allLeaves().firstOrNull()
                            current.copy(
                                rootPane = updatedGrid,
                                activeLeafId = activeLeaf?.id,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                        is EditorGridUiEvent.SplitPane -> {
                            val targetLeaf = current.rootPane.findLeaf(event.leafId)
                            if (targetLeaf != null) {
                                val newLeaf = PaneNode.Leaf(
                                    tabs = emptyList(),
                                    activeTabId = null,
                                )
                                val updatedGrid = current.rootPane.splitLeaf(
                                    targetLeafId = event.leafId,
                                    orientation = event.orientation,
                                    newLeaf = newLeaf,
                                    positionFirst = false,
                                )
                                current.copy(rootPane = updatedGrid)
                            } else current
                        }
                        is EditorGridUiEvent.SetSplitRatio -> {
                            val updatedGrid = current.rootPane.setSplitRatio(event.splitId, event.ratio)
                            current.copy(rootPane = updatedGrid)
                        }
                        is EditorGridUiEvent.StartTabDrag -> {
                            current.copy(draggedTab = event.tab)
                        }
                        is EditorGridUiEvent.UpdateTabDrag -> {
                            current.copy(
                                hoveredLeafId = event.targetLeafId,
                                draggedTabQuadrant = event.quadrant,
                            )
                        }
                        is EditorGridUiEvent.EndTabDrag -> {
                            val tab = current.draggedTab
                            if (tab != null && event.targetLeafId != null && event.quadrant != null) {
                                val updatedGrid = current.rootPane.dockTab(
                                    sourceTabId = tab.id,
                                    targetLeafId = event.targetLeafId,
                                    quadrant = event.quadrant,
                                )
                                val activeLeaf = updatedGrid.findLeafContainingTab(tab.id)
                                current.copy(
                                    rootPane = updatedGrid,
                                    activeLeafId = activeLeaf?.id,
                                    activeTab = activeLeaf?.activeTab,
                                    draggedTab = null,
                                    draggedTabQuadrant = null,
                                    hoveredLeafId = null,
                                )
                            } else {
                                current.copy(
                                    draggedTab = null,
                                    draggedTabQuadrant = null,
                                    hoveredLeafId = null,
                                )
                            }
                        }
                        is EditorGridUiEvent.TearOffTab -> {
                            val (updatedGrid, detachedWindow) = current.rootPane.tearOffTab(event.tabId, event.bounds)
                            if (detachedWindow != null) {
                                val newDetached = current.detachedWindows + detachedWindow
                                val activeLeaf = updatedGrid.allLeaves().firstOrNull()
                                current.copy(
                                    rootPane = updatedGrid,
                                    detachedWindows = newDetached,
                                    activeLeafId = activeLeaf?.id,
                                    activeTab = activeLeaf?.activeTab,
                                )
                            } else current
                        }
                        is EditorGridUiEvent.CloseDetachedWindow -> {
                            val newDetached = current.detachedWindows.filter { it.windowId != event.windowId }
                            current.copy(detachedWindows = newDetached)
                        }
                        is EditorGridUiEvent.DockDetachedWindow -> {
                            val window = current.detachedWindows.firstOrNull { it.windowId == event.windowId }
                            if (window != null) {
                                val windowTabs = window.rootPane.allTabs()
                                var grid = current.rootPane
                                for (tab in windowTabs) {
                                    grid = grid.dockTab(tab, event.targetLeafId, event.quadrant)
                                }
                                val newDetached = current.detachedWindows.filter { it.windowId != event.windowId }
                                val activeLeaf = grid.findLeaf(event.targetLeafId) ?: grid.allLeaves().firstOrNull()
                                current.copy(
                                    rootPane = grid,
                                    detachedWindows = newDetached,
                                    activeLeafId = activeLeaf?.id,
                                    activeTab = activeLeaf?.activeTab,
                                )
                            } else current
                        }
                        is EditorGridUiEvent.RestoreGeometry -> {
                            val activeLeaf = event.geometry.rootPane.allLeaves().firstOrNull()
                            current.copy(
                                rootPane = event.geometry.rootPane,
                                detachedWindows = event.geometry.detachedWindows,
                                activeLeafId = activeLeaf?.id,
                                activeTab = activeLeaf?.activeTab,
                            )
                        }
                    }
                }

                // Update reference-counted session scoping across all open tabs
                val updated = stateFlow.value
                val allDocs = extractAllDocKeys(updated.rootPane, updated.detachedWindows)
                syncSessionHandles(allDocs)

                // Persist geometry
                storage.saveGeometry(
                    WorkspaceGeometry(
                        rootPane = updated.rootPane,
                        detachedWindows = updated.detachedWindows,
                    )
                )
            }
        }

        val initialActiveTab = initialLeaf.activeTab
        stateFlow = MutableStateFlow(
            EditorGridUiState(
                rootPane = initialLeaf,
                activeLeafId = initialLeaf.id,
                activeTab = initialActiveTab,
                detachedWindows = emptyList(),
                eventSink = eventSink,
            )
        )

        // Load persisted geometry on presenter initialization
        scope.launch(dispatcher) {
            val saved = storage.loadGeometry()
            if (saved != null) {
                eventSink(EditorGridUiEvent.RestoreGeometry(saved))
            } else if (initialTab != null) {
                syncSessionHandles(setOf(initialTab.rootId to initialTab.docId))
            }
        }

        return stateFlow.asStateFlow()
    }
}
