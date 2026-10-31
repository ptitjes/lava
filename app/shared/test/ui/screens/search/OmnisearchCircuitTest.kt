package io.github.ptitjes.lava.search

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.format.mdld.FragmentResolution
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.core.repository.SearchResultItemState
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.search.CommandPaletteCatalog
import io.github.ptitjes.lava.ui.screens.search.CommandPaletteItem
import io.github.ptitjes.lava.ui.screens.search.OmnisearchPresenter
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.ClearQuery
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.Dismiss
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.ExecuteCommand
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.ExecuteSelected
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.MoveSelection
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.SelectResult
import io.github.ptitjes.lava.ui.screens.search.OmnisearchScreen.Event.UpdateQuery
import io.github.ptitjes.lava.ui.screens.search.OmnisearchUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class TestSearchRepository(
    initialResults: List<SearchResultItemState> = emptyList(),
) : SearchRepository {
    private val resultsFlow = MutableStateFlow(initialResults)

    fun setResults(results: List<SearchResultItemState>) {
        resultsFlow.value = results
    }

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> = flow {
        if (query.isEmpty()) {
            emit(resultsFlow.value)
        } else {
            val q = query.lowercase()
            emit(
                resultsFlow.value.filter {
                    it.title.lowercase().contains(q) ||
                        it.snippet.lowercase().contains(q) ||
                        it.path.lowercase().contains(q)
                }
            )
        }
    }

    override fun observeSearch(query: String, debounceMs: Long): Flow<List<SearchResultItemState>> = observeSearch(query)
    override fun observeSearch(queryFlow: Flow<String>, debounceMs: Long): Flow<List<SearchResultItemState>> = flow {
        queryFlow.collect { q ->
            if (q.isEmpty()) {
                emit(resultsFlow.value)
            } else {
                emit(resultsFlow.value.filter { it.title.contains(q, ignoreCase = true) })
            }
        }
    }

    override suspend fun search(query: String): List<SearchResultItemState> = resultsFlow.value
    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> = resultsFlow.value

    override fun registerDocumentMetadata(metadata: io.github.ptitjes.lava.core.repository.SearchDocumentMetadata) {}
    override fun unregisterDocumentMetadata(docId: String) {}

    override fun observeBacklinks(objectIri: String): Flow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>> = flow { emit(emptyList()) }
    override fun observeBacklinks(objectIri: String, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>> = flow { emit(emptyList()) }
    override fun observeBacklinks(objectIriFlow: Flow<String>, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.BacklinkItemState>> = flow { emit(emptyList()) }

    override fun observeForwardConnections(subjectIri: String): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }
    override fun observeForwardConnections(subjectIri: String, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }
    override fun observeForwardConnections(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }

    override fun observeTypedRelationships(subjectIri: String): Flow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>> = flow { emit(emptyList()) }
    override fun observeTypedRelationships(subjectIri: String, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>> = flow { emit(emptyList()) }
    override fun observeTypedRelationships(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.TypedRelationshipState>> = flow { emit(emptyList()) }

    override suspend fun getBacklinks(objectIri: String): List<io.github.ptitjes.lava.core.repository.BacklinkItemState> = emptyList()
    override suspend fun getForwardConnections(subjectIri: String): List<io.github.ptitjes.lava.core.repository.ForwardConnectionState> = emptyList()
    override suspend fun getTypedRelationships(subjectIri: String): List<io.github.ptitjes.lava.core.repository.TypedRelationshipState> = emptyList()

    override fun observeForwardLinks(subjectIri: String): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }
    override fun observeForwardLinks(subjectIri: String, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }
    override fun observeForwardLinks(subjectIriFlow: Flow<String>, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.ForwardConnectionState>> = flow { emit(emptyList()) }

    override fun observeEntities(query: String): Flow<List<io.github.ptitjes.lava.core.repository.EntityItemState>> = flow { emit(emptyList()) }
    override fun observeEntities(query: String, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.EntityItemState>> = flow { emit(emptyList()) }
    override fun observeEntities(queryFlow: Flow<String>, debounceMs: Long): Flow<List<io.github.ptitjes.lava.core.repository.EntityItemState>> = flow { emit(emptyList()) }
    override suspend fun getEntities(query: String): List<io.github.ptitjes.lava.core.repository.EntityItemState> = emptyList()

    override suspend fun queryQuads(
        subject: String?,
        predicate: String?,
        objectIri: String?,
        graph: String?,
        docId: String?,
    ): List<Quad> = emptyList()

    override suspend fun resolveFragment(docId: String, fragment: String): FragmentResolution? = null
    override suspend fun rebuildProjections() {}
    override suspend fun flush() {}

    override fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.BacklinkGroupState>> = flow { emit(emptyList()) }
    override fun observeOutgoingReferences(docId: String, content: String): Flow<List<io.github.ptitjes.lava.core.repository.OutgoingReferenceState>> = flow { emit(emptyList()) }
    override fun observeSemanticAssertionGroups(docId: String, entityIris: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState>> = flow { emit(emptyList()) }
    override fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState>> = flow { emit(emptyList()) }

    override suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String>): List<io.github.ptitjes.lava.core.repository.BacklinkGroupState> = emptyList()
    override suspend fun getOutgoingReferences(docId: String, content: String): List<io.github.ptitjes.lava.core.repository.OutgoingReferenceState> = emptyList()
    override suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String>): List<io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState> = emptyList()
    override suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>): List<io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState> = emptyList()

    override suspend fun convertUnlinkedMentionToLink(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        targetDocId: String,
        docRepo: io.github.ptitjes.lava.core.repository.DocumentRepository?,
    ): Boolean = true

    override suspend fun convertUnlinkedMentionToEntity(
        rootId: String,
        sourceDocId: String,
        offset: Int,
        length: Int,
        mentionText: String,
        entityIri: String,
        predicate: String?,
        docRepo: io.github.ptitjes.lava.core.repository.DocumentRepository?,
    ): Boolean = true
}

val OmnisearchCircuitTest by testSuite {

    testSuite("OmnisearchPresenter reactive state emissions and interactions") {

        test("initial state and FTS5 search query streaming") {
            val doc1 = SearchResultItemState(
                docId = "architecture.md",
                rootId = "root-1",
                title = "System Architecture",
                snippet = "Detailed overview of the [HIGHLIGHT]CRDT[/HIGHLIGHT] layer",
                path = "docs/architecture.md",
            )
            val doc2 = SearchResultItemState(
                docId = "roadmap.md",
                rootId = "root-1",
                title = "Product Roadmap",
                snippet = "Upcoming milestones and releases",
                path = "roadmap.md",
            )

            val searchRepo = TestSearchRepository(listOf(doc1, doc2))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchRepository = searchRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (state.results.isEmpty()) {
                    state = awaitItem()
                }

                assertEquals("", state.query)
                assertFalse(state.isCommandMode)
                assertEquals(2, state.results.size)
                assertEquals(0, state.selectedIndex)

                // Query "Architecture"
                state.eventSink(UpdateQuery("Architecture"))
                var queriedState = awaitItem()
                while (queriedState.query != "Architecture" || queriedState.results.size != 1) {
                    queriedState = awaitItem()
                }
                assertEquals("Architecture", queriedState.query)
                assertEquals(1, queriedState.results.size)
                assertEquals("architecture.md", queriedState.results.first().docId)
                assertEquals(0, queriedState.selectedIndex)

                // Clear query
                queriedState.eventSink(ClearQuery)
                var clearedState = awaitItem()
                while (clearedState.query.isNotEmpty() || clearedState.results.size != 2) {
                    clearedState = awaitItem()
                }
                assertEquals("", clearedState.query)
                assertEquals(2, clearedState.results.size)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("> command-mode switching and filtering") {
            val doc = SearchResultItemState(
                docId = "doc-1.md",
                rootId = "root-1",
                title = "Document 1",
                snippet = "Content snippet",
                path = "doc-1.md",
            )
            val searchRepo = TestSearchRepository(listOf(doc))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchRepository = searchRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (state.results.isEmpty()) {
                    state = awaitItem()
                }

                // Switch to command mode
                state.eventSink(UpdateQuery(">"))
                var cmdState = awaitItem()
                while (!cmdState.isCommandMode || cmdState.commandItems.isEmpty()) {
                    cmdState = awaitItem()
                }

                assertTrue(cmdState.isCommandMode)
                assertTrue(cmdState.results.isEmpty())
                assertEquals(CommandPaletteCatalog.DEFAULT_COMMANDS.size, cmdState.commandItems.size)

                // Filter commands
                cmdState.eventSink(UpdateQuery(">toggle"))
                var filteredCmdState = awaitItem()
                while (filteredCmdState.query != ">toggle") {
                    filteredCmdState = awaitItem()
                }

                assertTrue(filteredCmdState.isCommandMode)
                val matchingCommands = filteredCmdState.commandItems
                assertTrue(matchingCommands.isNotEmpty())
                assertTrue(matchingCommands.all { it.title.lowercase().contains("toggle") || it.id.contains("toggle") })

                // Switch back to text search mode
                filteredCmdState.eventSink(UpdateQuery("Document"))
                var searchState = awaitItem()
                while (searchState.isCommandMode || searchState.results.isEmpty()) {
                    searchState = awaitItem()
                }

                assertFalse(searchState.isCommandMode)
                assertTrue(searchState.commandItems.isEmpty())
                assertEquals(1, searchState.results.size)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("keyboard selection movement and wrapping") {
            val doc1 = SearchResultItemState(docId = "1", rootId = "r", title = "Doc 1", snippet = "", path = "1")
            val doc2 = SearchResultItemState(docId = "2", rootId = "r", title = "Doc 2", snippet = "", path = "2")
            val doc3 = SearchResultItemState(docId = "3", rootId = "r", title = "Doc 3", snippet = "", path = "3")

            val searchRepo = TestSearchRepository(listOf(doc1, doc2, doc3))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchRepository = searchRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (state.results.size < 3) {
                    state = awaitItem()
                }

                assertEquals(0, state.selectedIndex)

                // Move down
                state.eventSink(MoveSelection(1))
                var state1 = awaitItem()
                while (state1.selectedIndex != 1) {
                    state1 = awaitItem()
                }
                assertEquals(1, state1.selectedIndex)

                // Move down
                state1.eventSink(MoveSelection(1))
                var state2 = awaitItem()
                while (state2.selectedIndex != 2) {
                    state2 = awaitItem()
                }
                assertEquals(2, state2.selectedIndex)

                // Wrap forward
                state2.eventSink(MoveSelection(1))
                var wrappedForward = awaitItem()
                while (wrappedForward.selectedIndex != 0) {
                    wrappedForward = awaitItem()
                }
                assertEquals(0, wrappedForward.selectedIndex)

                // Wrap backward
                wrappedForward.eventSink(MoveSelection(-1))
                var wrappedBackward = awaitItem()
                while (wrappedBackward.selectedIndex != 2) {
                    wrappedBackward = awaitItem()
                }
                assertEquals(2, wrappedBackward.selectedIndex)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("navigation to DocumentEditorScreen and command dismissal") {
            val doc1 = SearchResultItemState(docId = "notes.md", rootId = "root-a", title = "Notes", snippet = "", path = "notes.md")
            val doc2 = SearchResultItemState(docId = "todo.md", rootId = "root-a", title = "Todo", snippet = "", path = "todo.md")

            val searchRepo = TestSearchRepository(listOf(doc1, doc2))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchRepository = searchRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (state.results.size < 2) {
                    state = awaitItem()
                }

                // Direct result selection navigates to DocumentEditorScreen
                state.eventSink(SelectResult(docId = "notes.md", rootId = "root-a"))
                val navigatedScreen = navigator.awaitNextScreen()
                assertIs<DocumentEditorScreen>(navigatedScreen)
                assertEquals("notes.md", navigatedScreen.docId)
                assertEquals("root-a", navigatedScreen.rootId)

                // Move selection and execute selected item
                state.eventSink(MoveSelection(1))
                var nextState = awaitItem()
                while (nextState.selectedIndex != 1) {
                    nextState = awaitItem()
                }

                nextState.eventSink(ExecuteSelected)
                val secondScreen = navigator.awaitNextScreen()
                assertIs<DocumentEditorScreen>(secondScreen)
                assertEquals("todo.md", secondScreen.docId)
                assertEquals("root-a", secondScreen.rootId)

                // Dismiss palette pops screen
                nextState.eventSink(Dismiss)
                val pop = navigator.awaitPop()
                assertEquals(secondScreen, pop.poppedScreen)

                // Command mode execution pops screen
                nextState.eventSink(UpdateQuery(">"))
                var cmdState = awaitItem()
                while (!cmdState.isCommandMode || cmdState.commandItems.isEmpty()) {
                    cmdState = awaitItem()
                }

                cmdState.eventSink(ExecuteSelected)
                val cmdPop = navigator.awaitPop()
                assertEquals(navigatedScreen, cmdPop.poppedScreen)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("OmnisearchUi Compose UI rendering and interactions") {

        test("renders search bar, FTS5 results, and dispatches item selection") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val doc1 = SearchResultItemState(
                docId = "architecture.md",
                rootId = "root-1",
                title = "Architecture Overview",
                snippet = "CRDT and Local-First storage details",
                path = "docs/architecture.md",
            )
            val doc2 = SearchResultItemState(
                docId = "changelog.md",
                rootId = "root-1",
                title = "Release Changelog",
                snippet = "Version 1.0 notes",
                path = "changelog.md",
            )

            val state = OmnisearchScreen.State(
                query = "arch",
                results = listOf(doc1, doc2),
                commandItems = emptyList(),
                selectedIndex = 0,
                isLoading = false,
                isCommandMode = false,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        OmnisearchUi(state = state)
                    }
                }

                onNodeWithText("Architecture Overview").assertExists()
                onNodeWithText("CRDT and Local-First storage details").assertExists()
                onNodeWithText("Release Changelog").assertExists()

                // Click on first result
                onNodeWithText("Architecture Overview").performClick()
                events.assertEvent(SelectResult(docId = "architecture.md", rootId = "root-1"))

                // Click clear button
                onNodeWithContentDescription("Clear search query").performClick()
                events.assertEvents(
                    SelectResult(docId = "architecture.md", rootId = "root-1"),
                    ClearQuery,
                )
            }
        }

        test("renders command palette items in command mode and dispatches command execution") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val cmd1 = CommandPaletteItem(
                id = "workbench:toggle-sidebar",
                title = "Toggle Primary Sidebar",
                category = "View",
                shortcut = "⌘B",
            )
            val cmd2 = CommandPaletteItem(
                id = "document:new",
                title = "New Document",
                category = "File",
                shortcut = "⌘N",
            )

            val state = OmnisearchScreen.State(
                query = ">toggle",
                results = emptyList(),
                commandItems = listOf(cmd1, cmd2),
                selectedIndex = 0,
                isLoading = false,
                isCommandMode = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        OmnisearchUi(state = state)
                    }
                }

                onNodeWithText("Toggle Primary Sidebar").assertExists()
                onNodeWithText("View").assertExists()
                onNodeWithText("⌘B").assertExists()
                onNodeWithText("New Document").assertExists()
                onNodeWithText("⌘N").assertExists()

                // Click command item
                onNodeWithText("Toggle Primary Sidebar").performClick()
                events.assertEvent(ExecuteCommand("workbench:toggle-sidebar"))
            }
        }
    }
}
