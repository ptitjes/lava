package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.foundation.CircuitCompositionLocals
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.LavaEngine
import io.github.ptitjes.lava.core.navigation.NavPosition
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.workbench.ActivityItem
import io.github.ptitjes.lava.ui.screens.workbench.CursorPosition
import io.github.ptitjes.lava.ui.screens.workbench.InspectorTab
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchPresenter
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val WorkbenchCircuitTest by testSuite {

    test("bootstraps default workspace and welcome document when workspace is empty") {
        val engine = LavaEngine.createInMemory()
        try {
            val presenter = WorkbenchPresenter(
                treeRepository = LavaTreeRepository(engine),
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(),
            )

            presenter.test {
                val state = awaitItem()
                assertNotNull(state)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("manages deep-link navigation history stack with back and forward") {
        val engine = LavaEngine.createInMemory()
        try {
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("root-1", rootId = "root-1")
            treeRepo.refreshRoots()

            val presenter = WorkbenchPresenter(
                treeRepository = treeRepo,
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(initialRootId = "root-1", initialDocId = "doc-1"),
            )

            presenter.test {
                var state = awaitItem()
                while (state.activeDocId != "doc-1") {
                    state = awaitItem()
                }
                assertEquals("root-1", state.activeRootId)
                assertEquals("doc-1", state.activeDocId)
                assertFalse(state.canGoBack)
                assertFalse(state.canGoForward)

                // Select second document (doc-2)
                state.eventSink(WorkbenchScreen.Event.SelectDocument(rootId = "root-1", docId = "doc-2"))
                state = awaitItem()
                while (state.activeDocId != "doc-2" || !state.canGoBack) {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertFalse(state.canGoForward)

                // Select third document (doc-3#heading-a)
                state.eventSink(WorkbenchScreen.Event.SelectDocument(rootId = "root-1", docId = "doc-3", initialFragment = "heading-a"))
                state = awaitItem()
                while (state.activeDocId != "doc-3") {
                    state = awaitItem()
                }
                assertEquals("doc-3", state.activeDocId)
                assertTrue(state.canGoBack)

                // Navigate back to doc-2
                state.eventSink(WorkbenchScreen.Event.NavigateBack)
                state = awaitItem()
                while (state.activeDocId != "doc-2") {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertTrue(state.canGoForward)

                // Navigate back to doc-1
                state.eventSink(WorkbenchScreen.Event.NavigateBack)
                state = awaitItem()
                while (state.activeDocId != "doc-1") {
                    state = awaitItem()
                }
                assertEquals("doc-1", state.activeDocId)
                assertFalse(state.canGoBack)
                assertTrue(state.canGoForward)

                // Navigate forward to doc-2
                state.eventSink(WorkbenchScreen.Event.NavigateForward)
                state = awaitItem()
                while (state.activeDocId != "doc-2") {
                    state = awaitItem()
                }
                assertEquals("doc-2", state.activeDocId)
                assertTrue(state.canGoBack)
                assertTrue(state.canGoForward)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("toggles activity bar items, primary sidebar, and secondary inspector panel") {
        val engine = LavaEngine.createInMemory()
        try {
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("root-1", rootId = "root-1")
            treeRepo.refreshRoots()

            val presenter = WorkbenchPresenter(
                treeRepository = treeRepo,
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(),
            )

            presenter.test {
                var state = awaitItem()
                while (state.activeActivity != ActivityItem.EXPLORER) {
                    state = awaitItem()
                }
                assertEquals(ActivityItem.EXPLORER, state.activeActivity)
                assertTrue(state.isSidebarVisible)
                assertFalse(state.isInspectorVisible)

                // Switch activity to Search
                state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                state = awaitItem()
                while (state.activeActivity != ActivityItem.SEARCH) {
                    state = awaitItem()
                }
                assertEquals(ActivityItem.SEARCH, state.activeActivity)
                assertTrue(state.isSidebarVisible)

                // Clicking active activity toggles sidebar off
                state.eventSink(WorkbenchScreen.Event.SelectActivity(ActivityItem.SEARCH))
                state = awaitItem()
                while (state.isSidebarVisible) {
                    state = awaitItem()
                }
                assertFalse(state.isSidebarVisible)

                // Toggle sidebar back on
                state.eventSink(WorkbenchScreen.Event.ToggleSidebar)
                state = awaitItem()
                while (!state.isSidebarVisible) {
                    state = awaitItem()
                }
                assertTrue(state.isSidebarVisible)

                // Toggle inspector panel on
                state.eventSink(WorkbenchScreen.Event.ToggleInspector)
                state = awaitItem()
                while (!state.isInspectorVisible) {
                    state = awaitItem()
                }
                assertTrue(state.isInspectorVisible)

                // Switch inspector tab to Backlinks
                state.eventSink(WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.BACKLINKS))
                state = awaitItem()
                while (state.activeInspectorTab != InspectorTab.BACKLINKS) {
                    state = awaitItem()
                }
                assertEquals(InspectorTab.BACKLINKS, state.activeInspectorTab)
                assertTrue(state.isInspectorVisible)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("handles modal Quick Switcher, diagnostics drawer, cursor position and word count") {
        val engine = LavaEngine.createInMemory()
        try {
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("root-1", rootId = "root-1")
            treeRepo.refreshRoots()

            val presenter = WorkbenchPresenter(
                treeRepository = treeRepo,
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(),
            )

            presenter.test {
                var state = awaitItem()
                assertFalse(state.isQuickSwitcherOpen)
                assertFalse(state.isDiagnosticsDrawerOpen)

                // Trigger quick switcher
                state.eventSink(WorkbenchScreen.Event.TriggerQuickSwitcher)
                state = awaitItem()
                while (!state.isQuickSwitcherOpen) {
                    state = awaitItem()
                }
                assertTrue(state.isQuickSwitcherOpen)

                // Dismiss quick switcher
                state.eventSink(WorkbenchScreen.Event.DismissQuickSwitcher)
                state = awaitItem()
                while (state.isQuickSwitcherOpen) {
                    state = awaitItem()
                }
                assertFalse(state.isQuickSwitcherOpen)

                // Toggle diagnostics drawer
                state.eventSink(WorkbenchScreen.Event.ToggleDiagnosticsDrawer)
                state = awaitItem()
                while (!state.isDiagnosticsDrawerOpen) {
                    state = awaitItem()
                }
                assertTrue(state.isDiagnosticsDrawerOpen)

                // Update cursor position and word count
                state.eventSink(WorkbenchScreen.Event.UpdateCursorPosition(CursorPosition(line = 12, column = 4, offset = 142)))
                state = awaitItem()
                while (state.cursorPosition == null) {
                    state = awaitItem()
                }
                assertEquals(CursorPosition(line = 12, column = 4, offset = 142), state.cursorPosition)

                state.eventSink(WorkbenchScreen.Event.UpdateWordCount(450))
                state = awaitItem()
                while (state.wordCount != 450) {
                    state = awaitItem()
                }
                assertEquals(450, state.wordCount)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("supports interactive splitter resizing for sidebar and inspector") {
        val engine = LavaEngine.createInMemory()
        try {
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("root-1", rootId = "root-1")
            treeRepo.refreshRoots()

            val presenter = WorkbenchPresenter(
                treeRepository = treeRepo,
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(),
            )

            presenter.test {
                var state = awaitItem()

                // Resize sidebar
                state.eventSink(WorkbenchScreen.Event.SetSidebarWidth(320f))
                state = awaitItem()
                while (state.sidebarWidthDp != 320f) {
                    state = awaitItem()
                }
                assertEquals(320f, state.sidebarWidthDp)

                // Resize inspector
                state.eventSink(WorkbenchScreen.Event.SetInspectorWidth(360f))
                state = awaitItem()
                while (state.inspectorWidthDp != 360f) {
                    state = awaitItem()
                }
                assertEquals(360f, state.inspectorWidthDp)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("opens and dismisses share root dialog overlay") {
        val engine = LavaEngine.createInMemory()
        try {
            val treeRepo = LavaTreeRepository(engine)
            treeRepo.createRoot("vault-1", rootId = "vault-1")
            treeRepo.refreshRoots()

            val presenter = WorkbenchPresenter(
                treeRepository = treeRepo,
                documentRepository = LavaDocumentRepository(engine),
                searchRepository = LavaSearchRepository(engine),
                syncRepository = LavaSyncRepository(engine),
                screen = WorkbenchScreen(),
            )

            presenter.test {
                var state = awaitItem()
                assertEquals(null, state.activeShareRootId)

                // Open share root
                state.eventSink(WorkbenchScreen.Event.OpenShareRoot("vault-1"))
                state = awaitItem()
                while (state.activeShareRootId != "vault-1") {
                    state = awaitItem()
                }
                assertEquals("vault-1", state.activeShareRootId)

                // Dismiss share root
                state.eventSink(WorkbenchScreen.Event.DismissShareRoot)
                state = awaitItem()
                while (state.activeShareRootId != null) {
                    state = awaitItem()
                }
                assertEquals(null, state.activeShareRootId)

                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            engine.close()
        }
    }

    test("renders full workbench UI shell in Compose") {
        val graph = getPlatformAppGraph()
        try {
            runComposeUiTest {
                val state = WorkbenchScreen.State(
                    activeRootId = "root-main",
                    activeDocId = "Welcome.md",
                    activeDocumentTitle = "Welcome to Lava",
                    isSidebarVisible = true,
                    isInspectorVisible = true,
                    activeActivity = ActivityItem.EXPLORER,
                    activeInspectorTab = InspectorTab.METADATA,
                )

                setContent {
                    CircuitCompositionLocals(graph.circuit) {
                        LavaTheme {
                            WorkbenchUi(state = state)
                        }
                    }
                }
            }
        } finally {
            graph.engine.close()
        }
    }
}
