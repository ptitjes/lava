package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.SearchResultItemState
import io.github.ptitjes.lava.core.repository.SearchRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data class OmnisearchScreen(
    val initialQuery: String = "",
) : CircuitScreen

public sealed interface OmnisearchUiEvent : CircuitUiEvent {
    public data class UpdateQuery(val query: String) : OmnisearchUiEvent
    public data class SelectResult(val docId: String, val rootId: String) : OmnisearchUiEvent
    public data object ClearQuery : OmnisearchUiEvent
}

public data class OmnisearchUiState(
    val query: String = "",
    val results: List<SearchResultItemState> = emptyList(),
    val isLoading: Boolean = false,
    val isCommandMode: Boolean = false,
    val eventSink: (OmnisearchUiEvent) -> Unit,
) : CircuitUiState

public class OmnisearchPresenter(
    private val repository: SearchRepository,
    private val screen: OmnisearchScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<OmnisearchUiState> {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun present(scope: CoroutineScope): StateFlow<OmnisearchUiState> {
        val queryFlow = MutableStateFlow(screen.initialQuery)

        val eventSink: (OmnisearchUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is OmnisearchUiEvent.UpdateQuery -> {
                        queryFlow.value = event.query
                    }
                    is OmnisearchUiEvent.ClearQuery -> {
                        queryFlow.value = ""
                    }
                    is OmnisearchUiEvent.SelectResult -> {
                        // Handled by navigator or screen coordinator
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            OmnisearchUiState(
                query = screen.initialQuery,
                isCommandMode = screen.initialQuery.startsWith(">"),
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            queryFlow.flatMapLatest { q ->
                if (q.isBlank()) {
                    flowOf(emptyList())
                } else {
                    flow {
                        emit(repository.search(q))
                    }
                }
            }.collect { results ->
                val q = queryFlow.value
                stateFlow.value = OmnisearchUiState(
                    query = q,
                    results = results,
                    isLoading = false,
                    isCommandMode = q.startsWith(">"),
                    eventSink = eventSink,
                )
            }
        }

        return stateFlow.asStateFlow()
    }
}
