package io.github.ptitjes.lava.ui.screens.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.produceRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.SearchResultItemState
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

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

        val searchResults by
            produceRetainedState(initialValue = emptyList<SearchResultItemState>()) {
                coroutineScope {
                    launch {
                        searchQueryService
                            .observeSearch(
                                queryFlow = snapshotFlow { query },
                            )
                            .collect { results ->
                                if (query.isNotBlank() && !query.startsWith(">")) {
                                    value = results
                                }
                            }
                    }
                    launch {
                        snapshotFlow { query }
                            .collect { q ->
                                if (q.isBlank() || q.startsWith(">")) {
                                    value = emptyList()
                                }
                            }
                    }
                }
            }

        val isCommandMode = query.startsWith(">")
        val mode: OmnisearchMode =
            if (isCommandMode) {
                val commands = remember(query) { CommandPaletteCatalog.filter(query) }
                OmnisearchMode.CommandPalette(commands = commands)
            } else {
                OmnisearchMode.DocumentSearch(results = searchResults, isLoading = false)
            }

        val itemCount = mode.itemCount
        val effectiveSelectedIndex =
            if (itemCount > 0) selectedIndex.coerceIn(0, itemCount - 1) else 0

        return OmnisearchScreen.State(
            query = query,
            mode = mode,
            selectedIndex = effectiveSelectedIndex,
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
                        selectedIndex =
                            handleMoveSelection(
                                delta = event.delta,
                                itemCount = itemCount,
                                currentIndex = effectiveSelectedIndex,
                            )
                    }
                    is OmnisearchScreen.Event.SelectResult -> {
                        handleSelectResult(
                            docId = event.docId,
                            rootId = event.rootId,
                            navigator = navigator,
                        )
                    }
                    is OmnisearchScreen.Event.ExecuteCommand -> {
                        handleExecuteCommand(
                            navigator = navigator,
                        )
                    }
                    is OmnisearchScreen.Event.ExecuteSelected -> {
                        handleExecuteSelected(
                            mode = mode,
                            selectedIndex = effectiveSelectedIndex,
                            navigator = navigator,
                        )
                    }
                    is OmnisearchScreen.Event.Dismiss -> {
                        navigator.pop()
                    }
                }
            },
        )
    }

    private fun handleMoveSelection(
        delta: Int,
        itemCount: Int,
        currentIndex: Int,
    ): Int {
        if (itemCount <= 0) return 0
        return (currentIndex + delta).coerceIn(0, itemCount - 1)
    }

    private fun handleExecuteSelected(
        mode: OmnisearchMode,
        selectedIndex: Int,
        navigator: Navigator,
    ) {
        when (mode) {
            is OmnisearchMode.CommandPalette -> {
                val cmd = mode.commands.getOrNull(selectedIndex)
                if (cmd != null) {
                    handleExecuteCommand(navigator)
                }
            }
            is OmnisearchMode.DocumentSearch -> {
                val res = mode.results.getOrNull(selectedIndex)
                if (res != null) {
                    handleSelectResult(
                        docId = res.docId.value,
                        rootId = res.rootId.value,
                        navigator = navigator,
                    )
                }
            }
        }
    }

    private fun handleSelectResult(
        docId: String,
        rootId: String,
        navigator: Navigator,
    ) {
        navigator.goTo(DocumentEditorScreen(rootId = RootId(rootId), docId = DocId(docId)))
    }

    private fun handleExecuteCommand(
        navigator: Navigator,
    ) {
        navigator.pop()
    }
}
