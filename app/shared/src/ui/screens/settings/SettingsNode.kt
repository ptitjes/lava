package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.ui.graphics.vector.ImageVector
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Multibinds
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

@ContributesTo(AppScope::class)
public interface SettingsGraphModule {
    @Multibinds(allowEmpty = true) public fun settingsNodes(): Set<SettingsNode>

    @Multibinds(allowEmpty = true) public fun settingsPanels(): Set<SettingsPanel>
}
