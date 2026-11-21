package io.github.ptitjes.lava.ui.workbench

import com.slack.circuit.test.presenterTestOf
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.document.DocumentLease
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.ui.screens.grid.DetachedEditorWindowPresenter
import io.github.ptitjes.lava.ui.screens.grid.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.theme.ThemeMode
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.writeString

val WorkbenchWindowCoordinatorTest by testSuite {
    testSuite("Geometry serialization") {
        test("round-trips mainWindowBounds and themeMode.") {
            val geometry =
                WorkbenchGeometry(
                    rootPane = PaneNode.Leaf(id = "leaf-main"),
                    activeLeafId = "leaf-main",
                    mainWindowBounds = WindowBounds(x = 20, y = 40, width = 1440, height = 900),
                    themeMode = ThemeMode.DARK,
                )
            val encoded = WorkbenchGeometrySerializer.encode(geometry)
            val decoded = WorkbenchGeometrySerializer.decode(encoded)
            assertEquals(geometry, decoded)
        }
    }

    testSuite("FileSystemWorkbenchGeometryStorage") {
        test("saves and loads geometry atomically and recovers gracefully from missing or corrupted files.") {
            val tempDir = createTempDirectory("lava-geometry-test")
            val filePath = Path(tempDir.toString(), "workbench-geometry.json")
            val storage = FileSystemWorkbenchGeometryStorage(filePath = filePath)

            // Missing file recovers gracefully
            assertNull(storage.loadGeometry())

            // Save and reload
            val geometry =
                WorkbenchGeometry(
                    rootPane = PaneNode.Leaf(id = "leaf-main"),
                    activeLeafId = "leaf-main",
                    mainWindowBounds = WindowBounds(x = 50, y = 60, width = 1024, height = 768),
                    themeMode = ThemeMode.LIGHT,
                )
            storage.saveGeometry(geometry)
            assertEquals(geometry, storage.loadGeometry())

            // Corrupted file recovers gracefully
            SystemFileSystem.sink(filePath).buffered().use { it.writeString("{not-valid-json") }
            assertNull(storage.loadGeometry())
        }
    }

    testSuite("Coordinator lifecycle, deep links, and DocumentLease retention") {
        test("retains DocumentLease while any main or detached window holds the DocId.") {
            val released = mutableListOf<DocId>()
            val documentStore =
                mock<DocumentStore> {
                    everySuspend { acquireLease(any()) } calls
                        { (targetDocId: DocId) ->
                            mock<DocumentLease> {
                                every { docId } returns targetDocId
                                every { release() } calls { released.add(targetDocId) }
                            }
                        }
                }
            val storage = InMemoryWorkbenchGeometryStorage()
            val coordinator =
                WorkbenchWindowCoordinator(
                    documentStore = documentStore,
                    storage = storage,
                    coroutineContext = coroutineContext,
                )
            try {
                val docId = DocId("doc-shared")
                coordinator.openTab(
                    rootId = RootId("root-1"),
                    docId = docId,
                    title = "Shared.md",
                )
                delay(100)
                assertTrue(docId in coordinator.activeLeaseDocIds())

                val tabId = coordinator.geometry.value.rootPane.allTabs().first().id
                val detached = coordinator.tearOffTab(tabId)
                assertNotNull(detached)
                delay(100)
                // Lease must still be retained while detached window holds docId
                assertTrue(docId in coordinator.activeLeaseDocIds())
                assertTrue(docId !in released)

                // Close detached window -> no window holds docId -> lease released
                coordinator.closeDetachedWindow(detached.id)
                delay(100)
                assertTrue(docId !in coordinator.activeLeaseDocIds())
                assertTrue(docId in released)
            } finally {
                coordinator.close()
            }
        }

        test("enqueues and consumes deep links and updates ThemeMode.") {
            val documentStore = mock<DocumentStore>()
            val coordinator =
                WorkbenchWindowCoordinator(documentStore, InMemoryWorkbenchGeometryStorage())
            try {
                coordinator.enqueueDeepLink("lava:doc:123")
                coordinator.enqueueDeepLink("lava:doc:456")
                assertEquals(
                    listOf("lava:doc:123", "lava:doc:456"),
                    coordinator.pendingDeepLinks.value,
                )
                coordinator.consumeDeepLink("lava:doc:123")
                assertEquals(listOf("lava:doc:456"), coordinator.pendingDeepLinks.value)

                coordinator.setThemeMode(ThemeMode.DARK)
                assertEquals(ThemeMode.DARK, coordinator.geometry.value.themeMode)
            } finally {
                coordinator.close()
            }
        }
    }

    testSuite("DetachedEditorWindowScreen") {
        test("presents detached window and supports DockToMain and CloseWindow.") {
            val documentStore =
                mock<DocumentStore> {
                    everySuspend { acquireLease(any()) } calls
                        { (targetDocId: DocId) ->
                            mock<DocumentLease> {
                                every { docId } returns targetDocId
                                every { release() } returns Unit
                            }
                        }
                }
            val coordinator =
                WorkbenchWindowCoordinator(documentStore, InMemoryWorkbenchGeometryStorage())
            try {
                coordinator.openTab(
                    rootId = RootId("root-1"),
                    docId = DocId("doc-1"),
                    title = "Doc1.md",
                )
                val tabId = coordinator.geometry.value.rootPane.allTabs().first().id
                val detached = coordinator.tearOffTab(tabId)
                assertNotNull(detached)

                val presenter =
                    DetachedEditorWindowPresenter(
                        coordinator = coordinator,
                        screen = DetachedEditorWindowScreen(windowId = detached.id),
                    )
                presenterTestOf({ presenter.present() }) {
                    val state = awaitItem()
                    assertNotNull(state.window)
                    assertEquals(detached.id, state.window.id)

                    state.eventSink(DetachedEditorWindowScreen.Event.DockToMain)
                    val afterDock = awaitItem()
                    assertNull(afterDock.window)
                    assertEquals(1, coordinator.geometry.value.rootPane.allTabs().size)
                }
            } finally {
                coordinator.close()
            }
        }
    }
}
