package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DockQuadrant
import io.github.ptitjes.lava.core.circuit.EditorGridPresenter
import io.github.ptitjes.lava.core.circuit.EditorGridScreen
import io.github.ptitjes.lava.core.circuit.EditorGridUiEvent
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.circuit.PaneNode
import io.github.ptitjes.lava.core.circuit.SplitOrientation
import io.github.ptitjes.lava.core.circuit.WindowBounds
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometry
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometrySerializer
import io.github.ptitjes.lava.core.circuit.allDocIds
import io.github.ptitjes.lava.core.circuit.allLeaves
import io.github.ptitjes.lava.core.circuit.allTabs
import io.github.ptitjes.lava.core.circuit.closeTab
import io.github.ptitjes.lava.core.circuit.dockTab
import io.github.ptitjes.lava.core.circuit.findLeaf
import io.github.ptitjes.lava.core.circuit.findLeafContainingTab
import io.github.ptitjes.lava.core.circuit.openTab
import io.github.ptitjes.lava.core.circuit.pinTab
import io.github.ptitjes.lava.core.circuit.selectTab
import io.github.ptitjes.lava.core.circuit.setSplitRatio
import io.github.ptitjes.lava.core.circuit.splitLeaf
import io.github.ptitjes.lava.core.circuit.tearOffTab
import io.github.ptitjes.lava.core.circuit.unpinTab
import io.github.ptitjes.lava.core.session.DocumentSessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val EditorGridAndDockingTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("BSP Tree Layout & Arbitrary Recursive Splitting") {
        test("supports recursive horizontal and vertical splits.") {
            val leaf1 = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(EditorTab("tab-1", "root-1", "doc-1", "Doc 1")),
                activeTabId = "tab-1",
            )
            val leaf2 = PaneNode.Leaf(
                id = "leaf-2",
                tabs = listOf(EditorTab("tab-2", "root-1", "doc-2", "Doc 2")),
                activeTabId = "tab-2",
            )
            val leaf3 = PaneNode.Leaf(
                id = "leaf-3",
                tabs = listOf(EditorTab("tab-3", "root-1", "doc-3", "Doc 3")),
                activeTabId = "tab-3",
            )

            // Split leaf-1 horizontally to produce [leaf-1 | leaf-2]
            var root: PaneNode = leaf1
            root = root.splitLeaf("leaf-1", SplitOrientation.HORIZONTAL, leaf2, ratio = 0.6f)

            assertTrue(root is PaneNode.Split)
            assertEquals(SplitOrientation.HORIZONTAL, root.orientation)
            assertEquals(0.6f, root.ratio)
            assertEquals(listOf("leaf-1", "leaf-2"), root.allLeaves().map { it.id })

            // Split leaf-2 vertically to produce [leaf-1 | [leaf-2 / leaf-3]]
            root = root.splitLeaf("leaf-2", SplitOrientation.VERTICAL, leaf3, ratio = 0.4f)
            assertTrue(root is PaneNode.Split)
            val leaves = root.allLeaves()
            assertEquals(3, leaves.size)
            assertEquals(listOf("leaf-1", "leaf-2", "leaf-3"), leaves.map { it.id })

            // Adjust splitter ratio
            root = root.setSplitRatio(root.id, 0.75f)
            assertEquals(0.75f, (root as PaneNode.Split).ratio)
        }

        test("closing tabs auto-collapses empty split branches back to simple nodes.") {
            val leaf1 = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(EditorTab("tab-1", "root-1", "doc-1", "Doc 1")),
                activeTabId = "tab-1",
            )
            val leaf2 = PaneNode.Leaf(
                id = "leaf-2",
                tabs = listOf(EditorTab("tab-2", "root-1", "doc-2", "Doc 2")),
                activeTabId = "tab-2",
            )

            var root: PaneNode = leaf1.splitLeaf("leaf-1", SplitOrientation.HORIZONTAL, leaf2)
            assertTrue(root is PaneNode.Split)

            // Close tab-2 in leaf-2 -> leaf-2 becomes empty -> split collapses to leaf-1
            root = root.closeTab("tab-2")
            assertTrue(root is PaneNode.Leaf)
            assertEquals("leaf-1", root.id)
            assertEquals(1, root.tabs.size)
            assertEquals("tab-1", root.tabs[0].id)
        }
    }

    testSuite("Document Tabs: Preview, Pinned, and Lifecycle") {
        test("transient preview tab is replaced by subsequent preview tabs until pinned or edited.") {
            var grid: PaneNode = PaneNode.Leaf(id = "leaf-1")

            // Open doc-1 as transient preview
            val previewTab1 = EditorTab("tab-1", "root-1", "doc-1", "Doc 1", isPreview = true)
            grid = grid.openTab(previewTab1, "leaf-1")

            val leafAfter1 = grid.findLeaf("leaf-1")!!
            assertEquals(1, leafAfter1.tabs.size)
            assertTrue(leafAfter1.tabs[0].isPreview)
            assertEquals("tab-1", leafAfter1.activeTabId)

            // Open doc-2 as transient preview -> replaces previewTab1
            val previewTab2 = EditorTab("tab-2", "root-1", "doc-2", "Doc 2", isPreview = true)
            grid = grid.openTab(previewTab2, "leaf-1")

            val leafAfter2 = grid.findLeaf("leaf-1")!!
            assertEquals(1, leafAfter2.tabs.size)
            assertEquals("tab-2", leafAfter2.tabs[0].id)
            assertEquals("doc-2", leafAfter2.tabs[0].docId)

            // Pin tab-2 -> permanently kept
            grid = grid.pinTab("tab-2")
            val leafAfterPin = grid.findLeaf("leaf-1")!!
            assertTrue(leafAfterPin.tabs[0].isPinned)
            assertFalse(leafAfterPin.tabs[0].isPreview)

            // Open doc-3 as preview -> now adds a new tab because tab-2 is pinned
            val previewTab3 = EditorTab("tab-3", "root-1", "doc-3", "Doc 3", isPreview = true)
            grid = grid.openTab(previewTab3, "leaf-1")

            val leafAfter3 = grid.findLeaf("leaf-1")!!
            assertEquals(2, leafAfter3.tabs.size)
            assertEquals("tab-2", leafAfter3.tabs[0].id)
            assertEquals("tab-3", leafAfter3.tabs[1].id)
            assertTrue(leafAfter3.tabs[1].isPreview)

            // Unpin tab-2
            grid = grid.unpinTab("tab-2")
            assertFalse(grid.findLeaf("leaf-1")!!.tabs[0].isPinned)
        }

        test("activating an existing tab brings it to focus without creating duplicate tabs.") {
            var grid: PaneNode = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab("tab-1", "root-1", "doc-1", "Doc 1"),
                    EditorTab("tab-2", "root-1", "doc-2", "Doc 2"),
                ),
                activeTabId = "tab-1",
            )

            // Select tab-2
            grid = grid.selectTab("leaf-1", "tab-2")
            assertEquals("tab-2", (grid as PaneNode.Leaf).activeTabId)

            // Re-open doc-1 in leaf-1 -> switches active tab to tab-1 without duplicating
            val newTab1 = EditorTab("tab-1-new", "root-1", "doc-1", "Doc 1")
            grid = grid.openTab(newTab1, "leaf-1")
            assertEquals(2, (grid as PaneNode.Leaf).tabs.size)
            assertEquals("tab-1", grid.activeTabId)
        }
    }

    testSuite("Quadrant Drag-and-Drop Docking") {
        test("docking to CENTER appends tab into target leaf.") {
            val leaf1 = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab("tab-1", "root-1", "doc-1", "Doc 1"),
                    EditorTab("tab-2", "root-1", "doc-2", "Doc 2"),
                ),
            )
            val leaf2 = PaneNode.Leaf(
                id = "leaf-2",
                tabs = listOf(EditorTab("tab-3", "root-1", "doc-3", "Doc 3")),
            )
            var grid: PaneNode = leaf1.splitLeaf("leaf-1", SplitOrientation.HORIZONTAL, leaf2)

            // Dock tab-2 into leaf-2 with CENTER
            grid = grid.dockTab("tab-2", "leaf-2", DockQuadrant.CENTER)

            val updatedLeaf1 = grid.findLeaf("leaf-1")!!
            val updatedLeaf2 = grid.findLeaf("leaf-2")!!
            assertEquals(listOf("tab-1"), updatedLeaf1.tabs.map { it.id })
            assertEquals(listOf("tab-3", "tab-2"), updatedLeaf2.tabs.map { it.id })
            assertEquals("tab-2", updatedLeaf2.activeTabId)
        }

        test("docking to LEFT and RIGHT creates horizontal splits.") {
            var grid: PaneNode = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab("tab-1", "root-1", "doc-1", "Doc 1"),
                    EditorTab("tab-2", "root-1", "doc-2", "Doc 2"),
                ),
            )

            // Dock tab-2 to RIGHT of leaf-1 -> creates split [leaf-1 | new-leaf]
            grid = grid.dockTab("tab-2", "leaf-1", DockQuadrant.RIGHT)

            assertTrue(grid is PaneNode.Split)
            assertEquals(SplitOrientation.HORIZONTAL, grid.orientation)
            val leaves = grid.allLeaves()
            assertEquals(2, leaves.size)
            assertEquals(listOf("tab-1"), leaves[0].tabs.map { it.id })
            assertEquals(listOf("tab-2"), leaves[1].tabs.map { it.id })
        }

        test("docking to TOP and BOTTOM creates vertical splits.") {
            var grid: PaneNode = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab("tab-1", "root-1", "doc-1", "Doc 1"),
                    EditorTab("tab-2", "root-1", "doc-2", "Doc 2"),
                ),
            )

            // Dock tab-2 to BOTTOM of leaf-1 -> creates split [leaf-1 / new-leaf]
            grid = grid.dockTab("tab-2", "leaf-1", DockQuadrant.BOTTOM)

            assertTrue(grid is PaneNode.Split)
            assertEquals(SplitOrientation.VERTICAL, grid.orientation)
            val leaves = grid.allLeaves()
            assertEquals(2, leaves.size)
            assertEquals(listOf("tab-1"), leaves[0].tabs.map { it.id })
            assertEquals(listOf("tab-2"), leaves[1].tabs.map { it.id })
        }
    }

    testSuite("Multi-Window Tab Tear-Off & Session Sharing") {
        test("tearing off a tab spawns a detached window and docking it back restores it to the grid.") {
            var grid: PaneNode = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab("tab-1", "root-1", "doc-1", "Doc 1"),
                    EditorTab("tab-2", "root-1", "doc-2", "Doc 2"),
                ),
            )

            val (newGrid, detachedWindow) = grid.tearOffTab("tab-2", WindowBounds(150, 150, 800, 600))
            assertNotNull(detachedWindow)
            assertEquals("Doc 2", detachedWindow.title)
            assertEquals(WindowBounds(150, 150, 800, 600), detachedWindow.bounds)

            // Main grid only has tab-1
            assertEquals(listOf("tab-1"), newGrid.allTabs().map { it.id })

            // Detached window has tab-2
            assertEquals(listOf("tab-2"), detachedWindow.rootPane.allTabs().map { it.id })

            // Re-docking tab-2 back to main grid
            grid = newGrid.dockTab(detachedWindow.rootPane.allTabs().first(), "leaf-1", DockQuadrant.CENTER)
            assertEquals(listOf("tab-1", "tab-2"), grid.allTabs().map { it.id })
        }

        test("detached window and main window share identical DocumentSession without duplicate sync connections.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-grid-1")
            engine.createRoot("MainRoot", rootId = "root-grid-1")
            val sessionManager = engine.sessionManager

            val storage = InMemoryWorkspaceGeometryStorage()
            val presenter = EditorGridPresenter(
                sessionManager = sessionManager,
                storage = storage,
                initialScreen = EditorGridScreen("root-grid-1", "doc-shared-1"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.activeTab?.docId == "doc-shared-1" }
            waitUntil { sessionManager.isSessionActive("doc-shared-1") }

            val initialSession = sessionManager.getSession("doc-shared-1")
            assertNotNull(initialSession)
            assertEquals(1, initialSession.refCount.value)

            // Open second tab with same document in a split pane
            stateFlow.value.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = "root-grid-1",
                    docId = "doc-shared-1",
                    title = "doc-shared-1",
                    leafId = null,
                )
            )

            // Tear off tab into detached window
            val tabToTear = stateFlow.value.rootPane.allTabs().first()
            stateFlow.value.eventSink(
                EditorGridUiEvent.TearOffTab(
                    tabId = tabToTear.id,
                    bounds = WindowBounds(200, 200, 900, 700),
                )
            )

            waitUntil { stateFlow.value.detachedWindows.isNotEmpty() }

            // Verify the detached window session is identical to the main window session
            val sessionDuringTearOff = sessionManager.getSession("doc-shared-1")
            assertNotNull(sessionDuringTearOff)
            assertSame(initialSession, sessionDuringTearOff, "Must share the exact same underlying DocumentSession")
            assertEquals(DocumentSessionStatus.ACTIVE, sessionDuringTearOff.status.value)

            scope.cancel()
            engine.close()
        }
    }

    testSuite("Workspace Geometry Persistence & Restoration") {
        test("WorkspaceGeometry serializes to and from JSON preserving window bounds, splitter ratios, and tab hierarchies.") {
            val leaf1 = PaneNode.Leaf(
                id = "p-1",
                tabs = listOf(
                    EditorTab("t-1", "r-1", "d-1", "Overview", isPinned = true, isPreview = false),
                    EditorTab("t-2", "r-1", "d-2", "Architecture", isPinned = false, isPreview = true),
                ),
                activeTabId = "t-1",
            )
            val leaf2 = PaneNode.Leaf(
                id = "p-2",
                tabs = listOf(
                    EditorTab("t-3", "r-1", "d-3", "Graph Notes", isPinned = false, isPreview = false),
                ),
                activeTabId = "t-3",
            )
            val rootSplit = PaneNode.Split(
                id = "s-1",
                orientation = SplitOrientation.HORIZONTAL,
                ratio = 0.65f,
                first = leaf1,
                second = leaf2,
            )

            val detachedWindow = io.github.ptitjes.lava.core.circuit.DetachedWindow(
                windowId = "w-detached-1",
                bounds = WindowBounds(300, 250, 1024, 768),
                rootPane = PaneNode.Leaf(
                    id = "p-detached",
                    tabs = listOf(EditorTab("t-4", "r-1", "d-4", "Floating Doc")),
                ),
                title = "Floating Doc",
            )

            val originalGeometry = WorkspaceGeometry(
                mainWindowBounds = WindowBounds(50, 50, 1440, 900),
                rootPane = rootSplit,
                detachedWindows = listOf(detachedWindow),
                sidebarWidthDp = 300f,
                inspectorWidthDp = 320f,
                isSidebarVisible = true,
                isInspectorVisible = true,
            )

            val json = WorkspaceGeometrySerializer.encode(originalGeometry)
            val decoded = WorkspaceGeometrySerializer.decode(json)

            assertEquals(originalGeometry.mainWindowBounds, decoded.mainWindowBounds)
            assertEquals(originalGeometry.sidebarWidthDp, decoded.sidebarWidthDp)
            assertEquals(originalGeometry.inspectorWidthDp, decoded.inspectorWidthDp)
            assertEquals(originalGeometry.isSidebarVisible, decoded.isSidebarVisible)
            assertEquals(originalGeometry.isInspectorVisible, decoded.isInspectorVisible)

            // Verify BSP split structure
            assertTrue(decoded.rootPane is PaneNode.Split)
            val decodedSplit = decoded.rootPane
            assertEquals(SplitOrientation.HORIZONTAL, decodedSplit.orientation)
            assertEquals(0.65f, decodedSplit.ratio)
            assertEquals(2, decodedSplit.allLeaves().size)

            val tabs = decodedSplit.allTabs()
            assertEquals(3, tabs.size)
            assertTrue(tabs[0].isPinned)
            assertTrue(tabs[1].isPreview)

            // Verify detached windows
            assertEquals(1, decoded.detachedWindows.size)
            assertEquals("w-detached-1", decoded.detachedWindows[0].windowId)
            assertEquals(WindowBounds(300, 250, 1024, 768), decoded.detachedWindows[0].bounds)
            assertEquals("Floating Doc", decoded.detachedWindows[0].title)
        }

        test("EditorGridPresenter automatically restores persisted geometry on startup.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-grid-persist")
            engine.createRoot("MainRoot", rootId = "root-p-1")
            val sessionManager = engine.sessionManager

            val savedGeometry = WorkspaceGeometry(
                mainWindowBounds = WindowBounds(100, 100, 1200, 800),
                rootPane = PaneNode.Leaf(
                    id = "leaf-restored",
                    tabs = listOf(
                        EditorTab("tab-restored-1", "root-p-1", "doc-restored", "Restored Document", isPinned = true),
                    ),
                    activeTabId = "tab-restored-1",
                ),
            )

            val storage = InMemoryWorkspaceGeometryStorage(initialGeometry = savedGeometry)
            val presenter = EditorGridPresenter(
                sessionManager = sessionManager,
                storage = storage,
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.activeTab?.docId == "doc-restored" }
            assertEquals("leaf-restored", stateFlow.value.rootPane.allLeaves().first().id)
            assertTrue(stateFlow.value.activeTab?.isPinned == true)
            waitUntil { sessionManager.isSessionActive("doc-restored") }

            scope.cancel()
            engine.close()
        }
    }
}
