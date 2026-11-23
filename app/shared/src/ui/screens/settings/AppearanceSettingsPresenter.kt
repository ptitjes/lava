package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.settings.AppearanceSettings
import io.github.ptitjes.lava.core.settings.SettingsSlice
import kotlinx.coroutines.launch

@CircuitInject(AppearanceSettingsScreen::class, AppScope::class)
@Inject
public class AppearanceSettingsPresenter(
    private val appearanceSettings: SettingsSlice<AppearanceSettings>,
) : Presenter<AppearanceSettingsScreen.State> {

    @Composable
    override fun present(): AppearanceSettingsScreen.State {
        val settings by appearanceSettings.state.collectAsState()
        val scope = rememberCoroutineScope()

        return AppearanceSettingsScreen.State(
            themeMode = settings.themeMode,
            eventSink = { event ->
                when (event) {
                    is AppearanceSettingsScreen.Event.SelectThemeMode -> {
                        scope.launch {
                            appearanceSettings.update { current ->
                                current.copy(themeMode = event.themeMode)
                            }
                        }
                    }
                }
            },
        )
    }
}
