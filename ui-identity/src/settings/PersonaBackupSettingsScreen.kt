package io.github.ptitjes.lava.ui.identity.settings

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope

@CircuitSerializable(AppScope::class)
public data object PersonaBackupSettingsScreen : Screen {
    public data class State(
        val isLoading: Boolean = true,
        val personaId: String? = null,
        val bundleText: String = "",
        val qrPayload: String = "",
        val isBundleCopied: Boolean = false,
        val isQrCopied: Boolean = false,
        val savedFilePath: String? = null,
        val errorMessage: String? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val hasBundle: Boolean
            get() = bundleText.isNotBlank() && errorMessage.isNullOrBlank()
    }

    public sealed interface Event : CircuitUiEvent {
        public data object CopyBundle : Event

        public data object CopyQr : Event

        public data class SavedFile(public val path: String?) : Event

        public data object Refresh : Event
    }
}
