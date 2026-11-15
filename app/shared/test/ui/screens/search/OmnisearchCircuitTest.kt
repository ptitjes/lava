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
import io.github.ptitjes.lava.core.coalescing.debounceQuery
import io.github.ptitjes.lava.core.format.mdld.FragmentResolution
import io.github.ptitjes.lava.core.format.mdld.Quad
import io.github.ptitjes.lava.core.projection.SearchQueryService
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.SearchResultItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.search.CommandPaletteCatalog
import io.github.ptitjes.lava.ui.screens.search.CommandPaletteItem
import io.github.ptitjes.lava.ui.screens.search.OmnisearchMode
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
import kotlinx.coroutines.flow.map
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class TestSearchQueryService(
    initialResults: List<SearchResultItemState> = emptyList(),
) : SearchQueryService {
    private val resultsFlow = MutableStateFlow(initialResults)
    val observedQueries = mutableListOf<String>()

    fun setResults(results: List<SearchResultItemState>) {
        resultsFlow.value = results
    }

    override fun observeSearch(query: String): Flow<List<SearchResultItemState>> = flow {
        observedQueries.add(query)
        if (query.isBlank()) {
            emit(emptyList())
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

    override fun observeSearch(queryFlow: Flow<String>, debounceMs: Long): Flow<List<SearchResultItemState>> {
        return if (debounceMs > 0L) {
            queryFlow.debounceQuery(debounceMs) { q ->
                observedQueries.add(q)
                if (q.isBlank() || q.startsWith(">")) {
                    emptyList()
                } else {
                    val lower = q.lowercase()
                    resultsFlow.value.filter {
                        it.title.lowercase().contains(lower) ||
                            it.snippet.lowercase().contains(lower) ||
                            it.path.lowercase().contains(lower)
                    }
                }
            }
        } else {
            queryFlow.map { q ->
                observedQueries.add(q)
                if (q.isBlank() || q.startsWith(">")) {
                    emptyList()
                } else {
                    val lower = q.lowercase()
                    resultsFlow.value.filter {
                        it.title.lowercase().contains(lower) ||
                            it.snippet.lowercase().contains(lower) ||
                            it.path.lowercase().contains(lower)
                    }
                }
            }
        }
    }

    override suspend fun search(query: String): List<SearchResultItemState> = resultsFlow.value
    override suspend fun searchComposite(query: String, now: Long): List<SearchResultItemState> = resultsFlow.value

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
        docId: DocId?,
    ): List<Quad> = emptyList()

    override suspend fun resolveFragment(docId: DocId, fragment: String): FragmentResolution? = null
    override suspend fun resolveCanonicalUrl(docId: DocId): io.github.ptitjes.lava.core.projection.CanonicalUrlResolution? = null
    override suspend fun resolvePathAlias(pathSegments: List<String>): io.github.ptitjes.lava.core.projection.PathAliasResolution? = null
    override suspend fun resolvePathAlias(url: String): io.github.ptitjes.lava.core.projection.PathAliasResolution? = null

    override fun observeIncomingBacklinkGroups(docId: DocId, entityIris: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.BacklinkGroupState>> = flow { emit(emptyList()) }
    override fun observeOutgoingReferences(docId: DocId, content: String): Flow<List<io.github.ptitjes.lava.core.repository.OutgoingReferenceState>> = flow { emit(emptyList()) }
    override fun observeSemanticAssertionGroups(docId: DocId, entityIris: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState>> = flow { emit(emptyList()) }
    override fun observeUnlinkedMentions(activeDocId: DocId, activeDocTitle: String, aliases: List<String>): Flow<List<io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState>> = flow { emit(emptyList()) }

    override suspend fun getIncomingBacklinkGroups(docId: DocId, entityIris: List<String>): List<io.github.ptitjes.lava.core.repository.BacklinkGroupState> = emptyList()
    override suspend fun getOutgoingReferences(docId: DocId, content: String): List<io.github.ptitjes.lava.core.repository.OutgoingReferenceState> = emptyList()
    override suspend fun getSemanticAssertionGroups(docId: DocId, entityIris: List<String>): List<io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState> = emptyList()
    override suspend fun getUnlinkedMentions(activeDocId: DocId, activeDocTitle: String, aliases: List<String>): List<io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState> = emptyList()
}

val OmnisearchCircuitTest by testSuite {

    testSuite("OmnisearchPresenter reactive state emissions and interactions") {

        test("initial state and FTS5 search query streaming") {
            val doc1 = SearchResultItemState(
                docId = DocId("architecture.md"),
                rootId = RootId("root-1"),
                title = "System Architecture",
                snippet = "Detailed overview of the [HIGHLIGHT]CRDT[/HIGHLIGHT] layer",
                path = "docs/architecture.md",
            )
            val doc2 = SearchResultItemState(
                docId = DocId("roadmap.md"),
                rootId = RootId("root-1"),
                title = "Product Roadmap",
                snippet = "Upcoming milestones and releases",
                path = "roadmap.md",
            )

            val searchService = TestSearchQueryService(listOf(doc1, doc2))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchQueryService = searchService,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                val initialState = awaitItem()
                assertEquals("", initialState.query)
                val initialMode = assertIs<OmnisearchMode.DocumentSearch>(initialState.mode)
                assertTrue(initialMode.results.isEmpty())
                assertEquals(0, initialState.selectedIndex)

                // Query "Architecture"
                initialState.eventSink(UpdateQuery("Architecture"))
                var queriedState = awaitItem()
                while (queriedState.query != "Architecture" || (queriedState.mode as? OmnisearchMode.DocumentSearch)?.results?.isEmpty() == true) {
                    queriedState = awaitItem()
                }
                assertEquals("Architecture", queriedState.query)
                val searchMode = assertIs<OmnisearchMode.DocumentSearch>(queriedState.mode)
                assertEquals(1, searchMode.results.size)
                assertEquals(DocId("architecture.md"), searchMode.results.first().docId)
                assertEquals(0, queriedState.selectedIndex)

                // Clear query
                queriedState.eventSink(ClearQuery)
                var clearedState = awaitItem()
                while (clearedState.query.isNotEmpty() || (clearedState.mode as? OmnisearchMode.DocumentSearch)?.results?.isNotEmpty() == true) {
                    clearedState = awaitItem()
                }
                assertEquals("", clearedState.query)
                val clearedMode = assertIs<OmnisearchMode.DocumentSearch>(clearedState.mode)
                assertTrue(clearedMode.results.isEmpty())

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("> command-mode switching and filtering") {
            val doc = SearchResultItemState(
                docId = DocId("doc-1.md"),
                rootId = RootId("root-1"),
                title = "Document 1",
                snippet = "Content snippet",
                path = "doc-1.md",
            )
            val searchService = TestSearchQueryService(listOf(doc))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchQueryService = searchService,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                val state = awaitItem()
                assertIs<OmnisearchMode.DocumentSearch>(state.mode)

                // Switch to command mode
                state.eventSink(UpdateQuery(">"))
                var cmdState = awaitItem()
                while (cmdState.mode !is OmnisearchMode.CommandPalette) {
                    cmdState = awaitItem()
                }

                val cmdMode = assertIs<OmnisearchMode.CommandPalette>(cmdState.mode)
                assertEquals(CommandPaletteCatalog.DEFAULT_COMMANDS.size, cmdMode.commands.size)

                // Filter commands
                cmdState.eventSink(UpdateQuery(">toggle"))
                var filteredCmdState = awaitItem()
                while (filteredCmdState.query != ">toggle") {
                    filteredCmdState = awaitItem()
                }

                val filteredCmdMode = assertIs<OmnisearchMode.CommandPalette>(filteredCmdState.mode)
                val matchingCommands = filteredCmdMode.commands
                assertTrue(matchingCommands.isNotEmpty())
                assertTrue(matchingCommands.all { it.title.lowercase().contains("toggle") || it.id.contains("toggle") })

                // Switch back to text search mode
                filteredCmdState.eventSink(UpdateQuery("Document"))
                var searchState = awaitItem()
                while (searchState.mode !is OmnisearchMode.DocumentSearch || searchState.mode.results.isEmpty()) {
                    searchState = awaitItem()
                }

                val searchStateMode = assertIs<OmnisearchMode.DocumentSearch>(searchState.mode)
                assertEquals(1, searchStateMode.results.size)
                assertEquals(DocId("doc-1.md"), searchStateMode.results.first().docId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("keyboard selection movement and clamping") {
            val doc1 = SearchResultItemState(docId = DocId("1"), rootId = RootId("r"), title = "Doc 1", snippet = "", path = "1")
            val doc2 = SearchResultItemState(docId = DocId("2"), rootId = RootId("r"), title = "Doc 2", snippet = "", path = "2")
            val doc3 = SearchResultItemState(docId = DocId("3"), rootId = RootId("r"), title = "Doc 3", snippet = "", path = "3")

            val searchService = TestSearchQueryService(listOf(doc1, doc2, doc3))
            val screen = OmnisearchScreen(initialQuery = "Doc")
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchQueryService = searchService,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while ((state.mode as? OmnisearchMode.DocumentSearch)?.results?.size != 3) {
                    state = awaitItem()
                }

                assertEquals(0, state.selectedIndex)

                // Clamp backward at top
                state.eventSink(MoveSelection(-1))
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

                // Clamp forward at bottom (does not wrap)
                state2.eventSink(MoveSelection(1))
                assertEquals(2, state2.selectedIndex)

                // Move up
                state2.eventSink(MoveSelection(-1))
                var stateBack = awaitItem()
                while (stateBack.selectedIndex != 1) {
                    stateBack = awaitItem()
                }
                assertEquals(1, stateBack.selectedIndex)

                // Move down again to index 2
                stateBack.eventSink(MoveSelection(1))
                var stateAt2 = awaitItem()
                while (stateAt2.selectedIndex != 2) {
                    stateAt2 = awaitItem()
                }

                // Narrow query to 1 item: selectedIndex must clamp to 0
                stateAt2.eventSink(UpdateQuery("Doc 1"))
                var narrowedState = awaitItem()
                while ((narrowedState.mode as? OmnisearchMode.DocumentSearch)?.results?.size != 1) {
                    narrowedState = awaitItem()
                }
                assertEquals(0, narrowedState.selectedIndex)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("navigation to DocumentEditorScreen and command dismissal") {
            val doc1 = SearchResultItemState(docId = DocId("notes.md"), rootId = RootId("root-a"), title = "Notes", snippet = "", path = "notes.md")
            val doc2 = SearchResultItemState(docId = DocId("todo.md"), rootId = RootId("root-a"), title = "Todo", snippet = "", path = "todo.md")

            val searchService = TestSearchQueryService(listOf(doc1, doc2))
            val screen = OmnisearchScreen(initialQuery = "o")
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchQueryService = searchService,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while ((state.mode as? OmnisearchMode.DocumentSearch)?.results?.size != 2) {
                    state = awaitItem()
                }

                // Direct result selection navigates to DocumentEditorScreen
                state.eventSink(SelectResult(docId = "notes.md", rootId = "root-a"))
                val navigatedScreen = navigator.awaitNextScreen()
                assertIs<DocumentEditorScreen>(navigatedScreen)
                assertEquals(DocId("notes.md"), navigatedScreen.docId)
                assertEquals(RootId("root-a"), navigatedScreen.rootId)

                // Move selection and execute selected item
                state.eventSink(MoveSelection(1))
                var nextState = awaitItem()
                while (nextState.selectedIndex != 1) {
                    nextState = awaitItem()
                }

                nextState.eventSink(ExecuteSelected)
                val secondScreen = navigator.awaitNextScreen()
                assertIs<DocumentEditorScreen>(secondScreen)
                assertEquals(DocId("todo.md"), secondScreen.docId)
                assertEquals(RootId("root-a"), secondScreen.rootId)

                // Dismiss palette pops screen
                nextState.eventSink(Dismiss)
                val pop = navigator.awaitPop()
                assertEquals(secondScreen, pop.poppedScreen)

                // Command mode execution pops screen
                nextState.eventSink(UpdateQuery(">"))
                var cmdState = awaitItem()
                while (cmdState.mode !is OmnisearchMode.CommandPalette) {
                    cmdState = awaitItem()
                }

                cmdState.eventSink(ExecuteSelected)
                val cmdPop = navigator.awaitPop()
                assertEquals(navigatedScreen, cmdPop.poppedScreen)

                // Direct command execution pops screen
                cmdState.eventSink(ExecuteCommand("workbench:toggle-sidebar"))
                val directCmdPop = navigator.awaitPop()
                assertEquals(null, directCmdPop.poppedScreen)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("rapid keystrokes reuse upstream flow subscription and debounce queries") {
            val doc1 = SearchResultItemState(docId = DocId("1"), rootId = RootId("r"), title = "Arch", snippet = "", path = "1")
            val searchService = TestSearchQueryService(listOf(doc1))
            val screen = OmnisearchScreen()
            val navigator = FakeNavigator(screen)

            val presenter = OmnisearchPresenter(
                searchQueryService = searchService,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                val state = awaitItem()

                // Rapid keystrokes
                state.eventSink(UpdateQuery("A"))
                state.eventSink(UpdateQuery("Ar"))
                state.eventSink(UpdateQuery("Arch"))

                var queriedState = awaitItem()
                while (queriedState.query != "Arch" || (queriedState.mode as? OmnisearchMode.DocumentSearch)?.results?.isEmpty() == true) {
                    queriedState = awaitItem()
                }

                val results = assertIs<OmnisearchMode.DocumentSearch>(queriedState.mode).results
                assertEquals(1, results.size)
                assertEquals(DocId("1"), results.first().docId)

                // Intermediate query "A" should have been debounced
                assertFalse(searchService.observedQueries.contains("A"))
                assertTrue(searchService.observedQueries.contains("Arch"))

                // Clearing query immediately clears results
                queriedState.eventSink(UpdateQuery(""))
                var clearedState = awaitItem()
                while (clearedState.query.isNotEmpty() || (clearedState.mode as? OmnisearchMode.DocumentSearch)?.results?.isNotEmpty() == true) {
                    clearedState = awaitItem()
                }
                assertTrue(assertIs<OmnisearchMode.DocumentSearch>(clearedState.mode).results.isEmpty())

                // Switching to command mode immediately clears results and updates mode
                kotlinx.coroutines.delay(60)
                clearedState.eventSink(UpdateQuery("Arch"))
                var reQueriedState = awaitItem()
                while ((reQueriedState.mode as? OmnisearchMode.DocumentSearch)?.results?.isEmpty() == true) {
                    reQueriedState = awaitItem()
                }

                reQueriedState.eventSink(UpdateQuery(">"))
                var cmdState = awaitItem()
                while (cmdState.mode !is OmnisearchMode.CommandPalette) {
                    cmdState = awaitItem()
                }
                val cmdMode = assertIs<OmnisearchMode.CommandPalette>(cmdState.mode)
                assertTrue(cmdMode.commands.isNotEmpty())

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("OmnisearchUi Compose UI rendering and interactions") {

        test("renders search bar, FTS5 results, and dispatches item selection") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val doc1 = SearchResultItemState(
                docId = DocId("architecture.md"),
                rootId = RootId("root-1"),
                title = "Architecture Overview",
                snippet = "CRDT and Local-First storage details",
                path = "docs/architecture.md",
            )
            val doc2 = SearchResultItemState(
                docId = DocId("changelog.md"),
                rootId = RootId("root-1"),
                title = "Release Changelog",
                snippet = "Version 1.0 notes",
                path = "changelog.md",
            )

            val state = OmnisearchScreen.State(
                query = "arch",
                mode = OmnisearchMode.DocumentSearch(results = listOf(doc1, doc2)),
                selectedIndex = 0,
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
                mode = OmnisearchMode.CommandPalette(commands = listOf(cmd1, cmd2)),
                selectedIndex = 0,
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

        test("renders placeholder when search query is empty") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val state = OmnisearchScreen.State(
                query = "",
                mode = OmnisearchMode.DocumentSearch(results = emptyList()),
                selectedIndex = 0,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        OmnisearchUi(state = state)
                    }
                }

                onNodeWithText("Type to search workspace documents…").assertExists()
                onNodeWithText("Documents").assertExists()
            }
        }

        test("renders no documents found when non-empty search query has no results") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val state = OmnisearchScreen.State(
                query = "nonexistent query",
                mode = OmnisearchMode.DocumentSearch(results = emptyList()),
                selectedIndex = 0,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        OmnisearchUi(state = state)
                    }
                }

                onNodeWithText("No documents found").assertExists()
            }
        }

        test("renders no matching commands when filtered command palette is empty") {
            val events = TestEventSink<OmnisearchScreen.Event>()
            val state = OmnisearchScreen.State(
                query = ">unknown",
                mode = OmnisearchMode.CommandPalette(commands = emptyList()),
                selectedIndex = 0,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        OmnisearchUi(state = state)
                    }
                }

                onNodeWithText("No matching commands found").assertExists()
                onNodeWithText("Commands").assertExists()
            }
        }
    }
}
