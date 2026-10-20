package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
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

@Serializable
public data class CommandPaletteItem(
    val id: String,
    val title: String,
    val category: String,
    val shortcut: String? = null,
    val icon: String? = null,
)

public object CommandPaletteCatalog {
    public val DEFAULT_COMMANDS: List<CommandPaletteItem> = listOf(
        CommandPaletteItem(id = "workbench:toggle-sidebar", title = "Toggle Primary Sidebar", category = "View", shortcut = "⌘B"),
        CommandPaletteItem(id = "workbench:toggle-inspector", title = "Toggle Secondary Inspector", category = "View", shortcut = "⌘⌥B"),
        CommandPaletteItem(id = "workbench:activity-explorer", title = "Show Explorer", category = "View", shortcut = "⌘1"),
        CommandPaletteItem(id = "workbench:activity-search", title = "Show Search", category = "View", shortcut = "⌘2"),
        CommandPaletteItem(id = "workbench:activity-keyring", title = "Show Keyring", category = "View", shortcut = "⌘3"),
        CommandPaletteItem(id = "workbench:activity-backlinks", title = "Show Backlinks", category = "View", shortcut = "⌘4"),
        CommandPaletteItem(id = "workbench:activity-settings", title = "Show Settings", category = "View", shortcut = "⌘5"),
        CommandPaletteItem(id = "document:new", title = "New Document", category = "File", shortcut = "⌘N"),
        CommandPaletteItem(id = "document:export-markdown", title = "Export Document as Markdown", category = "File"),
        CommandPaletteItem(id = "settings:switch-theme", title = "Switch Color Theme", category = "Preferences"),
        CommandPaletteItem(id = "sync:reconnect", title = "Reconnect P2P Network Sync", category = "Network"),
        CommandPaletteItem(id = "editor:toggle-incognito", title = "Toggle Incognito Roster Mode", category = "Collaboration"),
        CommandPaletteItem(id = "editor:focus-mode", title = "Toggle Zen Focus Mode", category = "View"),
    )

    public fun filter(query: String, commands: List<CommandPaletteItem> = DEFAULT_COMMANDS): List<CommandPaletteItem> {
        val q = query.removePrefix(">").trim().lowercase()
        if (q.isEmpty()) return commands
        return commands.filter { item ->
            item.title.lowercase().contains(q) ||
                item.category.lowercase().contains(q) ||
                item.id.lowercase().contains(q)
        }
    }
}

public sealed interface OmnisearchUiEvent : CircuitUiEvent {
    public data class UpdateQuery(val query: String) : OmnisearchUiEvent
    public data class SelectResult(val docId: String, val rootId: String) : OmnisearchUiEvent
    public data class ExecuteCommand(val commandId: String) : OmnisearchUiEvent
    public data class MoveSelection(val delta: Int) : OmnisearchUiEvent
    public data object ExecuteSelected : OmnisearchUiEvent
    public data object ClearQuery : OmnisearchUiEvent
    public data object Dismiss : OmnisearchUiEvent
}

public data class OmnisearchUiState(
    val query: String = "",
    val results: List<SearchResultItemState> = emptyList(),
    val commandItems: List<CommandPaletteItem> = emptyList(),
    val selectedIndex: Int = 0,
    val isLoading: Boolean = false,
    val isCommandMode: Boolean = false,
    val eventSink: (OmnisearchUiEvent) -> Unit,
) : CircuitUiState

public class OmnisearchPresenter @AssistedInject constructor(
    private val repository: SearchRepository,
    @Assisted private val screen: OmnisearchScreen,
    private val availableCommands: List<CommandPaletteItem> = CommandPaletteCatalog.DEFAULT_COMMANDS,
    private val onResultSelected: ((docId: String, rootId: String) -> Unit)? = null,
    private val onCommandExecuted: ((commandId: String) -> Unit)? = null,
    private val onDismiss: (() -> Unit)? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<OmnisearchUiState> {

    public constructor(
        repository: SearchRepository,
        screen: OmnisearchScreen,
    ) : this(repository, screen, CommandPaletteCatalog.DEFAULT_COMMANDS, null, null, null, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(@Assisted screen: OmnisearchScreen): OmnisearchPresenter
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun present(scope: CoroutineScope): StateFlow<OmnisearchUiState> {
        val queryFlow = MutableStateFlow(screen.initialQuery)
        val selectedIndexFlow = MutableStateFlow(0)

        lateinit var stateFlow: MutableStateFlow<OmnisearchUiState>

        val eventSink: (OmnisearchUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is OmnisearchUiEvent.UpdateQuery -> {
                        selectedIndexFlow.value = 0
                        queryFlow.value = event.query
                    }
                    is OmnisearchUiEvent.ClearQuery -> {
                        selectedIndexFlow.value = 0
                        queryFlow.value = ""
                    }
                    is OmnisearchUiEvent.MoveSelection -> {
                        val currentState = stateFlow.value
                        val itemCount = if (currentState.isCommandMode) currentState.commandItems.size else currentState.results.size
                        if (itemCount > 0) {
                            val newIdx = (currentState.selectedIndex + event.delta).coerceIn(0, itemCount - 1)
                            selectedIndexFlow.value = newIdx
                            stateFlow.value = currentState.copy(selectedIndex = newIdx)
                        }
                    }
                    is OmnisearchUiEvent.ExecuteSelected -> {
                        val currentState = stateFlow.value
                        if (currentState.isCommandMode) {
                            val cmd = currentState.commandItems.getOrNull(currentState.selectedIndex)
                            if (cmd != null) {
                                onCommandExecuted?.invoke(cmd.id)
                            }
                        } else {
                            val res = currentState.results.getOrNull(currentState.selectedIndex)
                            if (res != null) {
                                onResultSelected?.invoke(res.docId, res.rootId)
                            }
                        }
                    }
                    is OmnisearchUiEvent.SelectResult -> {
                        onResultSelected?.invoke(event.docId, event.rootId)
                    }
                    is OmnisearchUiEvent.ExecuteCommand -> {
                        onCommandExecuted?.invoke(event.commandId)
                    }
                    is OmnisearchUiEvent.Dismiss -> {
                        onDismiss?.invoke()
                    }
                }
            }
        }

        val initialIsCommand = screen.initialQuery.startsWith(">")
        val initialCommands = if (initialIsCommand) CommandPaletteCatalog.filter(screen.initialQuery, availableCommands) else emptyList()

        stateFlow = MutableStateFlow(
            OmnisearchUiState(
                query = screen.initialQuery,
                commandItems = initialCommands,
                selectedIndex = 0,
                isCommandMode = initialIsCommand,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            queryFlow.flatMapLatest { q ->
                val isCommand = q.startsWith(">")
                if (isCommand) {
                    val commands = CommandPaletteCatalog.filter(q, availableCommands)
                    flowOf(Pair(emptyList<SearchResultItemState>(), commands))
                } else {
                    flow {
                        val results = repository.search(q)
                        emit(Pair(results, emptyList<CommandPaletteItem>()))
                    }
                }
            }.collect { (results, commands) ->
                val q = queryFlow.value
                val isCommand = q.startsWith(">")
                val sel = selectedIndexFlow.value.coerceIn(0, (if (isCommand) commands.size - 1 else results.size - 1).coerceAtLeast(0))
                selectedIndexFlow.value = sel
                stateFlow.value = OmnisearchUiState(
                    query = q,
                    results = results,
                    commandItems = commands,
                    selectedIndex = sel,
                    isLoading = false,
                    isCommandMode = isCommand,
                    eventSink = eventSink,
                )
            }
        }

        return stateFlow.asStateFlow()
    }
}
