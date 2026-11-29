package io.github.ptitjes.lava.ui.screens.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.contracts.AppBootstrap
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen

public class SplashPresenter(
    private val bootstrap: AppBootstrap,
    private val onStartCore: () -> Unit,
    private val navigator: Navigator,
) : Presenter<SplashScreen.State> {

    @AssistedInject
    public constructor(
        bootstrap: AppBootstrap,
        coreGraph: CoreGraph,
        @Assisted navigator: Navigator,
    ) : this(
        bootstrap = bootstrap,
        onStartCore = { coreGraph.start() },
        navigator = navigator,
    )

    @CircuitInject(SplashScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): SplashPresenter
    }

    @Composable
    override fun present(): SplashScreen.State {
        LaunchedEffect(Unit) {
            if (bootstrap.isFirstLaunch()) {
                navigator.resetRoot(OnboardingHubScreen)
            } else {
                onStartCore()
                navigator.resetRoot(WorkbenchScreen())
            }
        }
        return SplashScreen.State(isChecking = true)
    }
}
