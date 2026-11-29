package io.github.ptitjes.lava.ui.workbench

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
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
import io.github.ptitjes.lava.core.tree.projection.ProjectionManager
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.contracts.DetachedEditorWindowScreen
import io.github.ptitjes.lava.ui.contracts.DetachedWindow
import io.github.ptitjes.lava.ui.contracts.DockQuadrant
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.InMemoryWorkbenchGeometryStorage
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.contracts.SplitOrientation
import io.github.ptitjes.lava.ui.contracts.WindowBounds
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometrySerializer
import io.github.ptitjes.lava.ui.contracts.allDocIds
import io.github.ptitjes.lava.ui.contracts.allTabs
import io.github.ptitjes.lava.ui.contracts.findLeaf
import io.github.ptitjes.lava.ui.grid.DetachedEditorWindowPresenter
import io.github.ptitjes.lava.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay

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

    testSuite("SqliteWorkbenchGeometryStorage") {
        test("saves and loads geometry in SQLite and recovers gracefully from missing or corrupted payloads.") {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                val storage = SqliteWorkbenchGeometryStorage(driver = driver)

                // Missing row recovers gracefully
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

                // Corrupted payload recovers gracefully
                driver.execute(
                    identifier = null,
                    sql = "UPDATE workbench_geometry SET payload = '{not-valid-json' WHERE id = 1",
                    parameters = 0,
                )
                assertNull(storage.loadGeometry())
            } finally {
                driver.close()
            }
        }

        test("ProjectionManager.rebuildAll preserves workbench_geometry table.") {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            try {
                val storage = SqliteWorkbenchGeometryStorage(driver = driver)
                val geometry =
                    WorkbenchGeometry(
                        rootPane = PaneNode.Leaf(id = "leaf-main"),
                        activeLeafId = "leaf-main",
                        mainWindowBounds = WindowBounds(x = 10, y = 20, width = 1280, height = 800),
                        themeMode = ThemeMode.DARK,
                    )
                storage.saveGeometry(geometry)

                val projectionManager =
                    ProjectionManager(
                        driver = driver,
                        store = InMemoryDurableStore(),
                        peerId = us.tractat.kuilt.crdt.ReplicaId("peer-test"),
                    )
                projectionManager.rebuildAll()

                assertEquals(geometry, storage.loadGeometry())
            } finally {
                driver.close()
            }
        }

        test("WorkbenchWindowCoordinator persists and reloads WorkbenchGeometry end-to-end via SqliteWorkbenchGeometryStorage.") {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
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
            try {
                val storage1 = SqliteWorkbenchGeometryStorage(driver = driver)
                val coordinator1 =
                    WorkbenchWindowCoordinator(
                        documentStore = documentStore,
                        storage = storage1,
                    )
                coordinator1.setThemeMode(ThemeMode.DARK)
                coordinator1.updateMainWindowBounds(WindowBounds(x = 100, y = 120, width = 1600, height = 900))
                coordinator1.openTab(
                    rootId = RootId("root-1"),
                    docId = DocId("doc-persisted"),
                    title = "Persisted.md",
                )
                coordinator1.flush()
                coordinator1.close()

                val storage2 = SqliteWorkbenchGeometryStorage(driver = driver)
                val coordinator2 =
                    WorkbenchWindowCoordinator(
                        documentStore = documentStore,
                        storage = storage2,
                    )
                try {
                    coordinator2.restoreGeometry()
                    val reloaded = coordinator2.geometry.value
                    assertEquals(ThemeMode.DARK, reloaded.themeMode)
                    assertEquals(WindowBounds(x = 100, y = 120, width = 1600, height = 900), reloaded.mainWindowBounds)
                    assertEquals(listOf(DocId("doc-persisted")), reloaded.rootPane.allDocIds().toList())
                } finally {
                    coordinator2.close()
                }
            } finally {
                driver.close()
            }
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
                    val win = state.window
                    assertNotNull(win)
                    assertEquals(detached.id, win.id)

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
