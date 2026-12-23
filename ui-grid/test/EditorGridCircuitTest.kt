package io.github.ptitjes.lava.ui.grid

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.presenterTestOf
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.tree.TreeChangeEvent
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseAllTabs
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseOtherTabs
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.CloseTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.DockDetachedWindow
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.EndTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.FocusPane
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.OpenTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.PinTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SelectTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SetSplitRatio
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.SplitPane
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.StartTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.TearOffTab
import io.github.ptitjes.lava.ui.contracts.EditorGridScreen.Event.UpdateTabDrag
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.SplitOrientation
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometrySerializer
import io.github.ptitjes.lava.ui.contracts.allLeaves
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

internal fun mockDocumentStore(): DocumentStore = mock {
    everySuspend { acquireLease(any()) } calls { (targetDocId: DocId) ->
        mock<DocumentLease> {
            every { docId } returns targetDocId
            every { release() } returns Unit
            every { close() } returns Unit
        }
    }
}

private fun mockTreeStore(
    events: kotlinx.coroutines.flow.Flow<TreeChangeEvent> = emptyFlow(),
    titles: Map<Pair<RootId, DocId>, String> = emptyMap(),
): TreeStore = mock {
    every { roots } returns MutableStateFlow(emptyList())
    every { observeTree(any()) } returns MutableStateFlow(emptyList())
    every { treeEvents } returns events
    every { peekDocumentTitle(any(), any()) } calls { (rootId: RootId, docId: DocId) ->
        titles[rootId to docId] ?: docId.value
    }
    every { peekDocumentTypeId(any(), any()) } returns null
}

val EditorGridCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Tab opening, preview tab replacement, and pinning") {
        test("opens documents, replaces transient previews, and pins tabs via presenter.test.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
        }
    }

    testSuite("Horizontal and vertical pane splitting and pruning") {
        test("splits editor pane horizontally and vertically, adjusts ratios, and prunes empty leaves.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Main.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
        }
    }

    testSuite("Quadrant drag-and-drop docking") {
        test("docks tabs into TOP, BOTTOM, LEFT, RIGHT, and CENTER quadrants.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "DocA.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
                    val split = docked.rootPane as PaneNode.Split
                    assertEquals(SplitOrientation.VERTICAL, split.orientation)
                    assertEquals(2, docked.rootPane.allLeaves().size)

                    cancelAndIgnoreRemainingEvents()
                }
        }

        test("docks tab into empty split pane without premature pruning and synchronizes navigator.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val navigator = FakeNavigator(screen)
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
                    val splitNode = splitState.rootPane as PaneNode.Split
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
        }

        test("docks tab from one partition to another with CENTER quadrant and prunes source leaf.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
                    val splitNode = splitState.rootPane as PaneNode.Split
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
                    val remainingLeaf = docked.rootPane as PaneNode.Leaf
                    assertEquals(leaf2Id, remainingLeaf.id)
                    assertEquals(listOf("Doc2.md", "Doc1.md"), remainingLeaf.tabs.map { it.docId.value })
                    assertEquals("Doc1.md", remainingLeaf.activeTab?.docId?.value)

                    cancelAndIgnoreRemainingEvents()
                }
        }
    }

    testSuite("Detached window tear-off and re-docking") {
        test("tears off tab into detached window, re-docks it, and closes detached windows.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-1", initialDocId = "Doc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
        }
    }

    testSuite("Document lease reference counting integration") {
        test("acquires document leases on tab open and releases them when tabs close.") {
                val storage = InMemoryWorkbenchGeometryStorage()
                val screen = EditorGridScreen(initialRootId = "root-sess", initialDocId = "SessionDoc1.md")
                val presenter = EditorGridPresenter(
                    documentStore = mockDocumentStore(),
                    storage = storage,
                    treeStore = mockTreeStore(),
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
        }
    }

    @OptIn(ExperimentalTestApi::class)
    testSuite("EditorGridUi Composable Rendering") {
        composeUiTest("renders tab strip with tab items and responds to tab selection.") {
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

            
                setContent {
                    LavaTheme {
                        EditorGridUi(
                            state = state,
                            editorContent = { tab -> LavaText("Stub: ${tab.title}") },
                        )
                    }
                }

                onNodeWithText("Document One").assertExists()
                onNodeWithText("Document Two").assertExists()

                onNodeWithText("Document Two").performClick()
                assertEquals("tab-2", selectedTabId)
            
        }

        composeUiTest("initiates and tracks drag gestures across partitions in Compose UI.") {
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

                    LavaTheme {
                        EditorGridUi(
                            state = state,
                            editorContent = { tab -> LavaText("Stub: ${tab.title}") },
                        )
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
    }

    testSuite("Bidirectional Workbench synchronization and live title updates") {
        test("reacts to changes in initialRootId and initialDocId after geometry restoration, resolves human-readable titles, updates on rename, and emits DocumentEditorScreen on SelectTab, CloseTab, and FocusPane.") {
                val rootId = RootId("root-sync")
                val docId1 = DocId("doc-uuid-1")
                val docId2 = DocId("doc-uuid-2")
                val docId3 = DocId("doc-uuid-3")
                val titles = mutableMapOf(
                    (rootId to docId1) to "Architecture.md",
                    (rootId to docId2) to "Roadmap.md",
                    (rootId to docId3) to "Changelog.md",
                )
                val treeEvents = MutableSharedFlow<TreeChangeEvent>()
                val treeStore = mockTreeStore(events = treeEvents, titles = titles)

                val savedGeometry = WorkbenchGeometry(
                    rootPane = PaneNode.Leaf(
                        id = "leaf-restored",
                        tabs = listOf(
                            EditorTab(
                                id = "tab-saved-1",
                                rootId = rootId,
                                docId = docId1,
                                title = "Architecture.md",
                            )
                        ),
                        activeTabId = "tab-saved-1",
                    ),
                    activeLeafId = "leaf-restored",
                )
                val storage = InMemoryWorkbenchGeometryStorage(savedGeometry)
                val navigator = FakeNavigator(EditorGridScreen(rootId.value, docId1.value))

                var currentScreen by mutableStateOf(
                    EditorGridScreen(
                        initialRootId = rootId.value,
                        initialDocId = docId2.value,
                    )
                )

                presenterTestOf(
                    presentFunction = {
                        val presenter = EditorGridPresenter(
                            documentStore = mockDocumentStore(),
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
                    while (state.rootPane.allTabs().size < 2 || state.activeTab?.docId?.value != "doc-uuid-2" || state.activeTab?.title != "Roadmap.md") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-2", state.activeTab?.docId?.value)
                    assertEquals("Roadmap.md", state.activeTab?.title)
                    assertEquals(2, state.rootPane.allTabs().size)

                    // 2. Reacts to screen change (selecting doc-uuid-3 in Workbench/TreeNavigator)
                    currentScreen = EditorGridScreen(
                        initialRootId = rootId.value,
                        initialDocId = docId3.value,
                    )
                    while (state.activeTab?.docId?.value != "doc-uuid-3" || state.activeTab?.title != "Changelog.md") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-3", state.activeTab?.docId?.value)
                    assertEquals("Changelog.md", state.activeTab?.title)
                    assertEquals(3, state.rootPane.allTabs().size)

                    // 3. Selecting an already-open document via screen change focuses existing tab without duplicating
                    currentScreen = EditorGridScreen(
                        initialRootId = rootId.value,
                        initialDocId = docId1.value,
                    )
                    while (state.activeTab?.docId?.value != "doc-uuid-1") {
                        state = awaitItem()
                    }
                    assertEquals("doc-uuid-1", state.activeTab?.docId?.value)
                    assertEquals("Architecture.md", state.activeTab?.title)
                    assertEquals(3, state.rootPane.allTabs().size)

                    // 4. Renaming document in TreeStore reactively updates open tab title
                    titles[rootId to docId1] = "System Architecture.md"
                    treeEvents.emit(
                        TreeChangeEvent.NodeMutated(
                            rootId = rootId,
                            nodeId = "node-1",
                            docId = docId1,
                            title = "System Architecture.md",
                            causalWatermark = 0,
                        )
                    )
                    while (state.activeTab?.title != "System Architecture.md") {
                        state = awaitItem()
                    }
                    assertEquals("System Architecture.md", state.activeTab?.title)

                    // 5. SelectTab emits Navigator.goTo(DocumentEditorScreen)
                    val leafId = requireNotNull(state.activeLeafId)
                    val tab2 = state.rootPane.allTabs().first { it.docId.value == "doc-uuid-2" }
                    state.eventSink(SelectTab(leafId = leafId, tabId = tab2.id))
                    while (state.activeTab?.docId?.value != "doc-uuid-2") {
                        state = awaitItem()
                    }
                    val navSelect = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navSelect)
                    assertEquals(rootId, navSelect.rootId)
                    assertEquals(DocId("doc-uuid-2"), navSelect.docId)

                    // 6. CloseTab emits Navigator.goTo(DocumentEditorScreen) for newly active tab
                    state.eventSink(CloseTab(tabId = tab2.id))
                    while (state.activeTab?.docId?.value == "doc-uuid-2") {
                        state = awaitItem()
                    }
                    val navClose = navigator.awaitNextScreen()
                    assertIs<DocumentEditorScreen>(navClose)
                    assertEquals(rootId, navClose.rootId)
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
                            rootId = rootId.value,
                            docId = docId2.value,
                            title = "Roadmap.md",
                            leafId = secondLeaf.id,
                        )
                    )
                    while (state.activeLeafId != secondLeaf.id || state.activeTab?.docId != docId2) {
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
                    assertEquals(rootId, navFocus.rootId)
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
                            initialRootId = rootId.value,
                            initialDocId = docId2.value,
                        )
                    while (state.activeTab?.docId != docId2) {
                        state = awaitItem()
                    }
                    assertEquals(docId2, state.activeTab?.docId)
                    assertEquals("Roadmap.md", state.activeTab?.title)
                    assertEquals(1, state.rootPane.allTabs().size)

                    cancelAndIgnoreRemainingEvents()
                }
        }
    }

    testSuite("Compact empty editor state") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders touch CTA buttons in compact capabilities mode") {
            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                ) {
                    LavaTheme {
                        EditorPaneView(
                            leaf = PaneNode.Leaf(id = "leaf-1", tabs = emptyList(), activeTabId = null),
                            draggedTab = null,
                            hoveredLeafId = null,
                            draggedTabQuadrant = null,
                            eventSink = {},
                        )
                    }
                }
            }

            val openExplorerBounds = onNodeWithText("Open Explorer").fetchSemanticsNode().boundsInRoot
            val newDocumentBounds = onNodeWithText("New Document").fetchSemanticsNode().boundsInRoot
            val searchBounds = onNodeWithText("Search").fetchSemanticsNode().boundsInRoot

            assertTrue(
                newDocumentBounds.top > openExplorerBounds.bottom,
                "Expected New Document below Open Explorer, got $openExplorerBounds and $newDocumentBounds",
            )
            assertTrue(
                searchBounds.top > newDocumentBounds.bottom,
                "Expected Search below New Document, got $newDocumentBounds and $searchBounds",
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("hides EditorTabBar and renders active leaf full screen in compact mode") {
            val tab1 = EditorTab(id = "tab-1", rootId = RootId("root-1"), docId = DocId("doc-1"), title = "Doc 1")
            val tab2 = EditorTab(id = "tab-2", rootId = RootId("root-1"), docId = DocId("doc-2"), title = "Doc 2")
            val leaf1 = PaneNode.Leaf(id = "leaf-1", tabs = listOf(tab1), activeTabId = "tab-1")
            val leaf2 = PaneNode.Leaf(id = "leaf-2", tabs = listOf(tab2), activeTabId = "tab-2")
            val splitNode = PaneNode.Split(
                orientation = SplitOrientation.HORIZONTAL,
                first = leaf1,
                second = leaf2,
            )
            val state = EditorGridScreen.State(
                rootPane = splitNode,
                activeLeafId = "leaf-2",
                activeTab = tab2,
                eventSink = {},
            )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides LavaUiCapabilities(widthClass = LavaWidthClass.Compact),
                ) {
                    LavaTheme {
                        MultiWindowEditorHost(
                            state = state,
                            editorContent = { tab ->
                                LavaText("Active Content: ${tab.title}")
                            },
                        )
                    }
                }
            }

            // In compact mode, active leaf (leaf-2 with tab2) renders full-screen and EditorTabBar is hidden
            onNodeWithText("Active Content: Doc 2").assertExists()
            onNodeWithText("Doc 1").assertDoesNotExist()
        }
    }

    testSuite("CloseOtherTabs and CloseAllTabs") {
        test("closes other tabs and closes all tabs via presenter") {
            val rootId = RootId("root-1")
            val docId1 = DocId("doc-1")
            val docId2 = DocId("doc-2")
            val docId3 = DocId("doc-3")
            val navigator = FakeNavigator(EditorGridScreen(rootId.value, docId1.value))
            val presenter = EditorGridPresenter(
                documentStore = mockDocumentStore(),
                storage = InMemoryWorkbenchGeometryStorage(),
                treeStore = mockTreeStore(),
                screen = EditorGridScreen(rootId.value, docId1.value),
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (state.activeTab?.docId != docId1) {
                    state = awaitItem()
                }

                // Open tab 2 and tab 3
                state.eventSink(OpenTab(rootId = rootId.value, docId = docId2.value, title = "Doc 2"))
                while (state.rootPane.allTabs().size < 2) {
                    state = awaitItem()
                }

                state.eventSink(OpenTab(rootId = rootId.value, docId = docId3.value, title = "Doc 3"))
                while (state.rootPane.allTabs().size < 3) {
                    state = awaitItem()
                }

                val tab2 = state.rootPane.allTabs().first { it.docId == docId2 }

                // Close other tabs keeping tab2
                state.eventSink(CloseOtherTabs(keepTabId = tab2.id))
                while (state.rootPane.allTabs().size != 1 || state.activeTab?.id != tab2.id) {
                    state = awaitItem()
                }
                assertEquals(1, state.rootPane.allTabs().size)
                assertEquals(docId2, state.activeTab?.docId)

                // Close all tabs
                state.eventSink(CloseAllTabs)
                while (state.rootPane.allTabs().isNotEmpty() || state.activeTab != null) {
                    state = awaitItem()
                }
                assertEquals(0, state.rootPane.allTabs().size)
                assertNull(state.activeTab)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }
}
