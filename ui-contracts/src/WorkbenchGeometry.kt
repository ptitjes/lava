@file:Suppress("TooManyFunctions", "LongMethod", "CyclomaticComplexMethod")

package io.github.ptitjes.lava.ui.contracts

import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.settings.ThemeMode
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
            val updatedTab =
                if (!tab.isPreview && existing.isPreview) existing.copy(isPreview = false)
                else existing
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

        // Add new tab to end of tab list
        val updatedTabs = leaf.tabs + tab
        leaf.copy(tabs = updatedTabs, activeTabId = tab.id)
    }
}

/** Close a tab by its [tabId]. Prunes empty panes and returns normalized BSP tree. */
public fun PaneNode.closeTab(tabId: String): PaneNode? {
    val pruned = transformLeaves { leaf ->
        val filtered = leaf.tabs.filterNot { it.id == tabId }
        if (filtered.size == leaf.tabs.size) return@transformLeaves leaf
        val newActiveId =
            if (leaf.activeTabId == tabId) {
                val closedIndex = leaf.tabs.indexOfFirst { it.id == tabId }
                if (filtered.isEmpty()) {
                    null
                } else {
                    val nextIndex = closedIndex.coerceAtMost(filtered.size - 1)
                    filtered[nextIndex].id
                }
            } else {
                leaf.activeTabId
            }
        leaf.copy(tabs = filtered, activeTabId = newActiveId)
    }
    return pruned.normalize()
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

/** Set the pinned state of a tab. */
public fun PaneNode.setTabPinned(tabId: String, isPinned: Boolean): PaneNode {
    return transformLeaves { leaf ->
        val updatedTabs =
            leaf.tabs.map { tab ->
                if (tab.id == tabId) tab.copy(isPinned = isPinned, isPreview = false) else tab
            }
        leaf.copy(tabs = updatedTabs)
    }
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

/**
 * Split a leaf pane into two, moving the active tab (or specified [activeTabId]) into the new
 * partition.
 */
public fun PaneNode.splitLeaf(
    leafId: String,
    orientation: SplitOrientation,
    activeTabId: String? = null,
): PaneNode {
    return transformNode { node ->
        if (node is PaneNode.Leaf && node.id == leafId) {
            val targetTabId = activeTabId ?: node.activeTabId
            val movingTab = node.tabs.firstOrNull { it.id == targetTabId }

            if (movingTab != null && node.tabs.size > 1) {
                // Split tab into new leaf
                val remainingTabs = node.tabs.filterNot { it.id == movingTab.id }
                val newFirstLeaf =
                    node.copy(
                        tabs = remainingTabs,
                        activeTabId = remainingTabs.firstOrNull()?.id,
                    )
                val newSecondLeaf =
                    PaneNode.Leaf(
                        id = generatePaneId(),
                        tabs = listOf(movingTab),
                        activeTabId = movingTab.id,
                    )
                PaneNode.Split(
                    orientation = orientation,
                    ratio = 0.5f,
                    first = newFirstLeaf,
                    second = newSecondLeaf,
                )
            } else {
                // Clone the leaf or create empty counterpart
                val newSecondLeaf =
                    PaneNode.Leaf(
                        id = generatePaneId(),
                        tabs = emptyList(),
                        activeTabId = null,
                    )
                PaneNode.Split(
                    orientation = orientation,
                    ratio = 0.5f,
                    first = node,
                    second = newSecondLeaf,
                )
            }
        } else {
            node
        }
    } ?: this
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

    return withTab.normalize() ?: this
}

/** Update the split ratio of a specific [Split] node. */
public fun PaneNode.updateRatio(splitId: String, ratio: Float): PaneNode {
    return transformNode { node ->
        if (node is PaneNode.Split && node.id == splitId) {
            node.copy(ratio = ratio.coerceIn(0.1f, 0.9f))
        } else {
            node
        }
    } ?: this
}

/** Dock a pane to a quadrant of [targetLeafId], splitting the leaf if necessary. */
public fun PaneNode.dockPane(
    sourceLeafId: String,
    targetLeafId: String,
    quadrant: DockQuadrant,
): PaneNode {
    if (sourceLeafId == targetLeafId && quadrant == DockQuadrant.CENTER) return this

    val sourceLeaf = findLeaf(sourceLeafId) ?: return this

    when (quadrant) {
        DockQuadrant.CENTER -> {
            // Merge all tabs from source into target
            val sourceTabs = sourceLeaf.tabs
            val withoutSource = removeLeaf(sourceLeafId) ?: return this
            return withoutSource.transformLeaves { leaf ->
                if (leaf.id == targetLeafId) {
                    val merged = leaf.tabs + sourceTabs
                    leaf.copy(
                        tabs = merged,
                        activeTabId = sourceTabs.lastOrNull()?.id ?: leaf.activeTabId,
                    )
                } else {
                    leaf
                }
            }
        }
        DockQuadrant.LEFT,
        DockQuadrant.RIGHT,
        DockQuadrant.TOP,
        DockQuadrant.BOTTOM -> {
            val orientation =
                if (quadrant == DockQuadrant.LEFT || quadrant == DockQuadrant.RIGHT) {
                    SplitOrientation.HORIZONTAL
                } else {
                    SplitOrientation.VERTICAL
                }
            val isFirst = quadrant == DockQuadrant.LEFT || quadrant == DockQuadrant.TOP

            val withoutSource = removeLeaf(sourceLeafId) ?: return this
            return withoutSource.transformNode { node ->
                if (node is PaneNode.Leaf && node.id == targetLeafId) {
                    val first = if (isFirst) sourceLeaf else node
                    val second = if (isFirst) node else sourceLeaf
                    PaneNode.Split(
                        orientation = orientation,
                        ratio = 0.5f,
                        first = first,
                        second = second,
                    )
                } else {
                    node
                }
            } ?: this
        }
    }
}

/** Remove an entire leaf from the BSP tree and normalize. */
public fun PaneNode.removeLeaf(leafId: String): PaneNode? {
    return transformNode { node ->
        when (node) {
            is PaneNode.Leaf -> if (node.id == leafId) null else node
            is PaneNode.Split -> node
        }
    }
        ?.normalize()
}

/**
 * Normalizes a BSP tree by pruning empty branches and elevating single child splits. Returns `null`
 * if the entire tree is empty.
 */
public fun PaneNode.normalize(): PaneNode? {
    return when (this) {
        is PaneNode.Leaf -> {
            this
        }
        is PaneNode.Split -> {
            val normFirst = first.normalize()
            val normSecond = second.normalize()
            when {
                normFirst == null && normSecond == null -> null
                normFirst == null -> normSecond
                normSecond == null -> normFirst
                else -> this.copy(first = normFirst, second = normSecond)
            }
        }
    }
}

/** Transform all leaves in the tree using the provided [transform] function. */
public fun PaneNode.transformLeaves(transform: (PaneNode.Leaf) -> PaneNode.Leaf): PaneNode {
    return when (this) {
        is PaneNode.Leaf -> transform(this)
        is PaneNode.Split ->
            this.copy(
                first = first.transformLeaves(transform),
                second = second.transformLeaves(transform),
            )
    }
}

/** Transform nodes in a bottom-up post-order traversal. */
public fun PaneNode.transformNode(transform: (PaneNode) -> PaneNode?): PaneNode? {
    val transformedChildren =
        when (this) {
            is PaneNode.Leaf -> this
            is PaneNode.Split -> {
                val newFirst = first.transformNode(transform)
                val newSecond = second.transformNode(transform)
                if (newFirst == null && newSecond == null) {
                    null
                } else if (newFirst == null) {
                    newSecond
                } else if (newSecond == null) {
                    newFirst
                } else {
                    this.copy(first = newFirst, second = newSecond)
                }
            }
        }
    return transformedChildren?.let(transform)
}
