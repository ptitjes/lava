package io.github.ptitjes.lava.ui.screens.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.runtime.screen.Screen
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.serialization.Serializable

@Serializable
public data object CreateLocalVaultScreen : Screen {
    public data class State(
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState

    public sealed interface Event : CircuitUiEvent {
        public data object Back : Event
    }
}

@AssistedInject
public class CreateLocalVaultPresenter(
    @Assisted private val navigator: Navigator,
) : Presenter<CreateLocalVaultScreen.State> {
    @CircuitInject(CreateLocalVaultScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): CreateLocalVaultPresenter
    }

    @Composable
    override fun present(): CreateLocalVaultScreen.State = CreateLocalVaultScreen.State { event ->
        when (event) {
            CreateLocalVaultScreen.Event.Back -> navigator.pop()
        }
    }
}

@CircuitInject(CreateLocalVaultScreen::class, AppScope::class)
@Composable
public fun CreateLocalVaultUi(
    state: CreateLocalVaultScreen.State,
    modifier: Modifier = Modifier,
) {
    PlaceholderOnboardingScreen(
        title = "Create Local Vault",
        onBack = { state.eventSink(CreateLocalVaultScreen.Event.Back) },
        modifier = modifier,
    )
}

@Serializable
public data object RestoreRecoveryPhraseScreen : Screen {
    public data class State(
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState

    public sealed interface Event : CircuitUiEvent {
        public data object Back : Event
    }
}

@AssistedInject
public class RestoreRecoveryPhrasePresenter(
    @Assisted private val navigator: Navigator,
) : Presenter<RestoreRecoveryPhraseScreen.State> {
    @CircuitInject(RestoreRecoveryPhraseScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): RestoreRecoveryPhrasePresenter
    }

    @Composable
    override fun present(): RestoreRecoveryPhraseScreen.State =
        RestoreRecoveryPhraseScreen.State { event ->
            when (event) {
                RestoreRecoveryPhraseScreen.Event.Back -> navigator.pop()
            }
        }
}

@CircuitInject(RestoreRecoveryPhraseScreen::class, AppScope::class)
@Composable
public fun RestoreRecoveryPhraseUi(
    state: RestoreRecoveryPhraseScreen.State,
    modifier: Modifier = Modifier,
) {
    PlaceholderOnboardingScreen(
        title = "Restore from Recovery Phrase",
        onBack = { state.eventSink(RestoreRecoveryPhraseScreen.Event.Back) },
        modifier = modifier,
    )
}

@Composable
private fun PlaceholderOnboardingScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicText(
                text = title,
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            BasicText(
                text = "Back",
                modifier = Modifier.clickable(role = Role.Button, onClick = onBack).padding(8.dp),
                style = TextStyle(color = LavaTheme.colors.accentPrimary),
            )
        }
    }
}
