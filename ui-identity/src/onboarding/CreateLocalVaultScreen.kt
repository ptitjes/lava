package io.github.ptitjes.lava.ui.identity.onboarding

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope

@CircuitSerializable(AppScope::class)
public data object CreateLocalVaultScreen : Screen {
    public enum class Step {
        RECOVERY_PHRASE,
        NAMES,
        BIOMETRIC_PREFERENCE,
        INCEPTION_BUNDLE,
    }

    public data class State(
        val step: Step = Step.RECOVERY_PHRASE,
        val recoveryWords: List<String> = emptyList(),
        val isPhraseCopied: Boolean = false,
        val hasSavedPhrase: Boolean = false,
        val personaId: String? = null,
        val inceptionBundleText: String? = null,
        val inceptionBundleQrPayload: String? = null,
        val isBundleCopied: Boolean = false,
        val isBundleQrCopied: Boolean = false,
        val savedBundleFilePath: String? = null,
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

        public data object CopyInceptionBundle : Event

        public data object CopyInceptionBundleQr : Event

        public data class SavedInceptionBundleFile(public val path: String?) : Event

        public data class ToggleSavedPhrase(public val checked: Boolean) : Event

        public data object NextFromPhrase : Event

        public data class UpdateDisplayName(public val value: String) : Event

        public data class UpdateDeviceName(public val value: String) : Event

        public data object NextFromNames : Event

        public data class ToggleBiometricLock(public val enabled: Boolean) : Event

        public data object Complete : Event

        public data object FinishOnboarding : Event
    }
}
