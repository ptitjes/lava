package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.InceptionBundle
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SecuritySettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.util.defaultDeviceName
import kotlinx.coroutines.launch

public class RestoreRecoveryPhrasePresenter(
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val settingsStore: SettingsStore,
    private val treeStore: TreeStore,
    private val onStartCore: () -> Unit,
    private val defaultDeviceNameProvider: () -> String = ::defaultDeviceName,
    private val navigator: Navigator,
) : Presenter<RestoreRecoveryPhraseScreen.State> {

    @AssistedInject
    public constructor(
        coreGraph: CoreGraph,
        @Assisted navigator: Navigator,
    ) : this(
        identityStore = coreGraph.identityStore,
        deviceRegistryStore = coreGraph.deviceRegistryStore,
        settingsStore = coreGraph.settingsStore,
        treeStore = coreGraph.treeStore,
        onStartCore = { coreGraph.start() },
        navigator = navigator,
    )

    @CircuitInject(RestoreRecoveryPhraseScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): RestoreRecoveryPhrasePresenter
    }

    private data class WizardDraft(
        val step: RestoreRecoveryPhraseScreen.Step =
            RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE,
        val phraseInput: String = "",
        val validatedPhrase: String? = null,
        val phraseError: String? = null,
        val inceptionBundleInput: String = "",
        val validatedBundle: String? = null,
        val bundleError: String? = null,
        val isValidatingPhrase: Boolean = false,
        val displayName: String = "",
        val deviceName: String = "",
        val deviceNameError: String? = null,
        val biometricLockEnabled: Boolean = false,
        val isSubmitting: Boolean = false,
        val errorMessage: String? = null,
    )

    @Composable
    override fun present(): RestoreRecoveryPhraseScreen.State {
        val scope = rememberCoroutineScope()
        var draft by remember {
            mutableStateOf(WizardDraft(deviceName = defaultDeviceNameProvider()))
        }

        return RestoreRecoveryPhraseScreen.State(
            step = draft.step,
            phraseInput = draft.phraseInput,
            phraseError = draft.phraseError,
            inceptionBundleInput = draft.inceptionBundleInput,
            bundleError = draft.bundleError,
            isValidatingPhrase = draft.isValidatingPhrase,
            displayName = draft.displayName,
            deviceName = draft.deviceName,
            deviceNameError = draft.deviceNameError,
            biometricLockEnabled = draft.biometricLockEnabled,
            isSubmitting = draft.isSubmitting,
            errorMessage = draft.errorMessage,
        ) { event ->
            val prev = draft
            val next = reduceEvent(draft = prev, event = event)
            draft = next
            if (!prev.isValidatingPhrase && next.isValidatingPhrase) {
                scope.launch {
                    validateAndAdvance(next.phraseInput, next.inceptionBundleInput) {
                        draft = it(draft)
                    }
                }
            }
            if (!prev.isSubmitting && next.isSubmitting) {
                val phrase = next.validatedPhrase
                if (phrase != null) {
                    scope.launch {
                        submitRestoration(phrase, next.validatedBundle, next) { draft = it(draft) }
                    }
                }
            }
        }
    }

    private suspend fun validateAndAdvance(
        input: String,
        bundleInput: String,
        updateDraft: ((WizardDraft) -> WizardDraft) -> Unit,
    ) {
        val phraseResult = runSuspendCatching { RecoveryPhrase.parse(input) }
        val bundleResult =
            if (bundleInput.isNotBlank()) {
                runSuspendCatching { InceptionBundle.parse(bundleInput) }
            } else {
                Result.success(null)
            }

        if (phraseResult.isSuccess && bundleResult.isSuccess) {
            updateDraft {
                it.copy(
                    validatedPhrase = phraseResult.getOrThrow().phrase,
                    phraseError = null,
                    validatedBundle = bundleInput.takeIf { b -> b.isNotBlank() },
                    bundleError = null,
                    isValidatingPhrase = false,
                    step = RestoreRecoveryPhraseScreen.Step.NAMES,
                )
            }
        } else {
            updateDraft {
                it.copy(
                    validatedPhrase = null,
                    phraseError = phraseResult.exceptionOrNull()?.message,
                    validatedBundle = null,
                    bundleError =
                        bundleResult.exceptionOrNull()?.message ?: "Invalid Inception bundle",
                    isValidatingPhrase = false,
                )
            }
        }
    }

    private suspend fun submitRestoration(
        phrase: String,
        bundleText: String?,
        submitted: WizardDraft,
        updateDraft: ((WizardDraft) -> WizardDraft) -> Unit,
    ) {
        completeVaultRestoration(
                phrase = phrase,
                bundleText = bundleText,
                displayName = submitted.displayName.trim(),
                deviceName = submitted.deviceName.trim(),
                biometricLockEnabled = submitted.biometricLockEnabled,
            )
            .onSuccess {
                updateDraft { it.copy(isSubmitting = false) }
                navigator.resetRoot(WorkbenchScreen(showUsageTourPrompt = true))
            }
            .onFailure { error ->
                updateDraft {
                    it.copy(
                        isSubmitting = false,
                        errorMessage = error.message ?: "Failed to restore local vault",
                    )
                }
            }
    }

    private fun reduceEvent(
        draft: WizardDraft,
        event: RestoreRecoveryPhraseScreen.Event,
    ): WizardDraft =
        when (event) {
            RestoreRecoveryPhraseScreen.Event.Back -> {
                val prev = previousStep(draft.step)
                if (prev != null) draft.copy(step = prev)
                else {
                    navigator.pop()
                    draft
                }
            }
            is RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput ->
                draft.copy(
                    phraseInput = event.value,
                    validatedPhrase = null,
                    phraseError = null,
                )
            is RestoreRecoveryPhraseScreen.Event.UpdateInceptionBundleInput ->
                draft.copy(
                    inceptionBundleInput = event.value,
                    validatedBundle = null,
                    bundleError = null,
                )
            RestoreRecoveryPhraseScreen.Event.NextFromPhrase ->
                if (!draft.isValidatingPhrase && draft.phraseInput.isNotBlank()) {
                    draft.copy(isValidatingPhrase = true, phraseError = null, bundleError = null)
                } else {
                    draft
                }
            is RestoreRecoveryPhraseScreen.Event.UpdateDisplayName ->
                draft.copy(displayName = event.value)
            is RestoreRecoveryPhraseScreen.Event.UpdateDeviceName ->
                draft.copy(
                    deviceName = event.value,
                    deviceNameError = validateDeviceName(event.value),
                )
            RestoreRecoveryPhraseScreen.Event.NextFromNames -> nextFromNames(draft)
            is RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock ->
                draft.copy(biometricLockEnabled = event.enabled)
            RestoreRecoveryPhraseScreen.Event.Complete -> completeIfReady(draft)
        }

    private fun nextFromNames(draft: WizardDraft): WizardDraft {
        val error = validateDeviceName(draft.deviceName)
        return if (error == null) {
            draft.copy(
                deviceNameError = null,
                step = RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE,
            )
        } else {
            draft.copy(deviceNameError = error)
        }
    }

    private fun completeIfReady(draft: WizardDraft): WizardDraft =
        if (!draft.isSubmitting && draft.validatedPhrase != null && draft.deviceName.isNotBlank()) {
            draft.copy(isSubmitting = true, errorMessage = null)
        } else {
            draft
        }

    private fun previousStep(
        step: RestoreRecoveryPhraseScreen.Step,
    ): RestoreRecoveryPhraseScreen.Step? =
        when (step) {
            RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE -> null
            RestoreRecoveryPhraseScreen.Step.NAMES ->
                RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE
            RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE ->
                RestoreRecoveryPhraseScreen.Step.NAMES
        }

    private fun validateDeviceName(value: String): String? =
        if (value.isBlank()) "Device name cannot be empty" else null

    private suspend fun completeVaultRestoration(
        phrase: String,
        bundleText: String?,
        displayName: String,
        deviceName: String,
        biometricLockEnabled: Boolean,
    ): Result<Unit> = runSuspendCatching {
        identityStore.restoreFromRecoveryPhrase(phrase, bundleText)

        settingsStore
            .slice(UserProfileSettings.Key, SettingsScope.User)
            .set(UserProfileSettings(displayName = displayName))

        settingsStore
            .slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
            .set(DeviceProfileSettings(deviceName = deviceName))
        deviceRegistryStore.updateCurrentDeviceName(deviceName)

        settingsStore
            .slice(SecuritySettings.Key, SettingsScope.LocalOnly)
            .set(SecuritySettings(biometricLockEnabled = biometricLockEnabled))

        onStartCore()
        if (treeStore.roots.value.isEmpty()) {
            treeStore.createRoot("Personal")
        }
    }
}
