package io.github.ptitjes.lava.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsStore
import kotlinx.coroutines.launch

@CircuitInject(HubSettingsScreen::class, AppScope::class)
@Inject
public class HubSettingsPresenter(
    private val settingsStore: SettingsStore,
) : Presenter<HubSettingsScreen.State> {

    private val hubSettings = settingsStore.slice(HubSettings.Key)

    @Composable
    override fun present(): HubSettingsScreen.State {
        val hubSettings by this@HubSettingsPresenter.hubSettings.state.collectAsState()
        val scope = rememberCoroutineScope()

        return HubSettingsScreen.State(
            hubUrl = hubSettings.hubUrl,
            pinnedCaCertificate = hubSettings.pinnedCaCertificate,
            isConfigured = hubSettings.isConfigured,
            supportsCustomCaPinning = supportsCustomCaPinning,
            eventSink = { event ->
                when (event) {
                    is HubSettingsScreen.Event.UpdateHubUrl -> {
                        scope.launch {
                            this@HubSettingsPresenter.hubSettings.update { current ->
                                current.copy(hubUrl = event.hubUrl?.trim()?.ifEmpty { null })
                            }
                        }
                    }

                    is HubSettingsScreen.Event.UpdatePinnedCaCertificate -> {
                        scope.launch {
                            this@HubSettingsPresenter.hubSettings.update { current ->
                                current.copy(
                                    pinnedCaCertificate =
                                        event.certificate?.trim()?.ifEmpty { null },
                                )
                            }
                        }
                    }

                    is HubSettingsScreen.Event.ClearHubSettings -> {
                        scope.launch {
                            this@HubSettingsPresenter.hubSettings.update {
                                HubSettings()
                            }
                        }
                    }
                }
            },
        )
    }
}
