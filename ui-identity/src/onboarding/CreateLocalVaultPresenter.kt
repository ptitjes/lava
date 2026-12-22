package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import io.github.ptitjes.lava.core.foundation.RootId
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

public class CreateLocalVaultPresenter(
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val settingsStore: SettingsStore,
    private val treeStore: TreeStore,
    private val onStartCore: () -> Unit,
    private val defaultDeviceNameProvider: () -> String = ::defaultDeviceName,
    private val navigator: Navigator,
) : Presenter<CreateLocalVaultScreen.State> {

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

    @CircuitInject(CreateLocalVaultScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): CreateLocalVaultPresenter
    }

    private data class WizardDraft(
        val step: CreateLocalVaultScreen.Step = CreateLocalVaultScreen.Step.RECOVERY_PHRASE,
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
    )

    @Composable
    override fun present(): CreateLocalVaultScreen.State {
        val scope = rememberCoroutineScope()
        var draft by remember {
            mutableStateOf(WizardDraft(deviceName = defaultDeviceNameProvider()))
        }

        LaunchedEffect(Unit) {
            if (draft.recoveryWords.isEmpty()) {
                val phrase = RecoveryPhrase.generate()
                draft = draft.copy(recoveryWords = phrase.words)
            }
        }

        return draft.toScreenState { event ->
            draft =
                reduceEvent(
                    draft = draft,
                    event = event,
                    onSubmit = { submitted ->
                        scope.launch {
                            draft = submitVaultCreation(submitted, draft)
                        }
                    },
                )
        }
    }

    private fun WizardDraft.toScreenState(
        eventSink: (CreateLocalVaultScreen.Event) -> Unit,
    ): CreateLocalVaultScreen.State =
        CreateLocalVaultScreen.State(
            step = step,
            recoveryWords = recoveryWords,
            isPhraseCopied = isPhraseCopied,
            hasSavedPhrase = hasSavedPhrase,
            personaId = personaId,
            inceptionBundleText = inceptionBundleText,
            inceptionBundleQrPayload = inceptionBundleQrPayload,
            isBundleCopied = isBundleCopied,
            isBundleQrCopied = isBundleQrCopied,
            savedBundleFilePath = savedBundleFilePath,
            displayName = displayName,
            deviceName = deviceName,
            deviceNameError = deviceNameError,
            biometricLockEnabled = biometricLockEnabled,
            isSubmitting = isSubmitting,
            errorMessage = errorMessage,
            eventSink = eventSink,
        )

    private suspend fun submitVaultCreation(
        submitted: WizardDraft,
        current: WizardDraft,
    ): WizardDraft =
        completeVaultCreation(
                phrase = submitted.recoveryWords.joinToString(" "),
                displayName = submitted.displayName.trim(),
                deviceName = submitted.deviceName.trim(),
                biometricLockEnabled = submitted.biometricLockEnabled,
            )
            .fold(
                onSuccess = { bundle ->
                    current.copy(
                        isSubmitting = false,
                        step = CreateLocalVaultScreen.Step.INCEPTION_BUNDLE,
                        personaId = bundle.personaId,
                        inceptionBundleText = bundle.toJson(),
                        inceptionBundleQrPayload = bundle.toQrString(),
                    )
                },
                onFailure = { error ->
                    current.copy(
                        isSubmitting = false,
                        errorMessage = error.message ?: "Failed to create local vault",
                    )
                },
            )

    private fun reduceEvent(
        draft: WizardDraft,
        event: CreateLocalVaultScreen.Event,
        onSubmit: (WizardDraft) -> Unit,
    ): WizardDraft =
        when (event) {
            CreateLocalVaultScreen.Event.Back -> handleBack(draft)
            CreateLocalVaultScreen.Event.CopyPhrase -> draft.copy(isPhraseCopied = true)
            CreateLocalVaultScreen.Event.CopyInceptionBundle -> draft.copy(isBundleCopied = true)
            CreateLocalVaultScreen.Event.CopyInceptionBundleQr ->
                draft.copy(isBundleQrCopied = true)
            is CreateLocalVaultScreen.Event.SavedInceptionBundleFile ->
                draft.copy(savedBundleFilePath = event.path)
            is CreateLocalVaultScreen.Event.ToggleSavedPhrase ->
                draft.copy(hasSavedPhrase = event.checked)
            CreateLocalVaultScreen.Event.NextFromPhrase -> nextFromPhrase(draft)
            is CreateLocalVaultScreen.Event.UpdateDisplayName ->
                draft.copy(displayName = event.value)
            is CreateLocalVaultScreen.Event.UpdateDeviceName ->
                draft.copy(
                    deviceName = event.value,
                    deviceNameError = validateDeviceName(event.value),
                )
            CreateLocalVaultScreen.Event.NextFromNames -> nextFromNames(draft)
            is CreateLocalVaultScreen.Event.ToggleBiometricLock ->
                draft.copy(biometricLockEnabled = event.enabled)
            CreateLocalVaultScreen.Event.Complete -> completeIfReady(draft, onSubmit)
            CreateLocalVaultScreen.Event.FinishOnboarding -> {
                navigator.resetRoot(WorkbenchScreen(showUsageTourPrompt = true))
                draft
            }
        }

    private fun handleBack(draft: WizardDraft): WizardDraft {
        val prev = previousStep(draft.step)
        return when {
            draft.step == CreateLocalVaultScreen.Step.INCEPTION_BUNDLE -> draft
            prev != null -> draft.copy(step = prev)
            else -> {
                navigator.pop()
                draft
            }
        }
    }

    private fun nextFromPhrase(draft: WizardDraft): WizardDraft =
        if (draft.recoveryWords.size == 24 && draft.hasSavedPhrase) {
            draft.copy(step = CreateLocalVaultScreen.Step.NAMES)
        } else {
            draft
        }

    private fun nextFromNames(draft: WizardDraft): WizardDraft {
        val error = validateDeviceName(draft.deviceName)
        return if (error == null) {
            draft.copy(
                deviceNameError = null,
                step = CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE,
            )
        } else {
            draft.copy(deviceNameError = error)
        }
    }

    private fun completeIfReady(
        draft: WizardDraft,
        onSubmit: (WizardDraft) -> Unit,
    ): WizardDraft =
        if (
            !draft.isSubmitting && draft.recoveryWords.size == 24 && draft.deviceName.isNotBlank()
        ) {
            val next = draft.copy(isSubmitting = true, errorMessage = null)
            onSubmit(next)
            next
        } else {
            draft
        }

    private fun previousStep(step: CreateLocalVaultScreen.Step): CreateLocalVaultScreen.Step? =
        when (step) {
            CreateLocalVaultScreen.Step.RECOVERY_PHRASE -> null
            CreateLocalVaultScreen.Step.NAMES -> CreateLocalVaultScreen.Step.RECOVERY_PHRASE
            CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE -> CreateLocalVaultScreen.Step.NAMES
            CreateLocalVaultScreen.Step.INCEPTION_BUNDLE -> null
        }

    private fun validateDeviceName(value: String): String? =
        if (value.isBlank()) "Device name cannot be empty" else null

    private suspend fun completeVaultCreation(
        phrase: String,
        displayName: String,
        deviceName: String,
        biometricLockEnabled: Boolean,
    ): Result<InceptionBundle> = runSuspendCatching {
        val recoveryPhrase = RecoveryPhrase.parse(phrase)
        val (_, bundle) = identityStore.mintPersona(recoveryPhrase, deviceName)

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
            treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
        }
        bundle
    }
}
