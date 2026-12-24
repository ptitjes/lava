package io.github.ptitjes.lava.ui.identity.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.ui.utils.retain

@CircuitInject(PersonaBackupSettingsScreen::class, AppScope::class)
@Inject
public class PersonaBackupSettingsPresenter(
    private val identityStore: IdentityStore,
) : Presenter<PersonaBackupSettingsScreen.State> {

    private class BackupStateHolder {
        var isLoading by mutableStateOf(true)
        var personaId by mutableStateOf<String?>(null)
        var bundleText by mutableStateOf("")
        var isBundleCopied by mutableStateOf(false)
        var errorMessage by mutableStateOf<String?>(null)
        var refreshTrigger by mutableStateOf(0L)
    }

    @Composable
    override fun present(): PersonaBackupSettingsScreen.State {
        val state = retain { BackupStateHolder() }
        val localUser by identityStore.identityState.collectAsRetainedState(null)
        val personaGraph by identityStore.personaGraph.collectAsRetainedState(null)

        LaunchedEffect(localUser, personaGraph, state.refreshTrigger) {
            state.isLoading = true
            state.errorMessage = null
            runSuspendCatching {
                if (!identityStore.hasPersistedIdentity()) {
                    null
                } else {
                    identityStore.getInceptionBundle()
                }
            }
                .onSuccess { bundle ->
                    if (bundle != null) {
                        state.personaId = bundle.personaId
                        state.bundleText = bundle.toJson()
                    } else {
                        state.personaId = null
                        state.bundleText = ""
                    }
                    state.isLoading = false
                }
                .onFailure { error ->
                    state.errorMessage = error.message ?: "Failed to load Inception bundle"
                    state.isLoading = false
                }
        }

        return PersonaBackupSettingsScreen.State(
            isLoading = state.isLoading,
            personaId = state.personaId,
            bundleText = state.bundleText,
            isBundleCopied = state.isBundleCopied,
            errorMessage = state.errorMessage,
        ) { event ->
            when (event) {
                PersonaBackupSettingsScreen.Event.CopyBundle -> state.isBundleCopied = true
                PersonaBackupSettingsScreen.Event.Refresh -> {
                    state.isBundleCopied = false
                    state.refreshTrigger++
                }
            }
        }
    }
}
