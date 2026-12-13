package io.github.ptitjes.lava.ui.workbench.search

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.tree.SearchResultItemState
import kotlinx.serialization.Serializable

@Serializable
public data class CommandPaletteItem(
    val id: String,
    val title: String,
    val category: String,
    val shortcut: String? = null,
    val icon: String? = null,
)

public object CommandPaletteCatalog {
    public val DEFAULT_COMMANDS: List<CommandPaletteItem> =
        listOf(
            CommandPaletteItem(
                id = "workbench:toggle-sidebar",
                title = "Toggle Primary Sidebar",
                category = "View",
                shortcut = "⌘B",
            ),
            CommandPaletteItem(
                id = "workbench:toggle-inspector",
                title = "Toggle Secondary Inspector",
                category = "View",
                shortcut = "⌘⌥B",
            ),
            CommandPaletteItem(
                id = "workbench:activity-explorer",
                title = "Show Explorer",
                category = "View",
                shortcut = "⌘1",
            ),
            CommandPaletteItem(
                id = "workbench:activity-search",
                title = "Show Search",
                category = "View",
                shortcut = "⌘2",
            ),
            CommandPaletteItem(
                id = "workbench:activity-keyring",
                title = "Show Keyring",
                category = "View",
                shortcut = "⌘3",
            ),
            CommandPaletteItem(
                id = "workbench:activity-backlinks",
                title = "Show Backlinks",
                category = "View",
                shortcut = "⌘4",
            ),
            CommandPaletteItem(
                id = "workbench:activity-settings",
                title = "Show Settings",
                category = "View",
                shortcut = "⌘5",
            ),
            CommandPaletteItem(
                id = "document:new",
                title = "New Document",
                category = "File",
                shortcut = "⌘N",
            ),
            CommandPaletteItem(
                id = "document:export-markdown",
                title = "Export Document as Markdown",
                category = "File",
            ),
            CommandPaletteItem(
                id = "settings:switch-theme",
                title = "Switch Color Theme",
                category = "Preferences",
            ),
            CommandPaletteItem(
                id = "sync:reconnect",
                title = "Reconnect P2P Network Sync",
                category = "Network",
            ),
            CommandPaletteItem(
                id = "editor:toggle-incognito",
                title = "Toggle Incognito Roster Mode",
                category = "Collaboration",
            ),
            CommandPaletteItem(
                id = "editor:focus-mode",
                title = "Toggle Zen Focus Mode",
                category = "View",
            ),
        )

    public fun filter(
        query: String,
        commands: List<CommandPaletteItem> = DEFAULT_COMMANDS,
    ): List<CommandPaletteItem> {
        val q = query.removePrefix(">").trim().lowercase()
        if (q.isEmpty()) return commands
        return commands.filter { item ->
            item.title.lowercase().contains(q) ||
                item.category.lowercase().contains(q) ||
                item.id.lowercase().contains(q)
        }
    }
}

public sealed interface OmnisearchMode {
    public val itemCount: Int

    public data class DocumentSearch(
        val results: List<SearchResultItemState> = emptyList(),
        val isLoading: Boolean = false,
    ) : OmnisearchMode {
        override val itemCount: Int
            get() = results.size
    }

    public data class CommandPalette(
        val commands: List<CommandPaletteItem> = emptyList(),
    ) : OmnisearchMode {
        override val itemCount: Int
            get() = commands.size

        public val commandItems: List<CommandPaletteItem>
            get() = commands
    }
}

@CircuitSerializable(AppScope::class)
public data class OmnisearchScreen(
    val initialQuery: String = "",
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class UpdateQuery(val query: String) : Event

        public data class SelectResult(val docId: String, val rootId: String) : Event

        public data class ExecuteCommand(val commandId: String) : Event

        public data class MoveSelection(val delta: Int) : Event

        public data object ExecuteSelected : Event

        public data object ClearQuery : Event

        public data object Dismiss : Event
    }

    public data class State(
        val query: String = "",
        val mode: OmnisearchMode = OmnisearchMode.DocumentSearch(),
        val selectedIndex: Int = 0,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
