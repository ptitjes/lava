package io.github.ptitjes.lava.ui.contracts

import androidx.compose.ui.graphics.vector.ImageVector
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.foundation.ThemeMode
import kotlin.jvm.JvmInline
import kotlinx.serialization.Serializable

@JvmInline
@Serializable
public value class SettingsNodeId(public val value: String) : Comparable<SettingsNodeId> {
    override fun compareTo(other: SettingsNodeId): Int = value.compareTo(other.value)
}

@JvmInline
@Serializable
public value class SettingsPanelId(public val value: String) : Comparable<SettingsPanelId> {
    override fun compareTo(other: SettingsPanelId): Int = value.compareTo(other.value)
}

public data class SettingsNode(
    val id: SettingsNodeId,
    val parentId: SettingsNodeId? = null,
    val order: Int = 0,
    val titleKey: String,
    val icon: ImageVector? = null,
)

public data class SettingsPanel(
    val id: SettingsPanelId,
    val nodeId: SettingsNodeId,
    val order: Int = 0,
    val screen: Screen,
)

public interface SettingsGraphModule {
    public fun settingsNodes(): Set<SettingsNode>

    public fun settingsPanels(): Set<SettingsPanel>
}

@CircuitSerializable(AppScope::class)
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

@CircuitSerializable(AppScope::class)
public data object AppearanceSettingsScreen : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class SelectThemeMode(val themeMode: ThemeMode) : Event
    }

    public data class State(
        val themeMode: ThemeMode,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}

@CircuitSerializable(AppScope::class)
public data object HubSettingsScreen : Screen {
    public sealed interface Event : CircuitUiEvent {
        public data class UpdateHubUrl(val hubUrl: String?) : Event

        public data class UpdatePinnedCaCertificate(val certificate: String?) : Event

        public data object ClearHubSettings : Event
    }

    public data class State(
        val hubUrl: String?,
        val pinnedCaCertificate: String?,
        val isConfigured: Boolean,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}
