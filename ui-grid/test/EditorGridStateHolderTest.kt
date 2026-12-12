package io.github.ptitjes.lava.ui.grid

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.SplitOrientation
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometrySerializer
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

val EditorGridStateHolderTest by testSuite {
    testSuite("Workspace geometry serialization and round-trip") {
        test("serializes and deserializes complex BSP tree with detached windows.") {
            val leaf1 =
                PaneNode.Leaf(
                    id = "leaf-1",
                    tabs =
                        listOf(
                            EditorTab(
                                id = "t1",
                                rootId = RootId("r1"),
                                docId = DocId("d1"),
                                title = "Doc 1",
                                isPinned = true,
                            ),
                            EditorTab(
                                id = "t2",
                                rootId = RootId("r1"),
                                docId = DocId("d2"),
                                title = "Doc 2",
                                isPreview = true,
                            ),
                        ),
                    activeTabId = "t1",
                )
            val leaf2 =
                PaneNode.Leaf(
                    id = "leaf-2",
                    tabs =
                        listOf(
                            EditorTab(
                                id = "t3",
                                rootId = RootId("r2"),
                                docId = DocId("d3"),
                                title = "Doc 3",
                            )
                        ),
                    activeTabId = "t3",
                )

            val split =
                PaneNode.Split(
                    id = "split-1",
                    orientation = SplitOrientation.HORIZONTAL,
                    ratio = 0.45f,
                    first = leaf1,
                    second = leaf2,
                )

            val detached =
                listOf(
                    DetachedWindow(
                        id = "win-1",
                        title = "Floating Doc",
                        bounds = WindowBounds(100, 200, 800, 600),
                        rootPane =
                            PaneNode.Leaf(
                                id = "leaf-win",
                                tabs =
                                    listOf(
                                        EditorTab(
                                            id = "t4",
                                            rootId = RootId("r1"),
                                            docId = DocId("d4"),
                                            title = "Doc 4",
                                        )
                                    ),
                                activeTabId = "t4",
                            ),
                    )
                )

            val original = WorkbenchGeometry(rootPane = split, detachedWindows = detached)
            val json = WorkbenchGeometrySerializer.encode(original)
            val deserialized = WorkbenchGeometrySerializer.decode(json)

            assertEquals(original, deserialized)
        }
    }

    testSuite("EditorGridStateHolder retained operations and reference-counted session lifecycle") {
        test("manages split, tab, drag, detached windows, and reference-counted session acquisition/release") {
            val storage = InMemoryWorkbenchGeometryStorage()
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val initialTab =
                EditorTab(
                    id = "tab-init",
                    rootId = RootId("root-1"),
                    docId = DocId("DocInit.md"),
                    title = "DocInit.md",
                )
            val holder =
                EditorGridStateHolder(
                    initialTab = initialTab,
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    coroutineScope = scope,
                    initialScreenDoc = "root-1" to "DocInit.md",
                )

            // Verify initial state
            assertEquals("leaf-main", holder.activeLeafId)
            assertEquals(DocId("DocInit.md"), holder.activeTab?.docId)
            assertEquals(1, holder.rootPane.allTabs().size)

            // Session acquire & sync
            val lease = holder.acquireSession("root-1", "DocInit.md")
            assertNotNull(lease)
            assertEquals(DocId("DocInit.md"), lease.docId)

            // Open new tab
            holder.openTab(
                rootId = "root-1",
                docId = "DocSecond.md",
                title = "DocSecond.md",
            )
            assertEquals(2, holder.rootPane.allTabs().size)
            assertEquals(DocId("DocSecond.md"), holder.activeTab?.docId)

            // Pin and unpin tab
            val secondTabId = requireNotNull(holder.activeTab?.id)
            holder.pinTab(secondTabId)
            assertTrue(holder.rootPane.allTabs().first { it.id == secondTabId }.isPinned)
            holder.unpinTab(secondTabId)
            assertFalse(holder.rootPane.allTabs().first { it.id == secondTabId }.isPinned)

            // Select tab
            val firstLeafId = requireNotNull(holder.activeLeafId)
            holder.selectTab(firstLeafId, initialTab.id)
            assertEquals(initialTab.id, holder.activeTab?.id)

            // Focus pane
            holder.focusPane(firstLeafId)
            assertEquals(initialTab.id, holder.activeTab?.id)

            // Tab drag and drop into BOTTOM quadrant of firstLeafId
            val tabToDrag = holder.rootPane.allTabs().first { it.id == secondTabId }
            holder.startTabDrag(tabToDrag)
            assertNotNull(holder.tabDrag)
            assertEquals(tabToDrag.id, holder.tabDrag?.tab?.id)

            holder.updateTabDrag(firstLeafId, DockQuadrant.BOTTOM)
            assertEquals(DockQuadrant.BOTTOM, holder.tabDrag?.quadrant)
            assertEquals(firstLeafId, holder.tabDrag?.hoveredLeafId)

            holder.endTabDrag(firstLeafId, DockQuadrant.BOTTOM)
            assertNull(holder.tabDrag)
            assertEquals(2, holder.rootPane.allLeaves().size)
            val leafContainingTab =
                holder.rootPane.allLeaves().first { l -> l.tabs.any { it.id == secondTabId } }
            assertNotEquals(firstLeafId, leafContainingTab.id)

            // Set split ratio
            val splitNode = holder.rootPane as PaneNode.Split
            holder.setSplitRatio(splitNode.id, 0.7f)
            assertEquals(0.7f, (holder.rootPane as PaneNode.Split).ratio)

            // Tear off tab into detached window
            val detachedWin = holder.tearOffTab(secondTabId, WindowBounds(100, 100, 500, 400))
            assertNotNull(detachedWin)
            assertEquals(1, holder.detachedWindows.size)
            assertEquals(1, holder.rootPane.allTabs().size)

            // Re-dock detached window
            holder.dockDetachedWindow(detachedWin.windowId, firstLeafId, DockQuadrant.RIGHT)
            assertEquals(0, holder.detachedWindows.size)
            assertEquals(2, holder.rootPane.allTabs().size)

            // Close detached window test
            val win2 = holder.tearOffTab(secondTabId, WindowBounds(50, 50, 400, 300))
            assertNotNull(win2)
            assertEquals(1, holder.detachedWindows.size)
            holder.closeDetachedWindow(win2.windowId)
            assertEquals(0, holder.detachedWindows.size)

            // Close tab
            holder.closeTab(initialTab.id)
            assertEquals(0, holder.rootPane.allTabs().size)

            // Release session
            holder.releaseSession("root-1", "DocInit.md")

            // Release all sessions
            holder.releaseAllSessions()
        }
    }
}
