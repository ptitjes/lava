@file:Suppress("TooManyFunctions", "LongMethod", "CyclomaticComplexMethod")

package io.github.ptitjes.lava.ui.contracts

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.ThemeMode
import kotlin.random.Random
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Orientation for binary space partitioning split nodes. */
@Serializable
public enum class SplitOrientation {
    HORIZONTAL, // Side-by-side (left / right)
    VERTICAL, // Stacked (top / bottom)
}

/** Visual quadrant docking targets for drag-and-drop tab rearrangement. */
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
 * @property docTypeId Optional document type identifier used for icon rendering
 * @property isPinned Whether the tab is permanently pinned
 * @property isPreview Whether the tab is a transient single-click preview
 */
@Serializable
public data class EditorTab(
    val id: String,
    val rootId: RootId,
    val docId: DocId,
    val title: String,
    val isPinned: Boolean = false,
    val isPreview: Boolean = false,
    val docTypeId: String? = null,
)

/** Binary Space Partitioning (BSP) tree node representing the editor layout. */
@Serializable
public sealed interface PaneNode {
    public val id: String

    /** A leaf container holding a stack of editor tabs. */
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

    /** A binary split dividing screen real estate between two sub-panes. */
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

/** Window position and dimensions for desktop windowing. */
@Serializable
public data class WindowBounds(
    val x: Int = 100,
    val y: Int = 100,
    val width: Int = 1200,
    val height: Int = 800,
)

/** Representation of an independent secondary editor window torn off from the main grid. */
@Serializable
public data class DetachedWindow(
    val id: String = generateWindowId(),
    val bounds: WindowBounds = WindowBounds(),
    val rootPane: PaneNode,
    val title: String = "Editor Window",
) {
    public val windowId: String
        get() = id
}

/** Complete serializable snapshot of the editor workspace layout. */
@Serializable
public data class WorkbenchGeometry(
    val rootPane: PaneNode,
    val activeLeafId: String? = null,
    val activeTabId: String? = null,
    val detachedWindows: List<DetachedWindow> = emptyList(),
    val sidebarWidth: Float = 240f,
    val inspectorWidth: Float = 280f,
    val isSidebarVisible: Boolean = true,
    val isInspectorVisible: Boolean = false,
    val mainWindowBounds: WindowBounds = WindowBounds(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)

/** Persistence interface for saving and loading [WorkbenchGeometry]. */
public interface WorkbenchGeometryStorage {
    public suspend fun loadGeometry(): WorkbenchGeometry?

    public suspend fun saveGeometry(geometry: WorkbenchGeometry)
}

/** In-memory implementation of [WorkbenchGeometryStorage] for testing and non-file environments. */
public class InMemoryWorkbenchGeometryStorage(
    private var initialGeometry: WorkbenchGeometry? = null,
) : WorkbenchGeometryStorage {
    override suspend fun loadGeometry(): WorkbenchGeometry? = initialGeometry

    override suspend fun saveGeometry(geometry: WorkbenchGeometry) {
        initialGeometry = geometry
    }
}

/** JSON serialization helper for [WorkbenchGeometry]. */
public object WorkbenchGeometrySerializer {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    public fun encode(geometry: WorkbenchGeometry): String = json.encodeToString(geometry)

    public fun decode(jsonString: String): WorkbenchGeometry = json.decodeFromString(jsonString)
}

public fun generatePaneId(): String = "pane-${Random.nextLong().toString(16)}"

public fun generateWindowId(): String = "win-${Random.nextLong().toString(16)}"

// =========================================================================
// Pure Functional Operations on BSP Trees (PaneNode)
// =========================================================================

public fun PaneNode.allLeaves(): List<PaneNode.Leaf> =
    when (this) {
        is PaneNode.Leaf -> listOf(this)
        is PaneNode.Split -> first.allLeaves() + second.allLeaves()
    }

public fun PaneNode.allTabs(): List<EditorTab> = allLeaves().flatMap { it.tabs }

public fun PaneNode.allDocIds(): Set<DocId> = allTabs().map { it.docId }.toSet()

public fun PaneNode.findLeaf(leafId: String): PaneNode.Leaf? =
    when (this) {
        is PaneNode.Leaf -> if (id == leafId) this else null
        is PaneNode.Split -> first.findLeaf(leafId) ?: second.findLeaf(leafId)
    }

public fun PaneNode.findLeafContainingTab(tabId: String): PaneNode.Leaf? =
    when (this) {
        is PaneNode.Leaf -> if (tabs.any { it.id == tabId }) this else null
        is PaneNode.Split ->
            first.findLeafContainingTab(tabId) ?: second.findLeafContainingTab(tabId)
    }

public fun PaneNode.findLeafForDoc(rootId: RootId, docId: DocId): PaneNode.Leaf? =
    when (this) {
        is PaneNode.Leaf ->
            if (tabs.any { it.rootId == rootId && it.docId == docId }) this else null
        is PaneNode.Split ->
            first.findLeafForDoc(rootId, docId) ?: second.findLeafForDoc(rootId, docId)
    }

/**
 * Open a tab within the BSP tree.
 *
 * If [inLeafId] is specified, targets that leaf; otherwise targets the first available leaf. If a
 * tab for the same [docId] and [rootId] already exists in the target leaf, it is activated. If
 * [isPreview] is true and a transient preview tab exists in the target leaf, it is replaced.
 */
public fun PaneNode.openTab(
    tab: EditorTab,
    inLeafId: String? = null,
): PaneNode {
    return transformLeaves { leaf ->
        val isTarget = if (inLeafId != null) leaf.id == inLeafId else true
        if (!isTarget && inLeafId != null) return@transformLeaves leaf

        val existingIndex =
            leaf.tabs.indexOfFirst { it.rootId == tab.rootId && it.docId == tab.docId }
        if (existingIndex >= 0) {
            // Tab already present, activate it
            val existing = leaf.tabs[existingIndex]
            val resolvedDocTypeId = tab.docTypeId ?: existing.docTypeId
            val updatedTab =
                existing.copy(
                    isPreview = if (!tab.isPreview) false else existing.isPreview,
                    docTypeId = resolvedDocTypeId,
                )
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
 * If the leaf becomes empty, and the leaf is a branch in a Split, the split is collapsed and
 * replaced by the sibling branch.
 */
public fun PaneNode.closeTab(tabId: String): PaneNode {
    val transformed = transformLeaves { leaf ->
        if (leaf.tabs.none { it.id == tabId }) return@transformLeaves leaf
        val newTabs = leaf.tabs.filter { it.id != tabId }
        val newActiveId =
            if (leaf.activeTabId == tabId) {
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

/** Close all tabs across all leaves except [keepTabId]. */
public fun PaneNode.closeOtherTabs(keepTabId: String): PaneNode {
    val transformed = transformLeaves { leaf ->
        if (leaf.tabs.any { it.id == keepTabId }) {
            val remainingTabs = leaf.tabs.filter { it.id == keepTabId }
            leaf.copy(tabs = remainingTabs, activeTabId = keepTabId)
        } else {
            leaf.copy(tabs = emptyList(), activeTabId = null)
        }
    }
    return transformed.pruneEmptyLeaves()
}

/** Close all tabs across all leaves. */
public fun PaneNode.closeAllTabs(): PaneNode {
    val transformed = transformLeaves { leaf ->
        leaf.copy(tabs = emptyList(), activeTabId = null)
    }
    return transformed.pruneEmptyLeaves()
}

/** Select / focus a tab within a leaf pane. */
public fun PaneNode.selectTab(leafId: String, tabId: String): PaneNode {
    return transformLeaves { leaf ->
        if (leaf.id == leafId && leaf.tabs.any { it.id == tabId }) {
            leaf.copy(activeTabId = tabId)
        } else {
            leaf
        }
    }
}

/** Activate a tab within its containing leaf. */
public fun PaneNode.activateTab(tabId: String): PaneNode {
    return transformLeaves { leaf ->
        if (leaf.tabs.any { it.id == tabId }) {
            leaf.copy(activeTabId = tabId)
        } else {
            leaf
        }
    }
}

/** Pin an active or preview tab, making it permanent. */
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

/** Unpin a pinned tab. */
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

/** Set the pinned state of a tab. */
public fun PaneNode.setTabPinned(tabId: String, isPinned: Boolean): PaneNode {
    return if (isPinned) pinTab(tabId) else unpinTab(tabId)
}

/** Set the preview state of a tab. */
public fun PaneNode.setTabPreview(tabId: String, isPreview: Boolean): PaneNode {
    return transformLeaves { leaf ->
        val updatedTabs =
            leaf.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(isPreview = isPreview) else tab
            }
        leaf.copy(tabs = updatedTabs)
    }
}

/** Update the display title of all tabs matching ([rootId], [docId]). */
public fun PaneNode.updateTabTitle(rootId: RootId, docId: DocId, newTitle: String): PaneNode {
    return transformLeaves { leaf ->
        var changed = false
        val updatedTabs =
            leaf.tabs.map { tab ->
                if (tab.rootId == rootId && tab.docId == docId && tab.title != newTitle) {
                    changed = true
                    tab.copy(title = newTitle)
                } else {
                    tab
                }
            }
        if (changed) leaf.copy(tabs = updatedTabs) else leaf
    }
}

/** Update the document type ID of all tabs matching ([rootId], [docId]). */
public fun PaneNode.updateTabDocTypeId(
    rootId: RootId,
    docId: DocId,
    docTypeId: String,
): PaneNode {
    return transformLeaves { leaf ->
        var changed = false
        val updatedTabs =
            leaf.tabs.map { tab ->
                if (tab.rootId == rootId && tab.docId == docId && tab.docTypeId != docTypeId) {
                    changed = true
                    tab.copy(docTypeId = docTypeId)
                } else {
                    tab
                }
            }
        if (changed) leaf.copy(tabs = updatedTabs) else leaf
    }
}

/** Split a leaf pane either horizontally or vertically. */
public fun PaneNode.splitLeaf(
    targetLeafId: String,
    orientation: SplitOrientation,
    newLeaf: PaneNode.Leaf = PaneNode.Leaf(),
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

/** Split a leaf pane, moving the specified [activeTabId] into the new partition. */
public fun PaneNode.splitLeaf(
    leafId: String,
    orientation: SplitOrientation,
    activeTabId: String?,
): PaneNode {
    val leaf = findLeaf(leafId) ?: return this
    val targetTabId = activeTabId ?: leaf.activeTabId
    val movingTab = leaf.tabs.firstOrNull { it.id == targetTabId }
    if (movingTab != null && leaf.tabs.size > 1) {
        val remainingTabs = leaf.tabs.filterNot { it.id == movingTab.id }
        val newFirstLeaf =
            leaf.copy(
                tabs = remainingTabs,
                activeTabId = remainingTabs.firstOrNull()?.id,
            )
        val newSecondLeaf =
            PaneNode.Leaf(
                id = generatePaneId(),
                tabs = listOf(movingTab),
                activeTabId = movingTab.id,
            )
        return transformLeaves { l ->
            if (l.id == leafId) newFirstLeaf else l
        }
            .let { tree ->
                when (tree) {
                    is PaneNode.Leaf ->
                        if (tree.id == newFirstLeaf.id) {
                            PaneNode.Split(
                                orientation = orientation,
                                ratio = 0.5f,
                                first = newFirstLeaf,
                                second = newSecondLeaf,
                            )
                        } else tree
                    is PaneNode.Split -> tree.splitLeaf(newFirstLeaf.id, orientation, newSecondLeaf)
                }
            }
    } else {
        return splitLeaf(
            targetLeafId = leafId,
            orientation = orientation,
            newLeaf = PaneNode.Leaf(),
        )
    }
}

/** Update the split ratio of a split node. */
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

public fun PaneNode.updateRatio(splitId: String, ratio: Float): PaneNode =
    setSplitRatio(splitId, ratio)

private fun PaneNode.removeTabWithoutPruning(tabId: String): PaneNode {
    return transformLeaves { leaf ->
        if (leaf.tabs.none { it.id == tabId }) return@transformLeaves leaf
        val newTabs = leaf.tabs.filter { it.id != tabId }
        val newActiveId =
            if (leaf.activeTabId == tabId) {
                val closedIndex = leaf.tabs.indexOfFirst { it.id == tabId }
                val nextTab = newTabs.getOrNull(closedIndex.coerceAtMost(newTabs.lastIndex))
                nextTab?.id
            } else {
                leaf.activeTabId
            }
        leaf.copy(tabs = newTabs, activeTabId = newActiveId)
    }
}

/** Move a tab from its current leaf to [targetLeafId] at optional [targetIndex]. */
public fun PaneNode.moveTab(
    tabId: String,
    targetLeafId: String,
    targetIndex: Int? = null,
): PaneNode {
    var extractedTab: EditorTab? = null

    // First remove the tab
    val withoutTab = transformLeaves { leaf ->
        val tab = leaf.tabs.firstOrNull { it.id == tabId }
        if (tab != null) {
            extractedTab = tab
            val remaining = leaf.tabs.filterNot { it.id == tabId }
            val nextActiveId =
                if (leaf.activeTabId == tabId) remaining.firstOrNull()?.id else leaf.activeTabId
            leaf.copy(tabs = remaining, activeTabId = nextActiveId)
        } else {
            leaf
        }
    }

    val tabToInsert = extractedTab ?: return this

    // Then insert into target leaf
    val withTab = withoutTab.transformLeaves { leaf ->
        if (leaf.id == targetLeafId) {
            val updatedTabs = leaf.tabs.toMutableList()
            val insertAt = targetIndex?.coerceIn(0, updatedTabs.size) ?: updatedTabs.size
            updatedTabs.add(insertAt, tabToInsert)
            leaf.copy(tabs = updatedTabs, activeTabId = tabToInsert.id)
        } else {
            leaf
        }
    }

    return withTab.pruneEmptyLeaves()
}

/**
 * Dock an [EditorTab] into a target leaf using visual quadrant docking.
 *
 * - [DockQuadrant.CENTER]: Appends/activates tab into target leaf (or deduplicates if already
 *   present).
 * - [DockQuadrant.LEFT] / [DockQuadrant.RIGHT]: Splits target leaf horizontally.
 * - [DockQuadrant.TOP] / [DockQuadrant.BOTTOM]: Splits target leaf vertically.
 */
public fun PaneNode.dockTab(
    tab: EditorTab,
    targetLeafId: String,
    quadrant: DockQuadrant,
): PaneNode {
    val target = findLeaf(targetLeafId) ?: allLeaves().firstOrNull() ?: return this
    val sourceLeaf = findLeafContainingTab(tab.id)

    // Prevent no-op self-split when a single-tab leaf is dropped onto itself in a split quadrant
    if (sourceLeaf?.id == target.id) {
        if (sourceLeaf.tabs.size <= 1) {
            return if (quadrant == DockQuadrant.CENTER) {
                selectTab(target.id, tab.id)
            } else {
                this
            }
        }
        if (quadrant == DockQuadrant.CENTER) {
            return selectTab(target.id, tab.id)
        }
    }

    val treeWithoutSource =
        if (sourceLeaf != null) {
            removeTabWithoutPruning(tab.id)
        } else {
            this
        }

    val dockedTree =
        when (quadrant) {
            DockQuadrant.CENTER -> {
                treeWithoutSource.transformLeaves { leaf ->
                    if (leaf.id == target.id) {
                        val existingTab =
                            leaf.tabs.firstOrNull {
                                it.rootId == tab.rootId && it.docId == tab.docId
                            }
                        if (existingTab != null) {
                            leaf.copy(activeTabId = existingTab.id)
                        } else {
                            val newTabs = leaf.tabs + tab
                            leaf.copy(tabs = newTabs, activeTabId = tab.id)
                        }
                    } else {
                        leaf
                    }
                }
            }
            DockQuadrant.LEFT -> {
                val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
                treeWithoutSource.splitLeaf(
                    target.id,
                    SplitOrientation.HORIZONTAL,
                    newLeaf,
                    positionFirst = true,
                )
            }
            DockQuadrant.RIGHT -> {
                val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
                treeWithoutSource.splitLeaf(
                    target.id,
                    SplitOrientation.HORIZONTAL,
                    newLeaf,
                    positionFirst = false,
                )
            }
            DockQuadrant.TOP -> {
                val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
                treeWithoutSource.splitLeaf(
                    target.id,
                    SplitOrientation.VERTICAL,
                    newLeaf,
                    positionFirst = true,
                )
            }
            DockQuadrant.BOTTOM -> {
                val newLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
                treeWithoutSource.splitLeaf(
                    target.id,
                    SplitOrientation.VERTICAL,
                    newLeaf,
                    positionFirst = false,
                )
            }
        }

    return dockedTree.pruneEmptyLeaves()
}

/** Dock a tab by identifier into a target leaf using visual quadrant docking. */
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

/** Tear off a tab from the main editor grid into a new detached window. */
public fun PaneNode.tearOffTab(
    tabId: String,
    bounds: WindowBounds = WindowBounds(),
): Pair<PaneNode, DetachedWindow?> {
    val sourceLeaf = findLeafContainingTab(tabId) ?: return this to null
    val tab = sourceLeaf.tabs.firstOrNull { it.id == tabId } ?: return this to null

    val newGrid = closeTab(tabId)
    val detachedLeaf = PaneNode.Leaf(tabs = listOf(tab), activeTabId = tab.id)
    val detachedWindow =
        DetachedWindow(
            bounds = bounds,
            rootPane = detachedLeaf,
            title = tab.title,
        )
    return newGrid to detachedWindow
}

private fun PaneNode.transformLeaves(fn: (PaneNode.Leaf) -> PaneNode.Leaf): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> fn(this)
        is PaneNode.Split ->
            copy(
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
