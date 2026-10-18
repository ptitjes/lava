package io.github.ptitjes.lava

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
import io.github.ptitjes.lava.core.circuit.allLeaves
import io.github.ptitjes.lava.core.circuit.allTabs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val EditorGridUiTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Editor Grid Presenter UI Interaction & State Binding") {
        test("opens documents, selects tabs, and manages transient preview state.") {
            val presenter = EditorGridPresenter(
                initialScreen = EditorGridScreen("root-ui-1", "Doc1.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.activeTab?.docId == "Doc1.md" }
            val firstTabId = flow.value.activeTab!!.id

            // Open transient preview Doc2.md
            flow.value.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = "root-ui-1",
                    docId = "Doc2.md",
                    title = "Doc2.md",
                    isPreview = true,
                )
            )

            waitUntil { flow.value.activeTab?.docId == "Doc2.md" }
            assertTrue(flow.value.activeTab?.isPreview == true)

            // Open transient preview Doc3.md -> replaces Doc2.md
            flow.value.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = "root-ui-1",
                    docId = "Doc3.md",
                    title = "Doc3.md",
                    isPreview = true,
                )
            )

            waitUntil { flow.value.activeTab?.docId == "Doc3.md" }
            val allTabDocs = flow.value.rootPane.allTabs().map { it.docId }
            assertEquals(listOf("Doc1.md", "Doc3.md"), allTabDocs)

            // Pin Doc3.md
            val doc3TabId = flow.value.activeTab!!.id
            flow.value.eventSink(EditorGridUiEvent.PinTab(doc3TabId))
            waitUntil { flow.value.activeTab?.isPinned == true && flow.value.activeTab?.isPreview == false }

            // Select Doc1.md tab
            flow.value.eventSink(
                EditorGridUiEvent.SelectTab(
                    leafId = flow.value.activeLeafId!!,
                    tabId = firstTabId,
                )
            )
            waitUntil { flow.value.activeTab?.docId == "Doc1.md" }

            scope.cancel()
        }

        test("splits editor pane and updates split ratios.") {
            val presenter = EditorGridPresenter(
                initialScreen = EditorGridScreen("root-ui-2", "Main.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.activeTab?.docId == "Main.md" }
            val mainLeafId = flow.value.activeLeafId!!

            // Split pane horizontally
            flow.value.eventSink(
                EditorGridUiEvent.SplitPane(
                    leafId = mainLeafId,
                    orientation = SplitOrientation.HORIZONTAL,
                )
            )

            waitUntil { flow.value.rootPane is PaneNode.Split }
            val splitNode = flow.value.rootPane as PaneNode.Split
            assertEquals(SplitOrientation.HORIZONTAL, splitNode.orientation)
            assertEquals(2, flow.value.rootPane.allLeaves().size)

            // Adjust ratio
            flow.value.eventSink(EditorGridUiEvent.SetSplitRatio(splitNode.id, 0.7f))
            waitUntil { (flow.value.rootPane as PaneNode.Split).ratio == 0.7f }

            scope.cancel()
        }

        test("handles tab drag gestures and visual quadrant docking.") {
            val presenter = EditorGridPresenter(
                initialScreen = EditorGridScreen("root-ui-3", "Left.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.activeTab?.docId == "Left.md" }
            val leftLeafId = flow.value.activeLeafId!!

            // Open Right.md
            flow.value.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = "root-ui-3",
                    docId = "Right.md",
                    title = "Right.md",
                )
            )
            waitUntil { flow.value.rootPane.allTabs().size == 2 }

            val rightTab = flow.value.rootPane.allTabs().first { it.docId == "Right.md" }

            // Start Drag
            flow.value.eventSink(EditorGridUiEvent.StartTabDrag(rightTab))
            waitUntil { flow.value.draggedTab?.id == rightTab.id }

            // Drag over left pane with RIGHT quadrant
            flow.value.eventSink(EditorGridUiEvent.UpdateTabDrag(leftLeafId, DockQuadrant.RIGHT))
            waitUntil { flow.value.hoveredLeafId == leftLeafId && flow.value.draggedTabQuadrant == DockQuadrant.RIGHT }

            // End drag (drop)
            flow.value.eventSink(EditorGridUiEvent.EndTabDrag(leftLeafId, DockQuadrant.RIGHT))
            waitUntil { flow.value.draggedTab == null && flow.value.rootPane is PaneNode.Split }

            val rootSplit = flow.value.rootPane as PaneNode.Split
            assertEquals(SplitOrientation.HORIZONTAL, rootSplit.orientation)
            val leaves = rootSplit.allLeaves()
            assertEquals(2, leaves.size)
            assertEquals("Left.md", leaves[0].tabs.first().docId)
            assertEquals("Right.md", leaves[1].tabs.first().docId)

            scope.cancel()
        }

        test("manages multi-window tear-off, floating detached windows, and redocking.") {
            val presenter = EditorGridPresenter(
                initialScreen = EditorGridScreen("root-ui-4", "Primary.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.activeTab?.docId == "Primary.md" }

            // Open Secondary.md
            flow.value.eventSink(
                EditorGridUiEvent.OpenTab(
                    rootId = "root-ui-4",
                    docId = "Secondary.md",
                    title = "Secondary.md",
                )
            )
            waitUntil { flow.value.rootPane.allTabs().size == 2 }
            val secondaryTab = flow.value.rootPane.allTabs().first { it.docId == "Secondary.md" }

            // Tear off Secondary.md into a detached window
            flow.value.eventSink(
                EditorGridUiEvent.TearOffTab(
                    tabId = secondaryTab.id,
                    bounds = WindowBounds(120, 120, 800, 600),
                )
            )

            waitUntil { flow.value.detachedWindows.isNotEmpty() }
            assertEquals(1, flow.value.detachedWindows.size)
            val detachedWindow = flow.value.detachedWindows.first()
            assertEquals("Secondary.md", detachedWindow.title)
            assertEquals(1, flow.value.rootPane.allTabs().size)

            // Redock detached window back into main grid
            val mainLeafId = flow.value.rootPane.allLeaves().first().id
            flow.value.eventSink(
                EditorGridUiEvent.DockDetachedWindow(
                    windowId = detachedWindow.windowId,
                    targetLeafId = mainLeafId,
                    quadrant = DockQuadrant.CENTER,
                )
            )

            waitUntil { flow.value.detachedWindows.isEmpty() }
            assertEquals(2, flow.value.rootPane.allTabs().size)

            scope.cancel()
        }
    }
}
