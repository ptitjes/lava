package io.github.ptitjes.lava.grid

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.foundation.LocalCircuit
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DetachedWindow
import io.github.ptitjes.lava.core.circuit.DockQuadrant
import io.github.ptitjes.lava.core.circuit.EditorTab
import io.github.ptitjes.lava.core.circuit.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.circuit.PaneNode
import io.github.ptitjes.lava.core.circuit.SplitOrientation
import io.github.ptitjes.lava.core.circuit.WindowBounds
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometry
import io.github.ptitjes.lava.core.circuit.WorkspaceGeometrySerializer
import io.github.ptitjes.lava.core.circuit.allLeaves
import io.github.ptitjes.lava.core.circuit.allTabs
import io.github.ptitjes.lava.core.session.DocumentSessionManager
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.grid.EditorGridPresenter
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.*
import io.github.ptitjes.lava.ui.screens.grid.EditorGridUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val EditorGridCircuitTest by testSuite {

    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves both EditorGridPresenter and EditorGridUi.") {
            val graph = getPlatformAppGraph()
            try {
                val circuit = graph.circuit
                assertNotNull(circuit)

                val presenter = circuit.presenter(
                    EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md"),
                    FakeNavigator(EditorGridScreen()),
                )
                assertNotNull(presenter, "Circuit must resolve EditorGridPresenter from Metro multibindings")

                val ui = circuit.ui(EditorGridScreen())
                assertNotNull(ui, "Circuit must resolve EditorGridUi from Metro multibindings")
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Tab opening, preview tab replacement, and pinning") {
        test("opens documents, replaces transient previews, and pins tabs via presenter.test.") {
            val graph = getPlatformAppGraph()
            try {
                val sessionManager = DocumentSessionManager(graph.engine, evictionTimeoutMs = 0L)
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    sessionManager = sessionManager,
                    storage = storage,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId != "Doc1.md") {
                        initial = awaitItem()
                    }
                    assertEquals("Doc1.md", initial.activeTab?.docId)
                    val firstTabId = initial.activeTab!!.id
                    val firstLeafId = initial.activeLeafId!!

                    // Open transient preview Doc2.md
                    initial.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "Doc2.md",
                            title = "Doc2.md",
                            isPreview = true,
                        )
                    )

                    var withDoc2 = awaitItem()
                    while (withDoc2.activeTab?.docId != "Doc2.md") {
                        withDoc2 = awaitItem()
                    }
                    assertEquals("Doc2.md", withDoc2.activeTab?.docId)
                    assertTrue(withDoc2.activeTab?.isPreview == true)

                    // Open transient preview Doc3.md -> replaces Doc2.md
                    withDoc2.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "Doc3.md",
                            title = "Doc3.md",
                            isPreview = true,
                        )
                    )

                    var withDoc3 = awaitItem()
                    while (withDoc3.activeTab?.docId != "Doc3.md") {
                        withDoc3 = awaitItem()
                    }
                    assertEquals("Doc3.md", withDoc3.activeTab?.docId)
                    val allTabDocs = withDoc3.rootPane.allTabs().map { it.docId }
                    assertEquals(listOf("Doc1.md", "Doc3.md"), allTabDocs)

                    // Pin Doc3.md
                    val doc3TabId = withDoc3.activeTab!!.id
                    withDoc3.eventSink(PinTab(doc3TabId))

                    var withDoc3Pinned = awaitItem()
                    while (withDoc3Pinned.activeTab?.isPinned != true) {
                        withDoc3Pinned = awaitItem()
                    }
                    assertTrue(withDoc3Pinned.activeTab?.isPinned == true)
                    assertFalse(withDoc3Pinned.activeTab?.isPreview == true)

                    // Select Doc1.md tab
                    withDoc3Pinned.eventSink(
                        SelectTab(
                            leafId = firstLeafId,
                            tabId = firstTabId,
                        )
                    )

                    var backToDoc1 = awaitItem()
                    while (backToDoc1.activeTab?.docId != "Doc1.md") {
                        backToDoc1 = awaitItem()
                    }
                    assertEquals("Doc1.md", backToDoc1.activeTab?.docId)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Horizontal and vertical pane splitting and pruning") {
        test("splits editor pane horizontally and vertically, adjusts ratios, and prunes empty leaves.") {
            val graph = getPlatformAppGraph()
            try {
                val sessionManager = DocumentSessionManager(graph.engine, evictionTimeoutMs = 0L)
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Main.md")
                val presenter = EditorGridPresenter(
                    sessionManager = sessionManager,
                    storage = storage,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId != "Main.md") {
                        initial = awaitItem()
                    }
                    assertEquals("Main.md", initial.activeTab?.docId)
                    val mainLeafId = initial.activeLeafId!!

                    // Split pane horizontally
                    initial.eventSink(
                        SplitPane(
                            leafId = mainLeafId,
                            orientation = SplitOrientation.HORIZONTAL,
                        )
                    )

                    var splitHorizontal = awaitItem()
                    while (splitHorizontal.rootPane !is PaneNode.Split) {
                        splitHorizontal = awaitItem()
                    }
                    val splitNode = splitHorizontal.rootPane as PaneNode.Split
                    assertEquals(SplitOrientation.HORIZONTAL, splitNode.orientation)
                    assertEquals(2, splitHorizontal.rootPane.allLeaves().size)

                    val secondLeafId = splitHorizontal.rootPane.allLeaves()[1].id

                    // Open DocInRight.md in right pane
                    splitHorizontal.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "DocInRight.md",
                            title = "DocInRight.md",
                            leafId = secondLeafId,
                        )
                    )

                    var rightOpened = awaitItem()
                    while (rightOpened.rootPane.allTabs().none { it.docId == "DocInRight.md" }) {
                        rightOpened = awaitItem()
                    }
                    val rightLeaf = rightOpened.rootPane.allLeaves().first { it.id == secondLeafId }
                    assertEquals("DocInRight.md", rightLeaf.activeTab?.docId)

                    // Set split ratio
                    rightOpened.eventSink(SetSplitRatio(splitNode.id, 0.7f))
                    var ratioUpdated = awaitItem()
                    while ((ratioUpdated.rootPane as? PaneNode.Split)?.ratio != 0.7f) {
                        ratioUpdated = awaitItem()
                    }
                    assertEquals(0.7f, (ratioUpdated.rootPane as PaneNode.Split).ratio)

                    // Close DocInRight.md -> right pane becomes empty and auto-prunes
                    val rightTabId = rightLeaf.activeTab!!.id
                    ratioUpdated.eventSink(CloseTab(rightTabId))

                    var pruned = awaitItem()
                    while (pruned.rootPane !is PaneNode.Leaf) {
                        pruned = awaitItem()
                    }
                    assertEquals(mainLeafId, (pruned.rootPane as PaneNode.Leaf).id)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Quadrant drag-and-drop docking") {
        test("docks tabs into TOP, BOTTOM, LEFT, RIGHT, and CENTER quadrants.") {
            val graph = getPlatformAppGraph()
            try {
                val sessionManager = DocumentSessionManager(graph.engine, evictionTimeoutMs = 0L)
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "DocA.md")
                val presenter = EditorGridPresenter(
                    sessionManager = sessionManager,
                    storage = storage,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId != "DocA.md") {
                        initial = awaitItem()
                    }
                    val leafId = initial.activeLeafId!!

                    // Open DocB.md
                    initial.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "DocB.md",
                            title = "DocB.md",
                            isPinned = true,
                        )
                    )

                    var withDocB = awaitItem()
                    while (withDocB.rootPane.allTabs().none { it.docId == "DocB.md" }) {
                        withDocB = awaitItem()
                    }
                    val tabB = withDocB.rootPane.allTabs().first { it.docId == "DocB.md" }

                    // Drag tab B and drop into BOTTOM quadrant
                    withDocB.eventSink(StartTabDrag(tabB))
                    var dragStarted = awaitItem()
                    while (dragStarted.draggedTab?.id != tabB.id) {
                        dragStarted = awaitItem()
                    }
                    assertEquals(tabB.id, dragStarted.draggedTab?.id)

                    dragStarted.eventSink(UpdateTabDrag(leafId, DockQuadrant.BOTTOM))
                    var dragUpdated = awaitItem()
                    while (dragUpdated.draggedTabQuadrant != DockQuadrant.BOTTOM) {
                        dragUpdated = awaitItem()
                    }
                    assertEquals(DockQuadrant.BOTTOM, dragUpdated.draggedTabQuadrant)
                    assertEquals(leafId, dragUpdated.hoveredLeafId)

                    dragUpdated.eventSink(EndTabDrag(leafId, DockQuadrant.BOTTOM))
                    var docked = awaitItem()
                    while (docked.rootPane !is PaneNode.Split || docked.draggedTab != null || docked.draggedTabQuadrant != null) {
                        docked = awaitItem()
                    }
                    assertNull(docked.draggedTab)
                    assertNull(docked.draggedTabQuadrant)
                    val split = docked.rootPane as PaneNode.Split
                    assertEquals(SplitOrientation.VERTICAL, split.orientation)
                    assertEquals(2, docked.rootPane.allLeaves().size)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Detached window tear-off and re-docking") {
        test("tears off tab into detached window, re-docks it, and closes detached windows.") {
            val graph = getPlatformAppGraph()
            try {
                val sessionManager = DocumentSessionManager(graph.engine, evictionTimeoutMs = 0L)
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    sessionManager = sessionManager,
                    storage = storage,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId != "Doc1.md") {
                        initial = awaitItem()
                    }
                    val leafId = initial.activeLeafId!!

                    // Open Doc2.md
                    initial.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "Doc2.md",
                            title = "Doc2.md",
                            isPinned = true,
                        )
                    )

                    var withDoc2 = awaitItem()
                    while (withDoc2.rootPane.allTabs().none { it.docId == "Doc2.md" }) {
                        withDoc2 = awaitItem()
                    }
                    val tab2 = withDoc2.rootPane.allTabs().first { it.docId == "Doc2.md" }

                    // Tear off Tab 2 into a detached window
                    withDoc2.eventSink(
                        TearOffTab(
                            tabId = tab2.id,
                            bounds = WindowBounds(x = 150, y = 150, width = 640, height = 480),
                        )
                    )

                    var detachedState = awaitItem()
                    while (detachedState.detachedWindows.isEmpty()) {
                        detachedState = awaitItem()
                    }
                    assertEquals(1, detachedState.detachedWindows.size)
                    val window = detachedState.detachedWindows.first()
                    assertEquals("Doc2.md", window.title)
                    assertEquals(150, window.bounds.x)
                    assertEquals(640, window.bounds.width)
                    assertEquals(listOf("Doc1.md"), detachedState.rootPane.allTabs().map { it.docId })

                    // Re-dock detached window into leafId
                    detachedState.eventSink(
                        DockDetachedWindow(
                            windowId = window.windowId,
                            targetLeafId = leafId,
                            quadrant = DockQuadrant.CENTER,
                        )
                    )

                    var reDockedState = awaitItem()
                    while (reDockedState.detachedWindows.isNotEmpty()) {
                        reDockedState = awaitItem()
                    }
                    assertEquals(0, reDockedState.detachedWindows.size)
                    assertEquals(setOf("Doc1.md", "Doc2.md"), reDockedState.rootPane.allTabs().map { it.docId }.toSet())

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Workspace geometry serialization and round-trip") {
        test("serializes and deserializes complex BSP tree with detached windows.") {
            val leaf1 = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab(id = "t1", rootId = "r1", docId = "d1", title = "Doc 1", isPinned = true),
                    EditorTab(id = "t2", rootId = "r1", docId = "d2", title = "Doc 2", isPreview = true),
                ),
                activeTabId = "t1",
            )
            val leaf2 = PaneNode.Leaf(
                id = "leaf-2",
                tabs = listOf(EditorTab(id = "t3", rootId = "r2", docId = "d3", title = "Doc 3")),
                activeTabId = "t3",
            )

            val split = PaneNode.Split(
                id = "split-1",
                orientation = SplitOrientation.HORIZONTAL,
                ratio = 0.45f,
                first = leaf1,
                second = leaf2,
            )

            val detached = listOf(
                DetachedWindow(
                    windowId = "win-1",
                    title = "Floating Doc",
                    bounds = WindowBounds(100, 200, 800, 600),
                    rootPane = PaneNode.Leaf(
                        id = "leaf-win",
                        tabs = listOf(EditorTab(id = "t4", rootId = "r1", docId = "d4", title = "Doc 4")),
                        activeTabId = "t4",
                    ),
                )
            )

            val original = WorkspaceGeometry(rootPane = split, detachedWindows = detached)
            val json = WorkspaceGeometrySerializer.encode(original)
            val deserialized = WorkspaceGeometrySerializer.decode(json)

            assertEquals(original, deserialized)
        }
    }

    testSuite("Document Session Manager reference counting integration") {
        test("acquires session handles on tab open and releases them when tabs close.") {
            val graph = getPlatformAppGraph()
            try {
                val sessionManager = DocumentSessionManager(graph.engine, evictionTimeoutMs = 0L)
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-sess", initialDocId = "SessionDoc1.md")
                val presenter = EditorGridPresenter(
                    sessionManager = sessionManager,
                    storage = storage,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId != "SessionDoc1.md") {
                        initial = awaitItem()
                    }
                    assertEquals("SessionDoc1.md", initial.activeTab?.docId)

                    // Verify session handle was acquired
                    var session1 = sessionManager.getSession("SessionDoc1.md")
                    while (session1 == null || session1.refCount.value != 1) {
                        kotlinx.coroutines.delay(10)
                        session1 = sessionManager.getSession("SessionDoc1.md")
                    }
                    assertNotNull(session1)
                    assertEquals(1, session1.refCount.value)

                    // Open second tab SessionDoc2.md
                    initial.eventSink(
                        OpenTab(
                            rootId = "root-sess",
                            docId = "SessionDoc2.md",
                            title = "SessionDoc2.md",
                            isPinned = true,
                        )
                    )

                    var withDoc2 = awaitItem()
                    while (withDoc2.rootPane.allTabs().none { it.docId == "SessionDoc2.md" }) {
                        withDoc2 = awaitItem()
                    }
                    var session2 = sessionManager.getSession("SessionDoc2.md")
                    while (session2 == null || session2.refCount.value != 1) {
                        kotlinx.coroutines.delay(10)
                        session2 = sessionManager.getSession("SessionDoc2.md")
                    }
                    assertNotNull(session2)
                    assertEquals(1, session2.refCount.value)

                    // Close SessionDoc1.md tab
                    val doc1Tab = withDoc2.rootPane.allTabs().first { it.docId == "SessionDoc1.md" }
                    withDoc2.eventSink(CloseTab(doc1Tab.id))

                    var afterClose = awaitItem()
                    while (afterClose.rootPane.allTabs().any { it.docId == "SessionDoc1.md" }) {
                        afterClose = awaitItem()
                    }
                    while (session1.refCount.value != 0) {
                        kotlinx.coroutines.delay(10)
                    }
                    assertEquals(0, session1.refCount.value)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    testSuite("EditorGridUi Composable Rendering") {
        test("renders tab strip with tab items and responds to tab selection.") {
            val graph = getPlatformAppGraph()
            try {
                var selectedTabId: String? = null
                val state = EditorGridScreen.State(
                    rootPane = PaneNode.Leaf(
                        id = "leaf-test",
                        tabs = listOf(
                            EditorTab("tab-1", "root-1", "doc1", "Document One"),
                            EditorTab("tab-2", "root-1", "doc2", "Document Two"),
                        ),
                        activeTabId = "tab-1",
                    ),
                    activeLeafId = "leaf-test",
                    activeTab = EditorTab("tab-1", "root-1", "doc1", "Document One"),
                    eventSink = { event ->
                        if (event is SelectTab) {
                            selectedTabId = event.tabId
                        }
                    },
                )

                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalCircuit provides graph.circuit) {
                            LavaTheme {
                                EditorGridUi(state = state)
                            }
                        }
                    }

                    onNodeWithText("Document One").assertExists()
                    onNodeWithText("Document Two").assertExists()

                    onNodeWithText("Document Two").performClick()
                    assertEquals("tab-2", selectedTabId)
                }
            } finally {
                graph.engine.close()
            }
        }
    }
}
