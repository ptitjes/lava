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
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.flowOf

@AssistedInject
public class OmnisearchPresenter(
    private val searchQueryService: SearchQueryService,
    @Assisted private val screen: OmnisearchScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<OmnisearchScreen.State> {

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
