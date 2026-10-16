package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import kotlinx.serialization.Serializable

@Serializable
public data object SplashScreen : Screen {
    public data class State(
        val isChecking: Boolean = true,
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState

    public sealed interface Event : CircuitUiEvent
}

@Serializable
public data object OnboardingHubScreen : Screen {
    public data class State(
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState

    public sealed interface Event : CircuitUiEvent {
        public data object PairExistingDevice : Event

        public data object CreateLocalVault : Event

        public data object RestoreFromRecoveryPhrase : Event
    }
}

@Serializable
public data object CreateLocalVaultScreen : Screen {
    public enum class Step {
        RECOVERY_PHRASE,
        NAMES,
        BIOMETRIC_PREFERENCE,
    }

    public data class State(
        val step: Step = Step.RECOVERY_PHRASE,
        val recoveryWords: List<String> = emptyList(),
        val isPhraseCopied: Boolean = false,
        val hasSavedPhrase: Boolean = false,
        val displayName: String = "",
        val deviceName: String = "",
        val deviceNameError: String? = null,
        val biometricLockEnabled: Boolean = false,
        val isSubmitting: Boolean = false,
        val errorMessage: String? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val canAdvanceFromPhrase: Boolean
            get() = recoveryWords.size == 24 && hasSavedPhrase

        public val canAdvanceFromNames: Boolean
            get() = deviceName.isNotBlank() && deviceNameError == null
    }

    public sealed interface Event : CircuitUiEvent {
        public data object Back : Event

        public data object CopyPhrase : Event

        public data class ToggleSavedPhrase(public val checked: Boolean) : Event

        public data object NextFromPhrase : Event

        public data class UpdateDisplayName(public val value: String) : Event

        public data class UpdateDeviceName(public val value: String) : Event

        public data object NextFromNames : Event

        public data class ToggleBiometricLock(public val enabled: Boolean) : Event

        public data object Complete : Event
    }
}

@Serializable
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

        public data object NextFromPhrase : Event

        public data class UpdateDisplayName(public val value: String) : Event

        public data class UpdateDeviceName(public val value: String) : Event

        public data object NextFromNames : Event

        public data class ToggleBiometricLock(public val enabled: Boolean) : Event

        public data object Complete : Event
    }
}
