package io.github.ptitjes.lava.ui.screens.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.projection.SearchQueryService
import io.github.ptitjes.lava.core.repository.LavaSearchRepository
import io.github.ptitjes.lava.core.repository.SearchRepository
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.flowOf

@AssistedInject
public class OmnisearchPresenter(
    private val searchQueryService: SearchQueryService,
    @Assisted private val screen: OmnisearchScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<OmnisearchScreen.State> {

    public constructor(
        searchRepository: SearchRepository,
        screen: OmnisearchScreen,
        navigator: Navigator,
    ) : this(
        searchQueryService = (searchRepository as? LavaSearchRepository)?.searchQueryService
            ?: object : SearchQueryService {
                override fun observeSearch(query: String) = searchRepository.observeSearch(query)
                override fun observeSearch(query: String, debounceMs: Long) = searchRepository.observeSearch(query, debounceMs)
                override fun observeSearch(queryFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeSearch(queryFlow, debounceMs)
                override fun observeBacklinks(objectIri: String) = searchRepository.observeBacklinks(objectIri)
                override fun observeBacklinks(objectIri: String, debounceMs: Long) = searchRepository.observeBacklinks(objectIri, debounceMs)
                override fun observeBacklinks(objectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeBacklinks(objectIriFlow, debounceMs)
                override fun observeForwardConnections(subjectIri: String) = searchRepository.observeForwardConnections(subjectIri)
                override fun observeForwardConnections(subjectIri: String, debounceMs: Long) = searchRepository.observeForwardConnections(subjectIri, debounceMs)
                override fun observeForwardConnections(subjectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeForwardConnections(subjectIriFlow, debounceMs)
                override fun observeForwardLinks(subjectIri: String) = searchRepository.observeForwardLinks(subjectIri)
                override fun observeForwardLinks(subjectIri: String, debounceMs: Long) = searchRepository.observeForwardLinks(subjectIri, debounceMs)
                override fun observeForwardLinks(subjectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeForwardLinks(subjectIriFlow, debounceMs)
                override fun observeEntities(query: String) = searchRepository.observeEntities(query)
                override fun observeEntities(query: String, debounceMs: Long) = searchRepository.observeEntities(query, debounceMs)
                override fun observeEntities(queryFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeEntities(queryFlow, debounceMs)
                override fun observeTypedRelationships(subjectIri: String) = searchRepository.observeTypedRelationships(subjectIri)
                override fun observeTypedRelationships(subjectIri: String, debounceMs: Long) = searchRepository.observeTypedRelationships(subjectIri, debounceMs)
                override fun observeTypedRelationships(subjectIriFlow: kotlinx.coroutines.flow.Flow<String>, debounceMs: Long) = searchRepository.observeTypedRelationships(subjectIriFlow, debounceMs)
                override suspend fun search(query: String) = searchRepository.search(query)
                override suspend fun searchComposite(query: String, now: Long) = searchRepository.searchComposite(query, now)
                override suspend fun getBacklinks(objectIri: String) = searchRepository.getBacklinks(objectIri)
                override suspend fun getForwardConnections(subjectIri: String) = searchRepository.getForwardConnections(subjectIri)
                override suspend fun getTypedRelationships(subjectIri: String) = searchRepository.getTypedRelationships(subjectIri)
                override suspend fun getEntities(query: String) = searchRepository.getEntities(query)
                override suspend fun queryQuads(subject: String?, predicate: String?, objectIri: String?, graph: String?, docId: String?) = searchRepository.queryQuads(subject, predicate, objectIri, graph, docId)
                override suspend fun resolveFragment(docId: String, fragment: String) = searchRepository.resolveFragment(docId, fragment)
                override suspend fun resolveCanonicalUrl(docId: String) = null
                override suspend fun resolvePathAlias(pathSegments: List<String>) = null
                override suspend fun resolvePathAlias(url: String) = null
                override fun observeIncomingBacklinkGroups(docId: String, entityIris: List<String>) = searchRepository.observeIncomingBacklinkGroups(docId, entityIris)
                override fun observeOutgoingReferences(docId: String, content: String) = searchRepository.observeOutgoingReferences(docId, content)
                override fun observeSemanticAssertionGroups(docId: String, entityIris: List<String>) = searchRepository.observeSemanticAssertionGroups(docId, entityIris)
                override fun observeUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>) = searchRepository.observeUnlinkedMentions(activeDocId, activeDocTitle, aliases)
                override suspend fun getIncomingBacklinkGroups(docId: String, entityIris: List<String>) = searchRepository.getIncomingBacklinkGroups(docId, entityIris)
                override suspend fun getOutgoingReferences(docId: String, content: String) = searchRepository.getOutgoingReferences(docId, content)
                override suspend fun getSemanticAssertionGroups(docId: String, entityIris: List<String>) = searchRepository.getSemanticAssertionGroups(docId, entityIris)
                override suspend fun getUnlinkedMentions(activeDocId: String, activeDocTitle: String, aliases: List<String>) = searchRepository.getUnlinkedMentions(activeDocId, activeDocTitle, aliases)
                override fun close() {}
            },
        screen = screen,
        navigator = navigator,
    )

    @CircuitInject(OmnisearchScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: OmnisearchScreen,
            navigator: Navigator,
        ): OmnisearchPresenter
    }

    @Composable
    override fun present(): OmnisearchScreen.State {
        var query by retain { mutableStateOf(screen.initialQuery) }
        var selectedIndex by retain { mutableStateOf(0) }

        val isCommandMode = query.startsWith(">")

        val commandItems = remember(query, isCommandMode) {
            if (isCommandMode) CommandPaletteCatalog.filter(query) else emptyList()
        }

        val searchResultsFlow = remember(query, isCommandMode) {
            if (!isCommandMode) {
                searchQueryService.observeSearch(query)
            } else {
                flowOf(emptyList())
            }
        }

        val results by searchResultsFlow.collectAsRetainedState(initial = emptyList())

        val activeResults = if (isCommandMode) emptyList() else results
        val activeCommandItems = if (isCommandMode) commandItems else emptyList()

        val itemCount = if (isCommandMode) activeCommandItems.size else activeResults.size
        val effectiveSelectedIndex = if (itemCount > 0) selectedIndex.mod(itemCount) else 0

        return OmnisearchScreen.State(
            query = query,
            results = activeResults,
            commandItems = activeCommandItems,
            selectedIndex = effectiveSelectedIndex,
            isLoading = false,
            isCommandMode = isCommandMode,
            eventSink = { event ->
                when (event) {
                    is OmnisearchScreen.Event.UpdateQuery -> {
                        query = event.query
                        selectedIndex = 0
                    }
                    is OmnisearchScreen.Event.ClearQuery -> {
                        query = ""
                        selectedIndex = 0
                    }
                    is OmnisearchScreen.Event.MoveSelection -> {
                        if (itemCount > 0) {
                            selectedIndex = (selectedIndex + event.delta).mod(itemCount)
                        }
                    }
                    is OmnisearchScreen.Event.SelectResult -> {
                        navigator.goTo(DocumentEditorScreen(rootId = event.rootId, docId = event.docId))
                    }
                    is OmnisearchScreen.Event.ExecuteCommand -> {
                        navigator.pop()
                    }
                    is OmnisearchScreen.Event.ExecuteSelected -> {
                        if (isCommandMode) {
                            val cmd = commandItems.getOrNull(effectiveSelectedIndex)
                            if (cmd != null) {
                                navigator.pop()
                            }
                        } else {
                            val res = results.getOrNull(effectiveSelectedIndex)
                            if (res != null) {
                                navigator.goTo(DocumentEditorScreen(rootId = res.rootId, docId = res.docId))
                            }
                        }
                    }
                    is OmnisearchScreen.Event.Dismiss -> {
                        navigator.pop()
                    }
                }
            },
        )
    }
}
