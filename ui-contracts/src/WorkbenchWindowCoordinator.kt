@file:Suppress("TooManyFunctions")

package io.github.ptitjes.lava.ui.contracts

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.settings.ThemeMode
import kotlinx.coroutines.flow.StateFlow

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
    )

    public fun closeTab(tabId: String, windowId: String? = null)

    public fun activateTab(tabId: String, windowId: String? = null)

    public fun activateLeaf(leafId: String)

    public fun closeLeaf(leafId: String)

    public fun splitPane(
        sourceLeafId: String,
        orientation: SplitOrientation,
        activeTabId: String? = null,
    )

    public fun moveTab(tabId: String, targetLeafId: String, targetIndex: Int? = null)

    public fun setTabPinned(tabId: String, isPinned: Boolean)

    public fun setTabPreview(tabId: String, isPreview: Boolean)

    public fun detachTab(tabId: String, initialBounds: WindowBounds? = null)

    public fun attachWindow(windowId: String, targetLeafId: String? = null)

    public fun closeDetachedWindow(windowId: String)

    public fun updatePaneFraction(splitId: String, fraction: Float)

    public fun dockPane(sourceLeafId: String, quadrant: DockQuadrant)

    public fun isDocOpen(docId: DocId): Boolean

    override fun close() {}
}
