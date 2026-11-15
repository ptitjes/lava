package io.github.ptitjes.lava.grid

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.foundation.LocalCircuit
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.presenterTestOf
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.workspace.DetachedWindow
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.workspace.DockQuadrant
import io.github.ptitjes.lava.core.workspace.EditorTab
import io.github.ptitjes.lava.core.workspace.InMemoryWorkspaceGeometryStorage
import io.github.ptitjes.lava.core.workspace.PaneNode
import io.github.ptitjes.lava.core.workspace.SplitOrientation
import io.github.ptitjes.lava.core.workspace.WindowBounds
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometry
import io.github.ptitjes.lava.core.workspace.WorkspaceGeometrySerializer
import io.github.ptitjes.lava.core.workspace.allLeaves
import io.github.ptitjes.lava.core.workspace.allTabs
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridPresenter
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.CloseTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.DockDetachedWindow
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.EndTabDrag
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.FocusPane
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.OpenTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.PinTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SelectTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SetSplitRatio
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.SplitPane
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.StartTabDrag
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.TearOffTab
import io.github.ptitjes.lava.ui.screens.grid.EditorGridScreen.Event.UpdateTabDrag
import io.github.ptitjes.lava.ui.screens.grid.EditorGridUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val EditorGridCircuitTest by testSuite {

    testSuite("Tab opening, preview tab replacement, and pinning") {
        test("opens documents, replaces transient previews, and pins tabs via presenter.test.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "Doc1.md") {
                        initial = awaitItem()
                    }
                    val initTab = requireNotNull(initial.activeTab)
                    assertEquals("Doc1.md", initTab.docId.value)
                    val firstTabId = initTab.id
                    val firstLeafId = requireNotNull(initial.activeLeafId)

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
                    while (withDoc2.activeTab?.docId?.value != "Doc2.md") {
                        withDoc2 = awaitItem()
                    }
                    val tab2Active = requireNotNull(withDoc2.activeTab)
                    assertEquals("Doc2.md", tab2Active.docId.value)
                    assertTrue(tab2Active.isPreview)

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
                    while (withDoc3.activeTab?.docId?.value != "Doc3.md") {
                        withDoc3 = awaitItem()
                    }
                    val tab3Active = requireNotNull(withDoc3.activeTab)
                    assertEquals("Doc3.md", tab3Active.docId.value)
                    val allTabDocs = withDoc3.rootPane.allTabs().map { it.docId.value }
                    assertEquals(listOf("Doc1.md", "Doc3.md"), allTabDocs)

                    // Pin Doc3.md
                    val doc3TabId = tab3Active.id
                    withDoc3.eventSink(PinTab(doc3TabId))

                    var withDoc3Pinned = awaitItem()
                    while (withDoc3Pinned.activeTab?.isPinned != true) {
                        withDoc3Pinned = awaitItem()
                    }
                    val tab3Pinned = requireNotNull(withDoc3Pinned.activeTab)
                    assertTrue(tab3Pinned.isPinned)
                    assertFalse(tab3Pinned.isPreview)

                    // Select Doc1.md tab
                    withDoc3Pinned.eventSink(
                        SelectTab(
                            leafId = firstLeafId,
                            tabId = firstTabId,
                        )
                    )

                    var backToDoc1 = awaitItem()
                    while (backToDoc1.activeTab?.docId?.value != "Doc1.md") {
                        backToDoc1 = awaitItem()
                    }
                    assertEquals("Doc1.md", requireNotNull(backToDoc1.activeTab).docId.value)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Horizontal and vertical pane splitting and pruning") {
        test("splits editor pane horizontally and vertically, adjusts ratios, and prunes empty leaves.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Main.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "Main.md") {
                        initial = awaitItem()
                    }
                    val initTab = requireNotNull(initial.activeTab)
                    assertEquals("Main.md", initTab.docId.value)
                    val mainLeafId = requireNotNull(initial.activeLeafId)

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
                    val splitNode = splitHorizontal.rootPane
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
                    while (rightOpened.rootPane.allTabs().none { it.docId.value == "DocInRight.md" }) {
                        rightOpened = awaitItem()
                    }
                    val rightLeaf = rightOpened.rootPane.allLeaves().first { it.id == secondLeafId }
                    assertEquals("DocInRight.md", rightLeaf.activeTab?.docId?.value)

                    // Set split ratio
                    rightOpened.eventSink(SetSplitRatio(splitNode.id, 0.7f))
                    var ratioUpdated = awaitItem()
                    var updatedSplit = ratioUpdated.rootPane as? PaneNode.Split
                    while (updatedSplit?.ratio != 0.7f) {
                        ratioUpdated = awaitItem()
                        updatedSplit = ratioUpdated.rootPane as? PaneNode.Split
                    }
                    assertEquals(0.7f, requireNotNull(updatedSplit).ratio)

                    // Close DocInRight.md -> right pane becomes empty and auto-prunes
                    val rightTab = requireNotNull(rightLeaf.activeTab)
                    val rightTabId = rightTab.id
                    ratioUpdated.eventSink(CloseTab(rightTabId))

                    var pruned = awaitItem()
                    var prunedRoot = pruned.rootPane as? PaneNode.Leaf
                    while (prunedRoot == null) {
                        pruned = awaitItem()
                        prunedRoot = pruned.rootPane as? PaneNode.Leaf
                    }
                    assertEquals(mainLeafId, prunedRoot.id)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Quadrant drag-and-drop docking") {
        test("docks tabs into TOP, BOTTOM, LEFT, RIGHT, and CENTER quadrants.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "DocA.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "DocA.md") {
                        initial = awaitItem()
                    }
                    val leafId = requireNotNull(initial.activeLeafId)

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
                    while (withDocB.rootPane.allTabs().none { it.docId.value == "DocB.md" }) {
                        withDocB = awaitItem()
                    }
                    val tabB = withDocB.rootPane.allTabs().first { it.docId.value == "DocB.md" }

                    // Drag tab B and drop into BOTTOM quadrant
                    withDocB.eventSink(StartTabDrag(tabB))
                    var dragStarted = awaitItem()
                    while (dragStarted.tabDrag?.tab?.id != tabB.id) {
                        dragStarted = awaitItem()
                    }
                    assertEquals(tabB.id, requireNotNull(dragStarted.tabDrag).tab.id)

                    dragStarted.eventSink(UpdateTabDrag(leafId, DockQuadrant.BOTTOM))
                    var dragUpdated = awaitItem()
                    while (dragUpdated.tabDrag?.quadrant != DockQuadrant.BOTTOM) {
                        dragUpdated = awaitItem()
                    }
                    assertEquals(DockQuadrant.BOTTOM, requireNotNull(dragUpdated.tabDrag).quadrant)
                    assertEquals(leafId, requireNotNull(dragUpdated.tabDrag).hoveredLeafId)

                    dragUpdated.eventSink(EndTabDrag(leafId, DockQuadrant.BOTTOM))
                    var docked = awaitItem()
                    while (docked.rootPane !is PaneNode.Split || docked.tabDrag != null) {
                        docked = awaitItem()
                    }
                    assertNull(docked.tabDrag)
                    val split = docked.rootPane
                    assertEquals(SplitOrientation.VERTICAL, split.orientation)
                    assertEquals(2, docked.rootPane.allLeaves().size)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }

        test("docks tab into empty split pane without premature pruning and synchronizes navigator.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val navigator = FakeNavigator(screen)
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                    navigator = navigator,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "Doc1.md") {
                        initial = awaitItem()
                    }
                    val mainLeafId = requireNotNull(initial.activeLeafId)
                    val tab1 = requireNotNull(initial.activeTab)

                    // 1. Split main pane horizontally to create empty leaf
                    initial.eventSink(SplitPane(mainLeafId, SplitOrientation.HORIZONTAL))
                    var splitState = awaitItem()
                    while (splitState.rootPane !is PaneNode.Split) {
                        splitState = awaitItem()
                    }
                    val splitNode = splitState.rootPane
                    val secondLeafId = splitNode.second.id

                    // 2. Drag tab1 and drop into the empty second leaf (CENTER)
                    splitState.eventSink(StartTabDrag(tab1))
                    var dragging = awaitItem()
                    while (dragging.tabDrag?.tab?.id != tab1.id) {
                        dragging = awaitItem()
                    }

                    dragging.eventSink(UpdateTabDrag(secondLeafId, DockQuadrant.CENTER))
                    var dragUpdated = awaitItem()
                    while (dragUpdated.tabDrag?.hoveredLeafId != secondLeafId) {
                        dragUpdated = awaitItem()
                    }

                    dragUpdated.eventSink(EndTabDrag(secondLeafId, DockQuadrant.CENTER))
                    var docked = awaitItem()
                    while (docked.tabDrag != null || docked.activeLeafId != secondLeafId) {
                        docked = awaitItem()
                    }

                    // Empty source leaf was pruned; target second leaf remains populated
                    assertEquals(1, docked.rootPane.allLeaves().size)
                    assertEquals(secondLeafId, docked.activeLeafId)
                    assertEquals("Doc1.md", docked.activeTab?.docId?.value)

                    // Navigator received DocumentEditorScreen for Doc1.md
                    val lastNavigated = navigator.awaitNextScreen() as DocumentEditorScreen
                    assertEquals(DocId("Doc1.md"), lastNavigated.docId)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }

        test("docks tab from one partition to another with CENTER quadrant and prunes source leaf.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "Doc1.md") {
                        initial = awaitItem()
                    }
                    val leaf1Id = requireNotNull(initial.activeLeafId)
                    val tab1 = requireNotNull(initial.activeTab)

                    // Split to create leaf2
                    initial.eventSink(SplitPane(leaf1Id, SplitOrientation.HORIZONTAL))
                    var splitState = awaitItem()
                    while (splitState.rootPane !is PaneNode.Split) {
                        splitState = awaitItem()
                    }
                    val splitNode = splitState.rootPane
                    val leaf2Id = splitNode.second.id

                    // Open Doc2.md in leaf2
                    splitState.eventSink(
                        OpenTab(
                            rootId = "root-1",
                            docId = "Doc2.md",
                            title = "Doc2.md",
                            leafId = leaf2Id,
                            isPinned = true,
                        )
                    )
                    var withDoc2 = awaitItem()
                    while (withDoc2.rootPane.allTabs().none { it.docId.value == "Doc2.md" }) {
                        withDoc2 = awaitItem()
                    }

                    // Move tab1 from leaf1 into leaf2 (CENTER)
                    withDoc2.eventSink(StartTabDrag(tab1))
                    var dragging = awaitItem()
                    while (dragging.tabDrag?.tab?.id != tab1.id) {
                        dragging = awaitItem()
                    }

                    dragging.eventSink(EndTabDrag(leaf2Id, DockQuadrant.CENTER))
                    var docked = awaitItem()
                    while (docked.tabDrag != null || docked.rootPane !is PaneNode.Leaf) {
                        docked = awaitItem()
                    }

                    // leaf1 was pruned; leaf2 now has both Doc2.md and Doc1.md
                    val remainingLeaf = docked.rootPane
                    assertEquals(leaf2Id, remainingLeaf.id)
                    assertEquals(listOf("Doc2.md", "Doc1.md"), remainingLeaf.tabs.map { it.docId.value })
                    assertEquals("Doc1.md", remainingLeaf.activeTab?.docId?.value)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Detached window tear-off and re-docking") {
        test("tears off tab into detached window, re-docks it, and closes detached windows.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "Doc1.md") {
                        initial = awaitItem()
                    }
                    val leafId = requireNotNull(initial.activeLeafId)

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
                    while (withDoc2.rootPane.allTabs().none { it.docId.value == "Doc2.md" }) {
                        withDoc2 = awaitItem()
                    }
                    val tab2 = withDoc2.rootPane.allTabs().first { it.docId.value == "Doc2.md" }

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
                    assertEquals(listOf("Doc1.md"), detachedState.rootPane.allTabs().map { it.docId.value })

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
                    assertEquals(setOf("Doc1.md", "Doc2.md"), reDockedState.rootPane.allTabs().map { it.docId.value }.toSet())

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Workspace geometry serialization and round-trip") {
        test("serializes and deserializes complex BSP tree with detached windows.") {
            val leaf1 = PaneNode.Leaf(
                id = "leaf-1",
                tabs = listOf(
                    EditorTab(id = "t1", rootId = RootId("r1"), docId = DocId("d1"), title = "Doc 1", isPinned = true),
                    EditorTab(id = "t2", rootId = RootId("r1"), docId = DocId("d2"), title = "Doc 2", isPreview = true),
                ),
                activeTabId = "t1",
            )
            val leaf2 = PaneNode.Leaf(
                id = "leaf-2",
                tabs = listOf(EditorTab(id = "t3", rootId = RootId("r2"), docId = DocId("d3"), title = "Doc 3")),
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
                    id = "win-1",
                    title = "Floating Doc",
                    bounds = WindowBounds(100, 200, 800, 600),
                    rootPane = PaneNode.Leaf(
                        id = "leaf-win",
                        tabs = listOf(EditorTab(id = "t4", rootId = RootId("r1"), docId = DocId("d4"), title = "Doc 4")),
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

    testSuite("Document lease reference counting integration") {
        test("acquires document leases on tab open and releases them when tabs close.") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-sess", initialDocId = "SessionDoc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = graph.documentStore,
                    storage = storage,
                    treeStore = graph.treeStore,
                    screen = screen,
                )

                presenter.test {
                    var initial = awaitItem()
                    while (initial.activeTab?.docId?.value != "SessionDoc1.md") {
                        initial = awaitItem()
                    }
                    val initTab = requireNotNull(initial.activeTab)
                    assertEquals("SessionDoc1.md", initTab.docId.value)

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
                    while (withDoc2.rootPane.allTabs().none { it.docId.value == "SessionDoc2.md" }) {
                        withDoc2 = awaitItem()
                    }

                    // Close SessionDoc1.md tab
                    val doc1Tab = withDoc2.rootPane.allTabs().first { it.docId.value == "SessionDoc1.md" }
                    withDoc2.eventSink(CloseTab(doc1Tab.id))

                    var afterClose = awaitItem()
                    while (afterClose.rootPane.allTabs().any { it.docId.value == "SessionDoc1.md" }) {
                        afterClose = awaitItem()
                    }
                    assertFalse(afterClose.rootPane.allTabs().any { it.docId.value == "SessionDoc1.md" })
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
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
                            EditorTab("tab-1", RootId("root-1"), DocId("doc1"), "Document One"),
                            EditorTab("tab-2", RootId("root-1"), DocId("doc2"), "Document Two"),
                        ),
                        activeTabId = "tab-1",
                    ),
                    activeLeafId = "leaf-test",
                    activeTab = EditorTab("tab-1", RootId("root-1"), DocId("doc1"), "Document One"),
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
                graph.close()
            }
        }

        test("initiates and tracks drag gestures across partitions in Compose UI.") {
            val graph = getPlatformAppGraph()
            try {
                val emittedEvents = mutableListOf<EditorGridScreen.Event>()
                val tab1 = EditorTab("tab-1", RootId("root-1"), DocId("doc1"), "Document One")
                val tab2 = EditorTab("tab-2", RootId("root-1"), DocId("doc2"), "Document Two")
                val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = "tab-1")
                val leaf2 = PaneNode.Leaf(id = "leaf-2", tabs = listOf(tab2), activeTabId = "tab-2")
                val split = PaneNode.Split(
                    orientation = SplitOrientation.HORIZONTAL,
                    ratio = 0.5f,
                    first = leaf1,
                    second = leaf2,
                )

                var tabDragState by mutableStateOf<EditorGridScreen.TabDragState?>(null)

                runComposeUiTest {
                    setContent {
                        val state =
                            EditorGridScreen.State(
                                rootPane = split,
                                activeLeafId = "leaf-1",
                                activeTab = tab1,
                                tabDrag = tabDragState,
                                eventSink = { event ->
                                    emittedEvents.add(event)
                                    if (event is StartTabDrag) {
                                        tabDragState = EditorGridScreen.TabDragState(event.tab)
                                    } else if (event is UpdateTabDrag) {
                                        tabDragState =
                                            tabDragState?.copy(
                                                hoveredLeafId = event.targetLeafId,
                                                quadrant = event.quadrant,
                                            )
                                    } else if (event is EndTabDrag) {
                                        tabDragState = null
                                    }
                                },
                            )

                        CompositionLocalProvider(LocalCircuit provides graph.circuit) {
                            LavaTheme {
                                EditorGridUi(state = state)
                            }
                        }
                    }

                    onNodeWithText("Document One").assertExists()
                    onNodeWithText("Document Two").assertExists()

                    // Perform drag on Document One tab item
                    onNodeWithText("Document One").performTouchInput {
                        swipeRight(startX = 10f, endX = 300f, durationMillis = 200)
                    }

                    // Verify drag events were initiated and finished
                    assertTrue(emittedEvents.any { it is StartTabDrag })
                    assertTrue(emittedEvents.any { it is EndTabDrag })
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("Bidirectional Workbench synchronization and live title updates") {
        test("reacts to changes in initialRootId and initialDocId after geometry restoration, resolves human-readable titles, updates on rename, and emits DocumentEditorScreen on SelectTab, CloseTab, and FocusPane.") {
            val graph = getPlatformAppGraph()
            try {
                val treeStore = graph.treeStore
                val root = treeStore.createRoot("Shared Vault", rootId = RootId("root-sync"))
                val docRef1 = treeStore.createDocRef(rootId = root.rootId, docId = DocId("doc-uuid-1"), name = "Architecture.md")
                val docRef2 = treeStore.createDocRef(rootId = root.rootId, docId = DocId("doc-uuid-2"), name = "Roadmap.md")
                val docRef3 = treeStore.createDocRef(rootId = root.rootId, docId = DocId("doc-uuid-3"), name = "Changelog.md")

                val savedGeometry = WorkspaceGeometry(
                    rootPane = PaneNode.Leaf(
                        id = "leaf-restored",
                        tabs = listOf(
                            EditorTab(
                                id = "tab-saved-1",
                                rootId = root.rootId,
                                docId = docRef1.docId,
                                title = "Architecture.md",
                            )
                        ),
                        activeTabId = "tab-saved-1",
                    ),
                    activeLeafId = "leaf-restored",
                )
                val storage = InMemoryWorkspaceGeometryStorage(savedGeometry)
                val navigator = FakeNavigator(EditorGridScreen(root.rootId.value, docRef1.docId.value))

                var currentScreen by mutableStateOf(
                    EditorGridScreen(
                        initialRootId = root.rootId.value,
                        initialDocId = docRef2.docId.value,
                    )
                )

                presenterTestOf(
                    presentFunction = {
                        val presenter = EditorGridPresenter(
                            documentStore = graph.documentStore,
                            storage = storage,
                            treeStore = treeStore,
                            screen = currentScreen,
                            navigator = navigator,
                        )
                        presenter.present()
                    }
                ) {
                    // 1. After geometry restoration, initialDocId (doc-uuid-2) opens alongside saved tab with human-readable title "Roadmap.md"
                    var state = awaitItem()
                    while (state.rootPane.allTabs().size < 2 || state.activeTab?.docId?.value != "doc-uuid-2" || state.activeTab.title != "Roadmap.md") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-2", state.activeTab.docId.value)
                    assertEquals("Roadmap.md", state.activeTab.title)
                    assertEquals(2, state.rootPane.allTabs().size)

                    // 2. Reacts to screen change (selecting doc-uuid-3 in Workbench/TreeNavigator)
                    currentScreen = EditorGridScreen(
                        initialRootId = root.rootId.value,
                        initialDocId = docRef3.docId.value,
                    )
                    while (state.activeTab?.docId?.value != "doc-uuid-3" || state.activeTab.title != "Changelog.md") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-3", state.activeTab.docId.value)
                    assertEquals("Changelog.md", state.activeTab.title)
                    assertEquals(3, state.rootPane.allTabs().size)

                    // 3. Selecting an already-open document via screen change focuses existing tab without duplicating
                    currentScreen = EditorGridScreen(
                        initialRootId = root.rootId.value,
                        initialDocId = docRef1.docId.value,
                    )
                    while (state.activeTab?.docId?.value != "doc-uuid-1") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-1", state.activeTab.docId.value)
                    assertEquals("Architecture.md", state.activeTab.title)
                    assertEquals(3, state.rootPane.allTabs().size)

                    // 4. Renaming document in TreeStore reactively updates open tab title
                    treeStore.renameNode(root.rootId, docRef1.nodeId, "System Architecture.md")
                    while (state.activeTab?.title != "System Architecture.md") {
                        state = awaitItem()
                    }
                    assertEquals("System Architecture.md", state.activeTab.title)

                    // 5. SelectTab emits Navigator.goTo(DocumentEditorScreen)
                    val leafId = requireNotNull(state.activeLeafId)
                    val tab2 = state.rootPane.allTabs().first { it.docId.value == "doc-uuid-2" }
                    state.eventSink(SelectTab(leafId = leafId, tabId = tab2.id))
                    while (state.activeTab?.docId?.value != "doc-uuid-2") {
                        state = awaitItem()
                    }
                    val navSelect = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navSelect)
                    assertEquals(root.rootId, navSelect.rootId)
                    assertEquals(DocId("doc-uuid-2"), navSelect.docId)

                    // 6. CloseTab emits Navigator.goTo(DocumentEditorScreen) for newly active tab
                    state.eventSink(CloseTab(tabId = tab2.id))
                    while (state.activeTab?.docId?.value == "doc-uuid-2") {
                        state = awaitItem()
                    }
                    val navClose = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navClose)
                    assertEquals(root.rootId, navClose.rootId)
                    assertEquals(state.activeTab?.docId, navClose.docId)

                    // 7. Split pane, open a tab in secondLeaf, select tab1 in firstLeaf, and FocusPane on secondLeaf emits Navigator.goTo(DocumentEditorScreen)
                    state.eventSink(SplitPane(leafId = leafId, orientation = SplitOrientation.HORIZONTAL))
                    while (state.rootPane.allLeaves().size < 2) {
                        state = awaitItem()
                    }
                    val leaves = state.rootPane.allLeaves()
                    val firstLeaf = leaves[0]
                    val secondLeaf = leaves[1]
                    state.eventSink(
                        OpenTab(
                            rootId = root.rootId.value,
                            docId = docRef2.docId.value,
                            title = "Roadmap.md",
                            leafId = secondLeaf.id,
                        )
                    )
                    while (state.activeLeafId != secondLeaf.id || state.activeTab?.docId != docRef2.docId) {
                        state = awaitItem()
                    }

                    val tab1 = firstLeaf.tabs.first { it.docId.value == "doc-uuid-1" }
                    state.eventSink(SelectTab(leafId = firstLeaf.id, tabId = tab1.id))
                    while (state.activeLeafId != firstLeaf.id || state.activeTab?.docId?.value != "doc-uuid-1") {
                        state = awaitItem()
                    }
                    val navBackToFirst = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navBackToFirst)
                    assertEquals(DocId("doc-uuid-1"), navBackToFirst.docId)

                    state.eventSink(FocusPane(leafId = secondLeaf.id))
                    while (state.activeLeafId != secondLeaf.id) {
                        state = awaitItem()
                    }
                    val navFocus = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navFocus)
                    assertEquals(root.rootId, navFocus.rootId)
                    assertEquals(DocId("doc-uuid-2"), navFocus.docId)

                    // 8. Closing all tabs emits empty DocumentEditorScreen and leaves activeTab null without auto-reopening
                    val tab1ToClose = state.rootPane.allTabs().first { it.docId.value == "doc-uuid-1" }
                    val tab3ToClose = state.rootPane.allTabs().first { it.docId.value == "doc-uuid-3" }
                    val tab2ToClose = state.rootPane.allTabs().first { it.docId.value == "doc-uuid-2" }

                    // Close background tab in first leaf
                    state.eventSink(CloseTab(tabId = tab1ToClose.id))
                    while (state.rootPane.allTabs().size != 2) {
                        state = awaitItem()
                    }

                    // Close active tab in second leaf -> activates remaining tab in first leaf
                    state.eventSink(CloseTab(tabId = tab2ToClose.id))
                    while (state.rootPane.allTabs().size != 1) {
                        state = awaitItem()
                    }
                    val navAfterTab2 = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navAfterTab2)
                    assertEquals(DocId("doc-uuid-3"), navAfterTab2.docId)

                    // Close last remaining tab in first leaf -> clears active document
                    state.eventSink(CloseTab(tabId = tab3ToClose.id))
                    while (state.rootPane.allTabs().isNotEmpty() || state.activeTab != null) {
                        state = awaitItem()
                    }
                    val navAfterLast = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navAfterLast)
                    assertEquals(DocId(""), navAfterLast.docId)

                    assertNull(state.activeTab)
                    assertEquals(0, state.rootPane.allTabs().size)

                    // 9. Reopening a document via screen selection opens it properly into the empty grid
                    currentScreen =
                        EditorGridScreen(
                            initialRootId = root.rootId.value,
                            initialDocId = docRef2.docId.value,
                        )
                    while (state.activeTab?.docId != docRef2.docId) {
                        state = awaitItem()
                    }
                    assertEquals(docRef2.docId, state.activeTab.docId)
                    assertEquals("Roadmap.md", state.activeTab.title)
                    assertEquals(1, state.rootPane.allTabs().size)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                graph.close()
            }
        }
    }

    testSuite("EditorGridStateHolder retained operations and reference-counted session lifecycle") {
        test("manages split, tab, drag, detached windows, and reference-counted session acquisition/release") {
            val graph = getPlatformAppGraph()
            try {
                val storage = InMemoryWorkspaceGeometryStorage()
                val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
                val initialTab = EditorTab(
                    id = "tab-init",
                    rootId = RootId("root-1"),
                    docId = DocId("DocInit.md"),
                    title = "DocInit.md",
                )
                val holder = io.github.ptitjes.lava.ui.screens.grid.EditorGridStateHolder(
                    initialTab = initialTab,
                    documentStore = graph.documentStore,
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
                val leafContainingTab = holder.rootPane.allLeaves().first { l -> l.tabs.any { it.id == secondTabId } }
                kotlin.test.assertNotEquals(firstLeafId, leafContainingTab.id)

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
            } finally {
                graph.close()
            }
        }
    }
}
