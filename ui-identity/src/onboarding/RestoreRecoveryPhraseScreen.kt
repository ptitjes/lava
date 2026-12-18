package io.github.ptitjes.lava.ui.identity.onboarding

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope

@CircuitSerializable(AppScope::class)
public data object RestoreRecoveryPhraseScreen : Screen {
    public enum class Step {
        RECOVERY_PHRASE,
        NAMES,
        BIOMETRIC_PREFERENCE,
    }

    public data class State(
        val step: Step = Step.RECOVERY_PHRASE,
        val phraseInput: String = "",
        val phraseError: String? = null,
        val inceptionBundleInput: String = "",
        val bundleError: String? = null,
        val isValidatingPhrase: Boolean = false,
        val displayName: String = "",
        val deviceName: String = "",
        val deviceNameError: String? = null,
        val biometricLockEnabled: Boolean = false,
        val isSubmitting: Boolean = false,
        val errorMessage: String? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val canAdvanceFromPhrase: Boolean
            get() = phraseInput.isNotBlank() && !isValidatingPhrase

        public val canAdvanceFromNames: Boolean
            get() = deviceName.isNotBlank() && deviceNameError == null
    }

    public sealed interface Event : CircuitUiEvent {
        public data object Back : Event

        public data class UpdatePhraseInput(public val value: String) : Event

        public data class UpdateInceptionBundleInput(public val value: String) : Event

        public data object NextFromPhrase : Event

        public data class UpdateDisplayName(public val value: String) : Event

        public data class UpdateDeviceName(public val value: String) : Event

        public data object NextFromNames : Event

        public data class ToggleBiometricLock(public val enabled: Boolean) : Event

        public data object Complete : Event
    }
}
