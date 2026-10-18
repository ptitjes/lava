package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.CommandPaletteCatalog
import io.github.ptitjes.lava.core.circuit.CommandPaletteItem
import io.github.ptitjes.lava.core.circuit.OmnisearchPresenter
import io.github.ptitjes.lava.core.circuit.OmnisearchScreen
import io.github.ptitjes.lava.core.circuit.OmnisearchUiEvent
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.SearchDocumentMetadata
import io.github.ptitjes.lava.core.repository.SearchResultItemState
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
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private fun createSqliteDriver(): SqlDriver {
    return JdbcSqliteDriver("jdbc:sqlite:file:omni_test_${System.nanoTime()}?mode=memory&cache=shared")
}

@OptIn(ExperimentalCoroutinesApi::class)
val OmnibarAndCompositeSearchTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Composite Utility Scoring & Multi-Criteria Ranking") {

        test("Utility scoring prioritizes exact title prefix over body content match.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            engine.createRoot("Workspace", rootId = "ws-1")

            // Doc 1: Title starts with "Architecture"
            val doc1 = engine.openDocument("doc-arch", "ws-1")
            doc1.appendText("High level notes and references.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-arch",
                    rootId = "ws-1",
                    title = "Architecture Overview",
                    path = "docs/architecture.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-arch", "ws-1", "Architecture Overview")

            // Doc 2: Body mentions "Architecture" many times, title is "System Design"
            val doc2 = engine.openDocument("doc-design", "ws-1")
            doc2.appendText("Architecture Architecture Architecture deep dive into system architecture.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-design",
                    rootId = "ws-1",
                    title = "System Design",
                    path = "docs/design.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-design", "ws-1", "System Design")

            engine.flushSearchIndex()

            val results = searchRepo.searchComposite("Architecture")
            assertTrue(results.size >= 2)
            assertEquals("doc-arch", results[0].docId, "Exact title prefix must rank first")
            assertTrue(results[0].score > results[1].score)
        }

        test("Word boundary match in title ranks above body-only matches.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            engine.createRoot("Workspace", rootId = "ws-1")

            // Doc 1: Title contains word starting with "Engine" (e.g., "Game Engine Core")
            val doc1 = engine.openDocument("doc-game", "ws-1")
            doc1.appendText("Basic graphics logic.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-game",
                    rootId = "ws-1",
                    title = "Game Engine Core",
                    path = "src/engine.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-game", "ws-1", "Game Engine Core")

            // Doc 2: Title does not match, but body contains "engine"
            val doc2 = engine.openDocument("doc-car", "ws-1")
            doc2.appendText("An engine powers the vehicle efficiently.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-car",
                    rootId = "ws-1",
                    title = "Automobile Specs",
                    path = "specs/auto.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-car", "ws-1", "Automobile Specs")

            engine.flushSearchIndex()

            val results = searchRepo.searchComposite("Engine")
            assertTrue(results.size >= 2)
            assertEquals("doc-game", results[0].docId)
            assertTrue(results[0].score > results[1].score)
        }

        test("Path alias filter (@) extracts path matches and boosts path alias candidates.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            engine.createRoot("Workspace", rootId = "ws-1")

            val doc1 = engine.openDocument("doc-router", "ws-1")
            doc1.appendText("Routing table configuration.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-router",
                    rootId = "ws-1",
                    title = "Network Config",
                    path = "lava:alice/infra/router.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-router", "ws-1", "Network Config")

            val doc2 = engine.openDocument("doc-general", "ws-1")
            doc2.appendText("General network configuration overview.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-general",
                    rootId = "ws-1",
                    title = "Network Config",
                    path = "docs/general.md",
                    isPinned = false,
                    lastModified = 1000L,
                )
            )
            engine.indexDocumentText("doc-general", "ws-1", "Network Config")

            engine.flushSearchIndex()

            // Filter with @infra
            val results = searchRepo.searchComposite("@infra")
            assertEquals(1, results.size)
            assertEquals("doc-router", results[0].docId)
        }

        test("Recency decay and offline pinned boosts increase candidate score.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            engine.createRoot("Workspace", rootId = "ws-1")

            val now = 1_000_000_000L

            // Doc 1: Pinned, recent
            val doc1 = engine.openDocument("doc-recent-pinned", "ws-1")
            doc1.appendText("Project roadmap and milestones.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-recent-pinned",
                    rootId = "ws-1",
                    title = "Roadmap",
                    path = "roadmap.md",
                    isPinned = true,
                    lastModified = now - 1000L,
                )
            )
            engine.indexDocumentText("doc-recent-pinned", "ws-1", "Roadmap")

            // Doc 2: Not pinned, old (30 days ago = 30 * 86400 * 1000 ms = 2592000000 ms)
            val doc2 = engine.openDocument("doc-old-unpinned", "ws-1")
            doc2.appendText("Project roadmap legacy archive.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-old-unpinned",
                    rootId = "ws-1",
                    title = "Roadmap",
                    path = "archive/roadmap.md",
                    isPinned = false,
                    lastModified = now - 2_592_000_000L,
                )
            )
            engine.indexDocumentText("doc-old-unpinned", "ws-1", "Roadmap")

            engine.flushSearchIndex()

            val results = searchRepo.searchComposite("Roadmap", now = now)
            assertEquals(2, results.size)
            assertEquals("doc-recent-pinned", results[0].docId)
            assertTrue(results[0].score > results[1].score + 150.0, "Pinned boost + recency should give >150 lead")
        }

        test("Empty query returns recent documents sorted by recency and pinned status.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            val now = 10_000_000L

            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-a",
                    rootId = "ws-1",
                    title = "Doc A",
                    path = "a.md",
                    isPinned = false,
                    lastModified = now - 50_000L,
                )
            )
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-b",
                    rootId = "ws-1",
                    title = "Doc B",
                    path = "b.md",
                    isPinned = true,
                    lastModified = now - 10_000L,
                )
            )

            val results = searchRepo.searchComposite("", now = now)
            assertEquals(2, results.size)
            assertEquals("doc-b", results[0].docId)
            assertEquals("doc-a", results[1].docId)
        }
    }

    testSuite("Highlight Match Snippets") {
        test("FTS snippets contain highlight delimiters formatted for theme styling.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            engine.createRoot("Workspace", rootId = "ws-1")

            val doc = engine.openDocument("doc-highlight", "ws-1")
            doc.appendText("Lava establishes a composite, keyboard-driven Quick Switcher modal.")
            searchRepo.registerDocumentMetadata(
                SearchDocumentMetadata(
                    docId = "doc-highlight",
                    rootId = "ws-1",
                    title = "Lava Quick Switcher",
                    path = "docs/switcher.md",
                )
            )
            engine.indexDocumentText("doc-highlight", "ws-1", "Lava Quick Switcher")
            engine.flushSearchIndex()

            val results = searchRepo.searchComposite("keyboard")
            assertEquals(1, results.size)
            val snippet = results[0].snippet
            assertTrue(
                snippet.contains("[HIGHLIGHT]keyboard[/HIGHLIGHT]") || snippet.contains("<mark>keyboard</mark>"),
                "Snippet must contain highlight delimiters: $snippet"
            )
        }
    }

    testSuite("OmnisearchPresenter & Command Palette Execution") {

        test("Typing '>' activates command palette mode and filters workbench commands.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            val screen = OmnisearchScreen()
            val presenter = OmnisearchPresenter(searchRepo, screen)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            assertFalse(stateFlow.value.isCommandMode)

            // Switch to command mode
            stateFlow.value.eventSink(OmnisearchUiEvent.UpdateQuery(">"))
            waitUntil { stateFlow.value.isCommandMode && stateFlow.value.commandItems.isNotEmpty() }

            val allCommandsCount = stateFlow.value.commandItems.size
            assertTrue(allCommandsCount >= 5)

            // Filter for Sidebar
            stateFlow.value.eventSink(OmnisearchUiEvent.UpdateQuery(">Sidebar"))
            waitUntil {
                stateFlow.value.commandItems.isNotEmpty() &&
                    stateFlow.value.commandItems.all { it.title.contains("Sidebar", ignoreCase = true) || it.category.contains("Sidebar", ignoreCase = true) }
            }

            scope.cancel()
        }

        test("Keyboard navigation delta moves selection across search results and commands.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            val screen = OmnisearchScreen()
            val presenter = OmnisearchPresenter(searchRepo, screen)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            stateFlow.value.eventSink(OmnisearchUiEvent.UpdateQuery(">"))
            waitUntil { stateFlow.value.isCommandMode && stateFlow.value.commandItems.size > 2 }

            assertEquals(0, stateFlow.value.selectedIndex)

            // Move selection down by 1
            stateFlow.value.eventSink(OmnisearchUiEvent.MoveSelection(1))
            waitUntil { stateFlow.value.selectedIndex == 1 }

            // Move selection down by 1 again
            stateFlow.value.eventSink(OmnisearchUiEvent.MoveSelection(1))
            waitUntil { stateFlow.value.selectedIndex == 2 }

            // Move selection up by 1
            stateFlow.value.eventSink(OmnisearchUiEvent.MoveSelection(-1))
            waitUntil { stateFlow.value.selectedIndex == 1 }

            scope.cancel()
        }

        test("Executing selected command triggers command action handler.") {
            val driver = createSqliteDriver()
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "peer-omni-1", projectionDriver = driver)
            val searchRepo = LavaSearchRepository(engine)

            var executedCommandId: String? = null

            val screen = OmnisearchScreen()
            val presenter = OmnisearchPresenter(
                repository = searchRepo,
                screen = screen,
                onCommandExecuted = { cmdId -> executedCommandId = cmdId },
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            stateFlow.value.eventSink(OmnisearchUiEvent.UpdateQuery(">Toggle Primary Sidebar"))
            waitUntil { stateFlow.value.commandItems.isNotEmpty() && stateFlow.value.commandItems.first().id == "workbench:toggle-sidebar" }

            stateFlow.value.eventSink(OmnisearchUiEvent.ExecuteSelected)
            waitUntil { executedCommandId == "workbench:toggle-sidebar" }

            scope.cancel()
        }
    }
}
