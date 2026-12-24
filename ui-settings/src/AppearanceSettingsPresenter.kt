package io.github.ptitjes.lava.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsStore
import kotlinx.coroutines.launch

@CircuitInject(AppearanceSettingsScreen::class, AppScope::class)
@Inject
public class AppearanceSettingsPresenter(
    private val settingsStore: SettingsStore,
) : Presenter<AppearanceSettingsScreen.State> {

    private val appearanceSettings = settingsStore.slice(AppearanceSettings.Key)

    @Composable
    override fun present(): AppearanceSettingsScreen.State {
        val appearanceSettings by
            this@AppearanceSettingsPresenter.appearanceSettings.state.collectAsState()
        val scope = rememberCoroutineScope()

        return AppearanceSettingsScreen.State(
            themeMode = appearanceSettings.themeMode,
            codeLigatures = appearanceSettings.codeLigatures,
            eventSink = { event ->
                when (event) {
                    is AppearanceSettingsScreen.Event.SelectThemeMode -> {
                        scope.launch {
                            this@AppearanceSettingsPresenter.appearanceSettings.update { current ->
                                current.copy(themeMode = event.themeMode)
                            }
                        }
                    }

                    is AppearanceSettingsScreen.Event.SetCodeLigatures -> {
                        scope.launch {
                            this@AppearanceSettingsPresenter.appearanceSettings.update { current ->
                                current.copy(codeLigatures = event.enabled)
                            }
                        }
                    }
                }
            },
        )
    }
}
