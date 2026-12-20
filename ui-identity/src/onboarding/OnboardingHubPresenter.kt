package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.runtime.Composable
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.theme.LavaTheme

@AssistedInject
public class OnboardingHubPresenter(
    @Assisted private val navigator: Navigator,
) : Presenter<OnboardingHubScreen.State> {

    @CircuitInject(OnboardingHubScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): OnboardingHubPresenter
    }

    @Composable
    override fun present(): OnboardingHubScreen.State {
        val isPhone = LavaTheme.capabilities.isTouchPlatform
        return OnboardingHubScreen.State { event ->
            when (event) {
                OnboardingHubScreen.Event.PairExistingDevice -> {
                    navigator.goTo(
                        DevicePairingScreen(
                            initialMode =
                                if (isPhone) {
                                    DevicePairingScreen.Mode.SCANNER_AUTHORIZE
                                } else {
                                    DevicePairingScreen.Mode.HOST_ENROLL
                                },
                            enrollOnly = true,
                        ),
                    )
                }
                OnboardingHubScreen.Event.CreateLocalVault -> {
                    navigator.goTo(CreateLocalVaultScreen)
                }
                OnboardingHubScreen.Event.RestoreFromRecoveryPhrase -> {
                    navigator.goTo(RestoreRecoveryPhraseScreen)
                }
            }
        }
    }
}
