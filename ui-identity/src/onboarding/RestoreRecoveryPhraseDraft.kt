package io.github.ptitjes.lava.ui.identity.onboarding

import com.slack.circuit.runtime.Navigator
import io.github.ptitjes.lava.core.identity.HubInceptionLookupException
import io.github.ptitjes.lava.core.identity.InceptionBundle
import io.github.ptitjes.lava.core.identity.RecoveryKeyMismatchException

internal data class RestoreRecoveryPhraseDraft(
    val step: RestoreRecoveryPhraseScreen.Step = RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE,
    val phraseInput: String = "",
    val validatedPhrase: String? = null,
    val phraseError: String? = null,
    val inceptionBundleInput: String = "",
    val validatedBundle: String? = null,
    val validatedStatementWiresHex: List<String> = emptyList(),
    val bundleError: String? = null,
    val hubUrlInput: String = "",
    val pinnedCaCertificateInput: String = "",
    val hasEditedHubFields: Boolean = false,
    val isLookingUpHub: Boolean = false,
    val hubLookupStatus: String? = null,
    val hubLookupError: String? = null,
    val resolvedHubBundle: InceptionBundle? = null,
    val resolvedStatementWiresHex: List<String> = emptyList(),
    val isValidatingPhrase: Boolean = false,
    val displayName: String = "",
    val deviceName: String = "",
    val deviceNameError: String? = null,
    val biometricLockEnabled: Boolean = false,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
) {
    fun toUiState(
        supportsCustomCaPinning: Boolean,
        eventSink: (RestoreRecoveryPhraseScreen.Event) -> Unit,
    ): RestoreRecoveryPhraseScreen.State =
        RestoreRecoveryPhraseScreen.State(
            step = step,
            phraseInput = phraseInput,
            phraseError = phraseError,
            inceptionBundleInput = inceptionBundleInput,
            bundleError = bundleError,
            hubUrlInput = hubUrlInput,
            pinnedCaCertificateInput = pinnedCaCertificateInput,
            supportsCustomCaPinning = supportsCustomCaPinning,
            isLookingUpHub = isLookingUpHub,
            hubLookupStatus = hubLookupStatus,
            hubLookupError = hubLookupError,
            resolvedPersonaId = resolvedHubBundle?.personaId,
            isValidatingPhrase = isValidatingPhrase,
            displayName = displayName,
            deviceName = deviceName,
            deviceNameError = deviceNameError,
            biometricLockEnabled = biometricLockEnabled,
            isSubmitting = isSubmitting,
            errorMessage = errorMessage,
            eventSink = eventSink,
        )
}

internal fun reduceRestoreEvent(
    draft: RestoreRecoveryPhraseDraft,
    event: RestoreRecoveryPhraseScreen.Event,
    navigator: Navigator,
): RestoreRecoveryPhraseDraft =
    when (event) {
        RestoreRecoveryPhraseScreen.Event.Back ->
            when (draft.step) {
                RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE -> {
                    navigator.pop()
                    draft
                }
                RestoreRecoveryPhraseScreen.Step.NAMES ->
                    draft.copy(
                        step = RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE,
                        errorMessage = null,
                    )
                RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE ->
                    draft.copy(
                        step = RestoreRecoveryPhraseScreen.Step.NAMES,
                        errorMessage = null,
                    )
            }
        is RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput,
        is RestoreRecoveryPhraseScreen.Event.UpdateInceptionBundleInput,
        is RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput,
        is RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput,
        RestoreRecoveryPhraseScreen.Event.LookupHubInception,
        RestoreRecoveryPhraseScreen.Event.NextFromPhrase -> reducePhraseStepEvent(draft, event)
        is RestoreRecoveryPhraseScreen.Event.UpdateDisplayName,
        is RestoreRecoveryPhraseScreen.Event.UpdateDeviceName,
        RestoreRecoveryPhraseScreen.Event.NextFromNames,
        is RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock,
        RestoreRecoveryPhraseScreen.Event.Complete -> reduceNamesAndBiometricsEvent(draft, event)
    }

private fun reducePhraseStepEvent(
    draft: RestoreRecoveryPhraseDraft,
    event: RestoreRecoveryPhraseScreen.Event,
): RestoreRecoveryPhraseDraft =
    when (event) {
        is RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput ->
            draft.copy(
                phraseInput = event.value,
                validatedPhrase = null,
                phraseError = null,
                hubLookupStatus = null,
                hubLookupError = null,
                resolvedHubBundle = null,
                resolvedStatementWiresHex = emptyList(),
            )
        is RestoreRecoveryPhraseScreen.Event.UpdateInceptionBundleInput ->
            draft.copy(
                inceptionBundleInput = event.value,
                validatedBundle = null,
                validatedStatementWiresHex = emptyList(),
                bundleError = null,
            )
        is RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput ->
            draft.copy(
                hubUrlInput = event.value,
                hasEditedHubFields = true,
                hubLookupStatus = null,
                hubLookupError = null,
                resolvedHubBundle = null,
                resolvedStatementWiresHex = emptyList(),
            )
        is RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput ->
            draft.copy(
                pinnedCaCertificateInput = event.value,
                hasEditedHubFields = true,
                hubLookupStatus = null,
                hubLookupError = null,
                resolvedHubBundle = null,
                resolvedStatementWiresHex = emptyList(),
            )
        RestoreRecoveryPhraseScreen.Event.LookupHubInception -> startHubLookupIfReady(draft)
        RestoreRecoveryPhraseScreen.Event.NextFromPhrase -> startPhraseValidationIfReady(draft)
        else -> draft
    }

private fun startHubLookupIfReady(draft: RestoreRecoveryPhraseDraft): RestoreRecoveryPhraseDraft =
    if (
        !draft.isLookingUpHub &&
            !draft.isValidatingPhrase &&
            draft.phraseInput.isNotBlank() &&
            draft.hubUrlInput.isNotBlank() &&
            draft.inceptionBundleInput.isBlank()
    ) {
        draft.copy(
            isLookingUpHub = true,
            phraseError = null,
            hubLookupError = null,
            hubLookupStatus = "Looking up public Inception on Hub...",
            resolvedHubBundle = null,
            resolvedStatementWiresHex = emptyList(),
        )
    } else {
        draft
    }

private fun startPhraseValidationIfReady(
    draft: RestoreRecoveryPhraseDraft,
): RestoreRecoveryPhraseDraft =
    if (!draft.isValidatingPhrase && !draft.isLookingUpHub && draft.phraseInput.isNotBlank()) {
        draft.copy(
            isValidatingPhrase = true,
            phraseError = null,
            bundleError = null,
            hubLookupError = null,
        )
    } else {
        draft
    }

private fun reduceNamesAndBiometricsEvent(
    draft: RestoreRecoveryPhraseDraft,
    event: RestoreRecoveryPhraseScreen.Event,
): RestoreRecoveryPhraseDraft =
    when (event) {
        is RestoreRecoveryPhraseScreen.Event.UpdateDisplayName ->
            draft.copy(displayName = event.value)
        is RestoreRecoveryPhraseScreen.Event.UpdateDeviceName ->
            draft.copy(
                deviceName = event.value,
                deviceNameError =
                    if (event.value.isBlank()) "Device name cannot be empty" else null,
            )
        RestoreRecoveryPhraseScreen.Event.NextFromNames -> nextFromNames(draft)
        is RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock ->
            draft.copy(biometricLockEnabled = event.enabled)
        RestoreRecoveryPhraseScreen.Event.Complete -> completeIfReady(draft)
        else -> draft
    }

private fun nextFromNames(draft: RestoreRecoveryPhraseDraft): RestoreRecoveryPhraseDraft =
    if (draft.deviceName.isNotBlank()) {
        draft.copy(
            deviceNameError = null,
            step = RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE,
        )
    } else {
        draft.copy(deviceNameError = "Device name cannot be empty")
    }

private fun completeIfReady(draft: RestoreRecoveryPhraseDraft): RestoreRecoveryPhraseDraft =
    if (!draft.isSubmitting && draft.validatedPhrase != null && draft.deviceName.isNotBlank()) {
        draft.copy(isSubmitting = true, errorMessage = null)
    } else {
        draft
    }

internal fun formatHubErrorMessage(error: Throwable): String =
    when (error) {
        is HubInceptionLookupException,
        is RecoveryKeyMismatchException -> error.message ?: "Hub recovery lookup failed."
        else -> error.message ?: "Failed to look up Inception on Hub."
    }
