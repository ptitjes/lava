package io.github.ptitjes.lava.ui.screens.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import kotlinx.serialization.Serializable

@Serializable
public data class SettingsScreen(
    val initialNodeId: SettingsNodeId? = null,
) : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class SelectNode(val nodeId: SettingsNodeId) : Event

        public data class ToggleNodeExpansion(val nodeId: SettingsNodeId) : Event

        public data class DrillDown(val nodeId: SettingsNodeId) : Event

        public data object NavigateBack : Event

        public data object Close : Event
    }

    public data class TreeNode(
        val node: SettingsNode,
        val children: List<TreeNode> = emptyList(),
        val panels: List<SettingsPanel> = emptyList(),
        val isExpanded: Boolean = true,
    )

    public data class State(
        val rootNodes: List<TreeNode>,
        val selectedNodeId: SettingsNodeId?,
        val selectedNode: TreeNode?,
        val compactBackStack: List<SettingsNodeId>,
        val currentCompactNode: TreeNode?,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
