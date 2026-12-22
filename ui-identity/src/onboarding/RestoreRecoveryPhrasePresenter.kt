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
import io.github.ptitjes.lava.core.identity.HubInceptionLookup
import io.github.ptitjes.lava.core.identity.HubInceptionLookupException
import io.github.ptitjes.lava.core.identity.HubInceptionVerifier
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.InceptionBundle
import io.github.ptitjes.lava.core.identity.RecoveryKeyMismatchException
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.core.identity.VerifiedHubPersonaMatch
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SecuritySettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.UserProfileSettings
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.util.defaultDeviceName
import io.github.ptitjes.lava.ui.util.supportsCustomCaPinning as platformSupportsCustomCaPinning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

public class RestoreRecoveryPhrasePresenter(
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val settingsStore: SettingsStore,
    private val treeStore: TreeStore,
    private val onStartCore: () -> Unit,
    private val defaultDeviceNameProvider: () -> String = ::defaultDeviceName,
    private val navigator: Navigator,
    private val hubInceptionLookup: HubInceptionLookup = HubInceptionLookup.Unsupported,
    private val supportsCustomCaPinning: Boolean = platformSupportsCustomCaPinning,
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
        hubInceptionLookup = coreGraph.hubInceptionLookup,
    )

    @CircuitInject(RestoreRecoveryPhraseScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator): RestoreRecoveryPhrasePresenter
    }

    @Composable
    override fun present(): RestoreRecoveryPhraseScreen.State {
        val scope = rememberCoroutineScope()
        val hubSlice = remember(settingsStore) { settingsStore.slice(HubSettings.Key) }
        val initialHubSettings = remember(hubSlice) { hubSlice.state.value }
        var draft by remember {
            mutableStateOf(
                RestoreRecoveryPhraseDraft(
                    deviceName = defaultDeviceNameProvider(),
                    hubUrlInput = initialHubSettings.hubUrl.orEmpty(),
                    pinnedCaCertificateInput = initialHubSettings.pinnedCaCertificate.orEmpty(),
                ),
            )
        }

        LaunchedEffect(hubSlice) {
            hubSlice.state.collect { configured ->
                if (!draft.hasEditedHubFields && draft.hubUrlInput.isBlank()) {
                    val url = configured.hubUrl.orEmpty()
                    val pin = configured.pinnedCaCertificate.orEmpty()
                    if (url != draft.hubUrlInput || pin != draft.pinnedCaCertificateInput) {
                        draft = draft.copy(hubUrlInput = url, pinnedCaCertificateInput = pin)
                    }
                }
            }
        }

        return draft.toUiState(supportsCustomCaPinning) { event ->
            val prev = draft
            val next = reduceRestoreEvent(draft = prev, event = event, navigator = navigator)
            draft = next
            dispatchSideEffects(
                scope = scope,
                prev = prev,
                next = next,
                updateDraft = { transform -> draft = transform(draft) },
            )
        }
    }

    private fun dispatchSideEffects(
        scope: CoroutineScope,
        prev: RestoreRecoveryPhraseDraft,
        next: RestoreRecoveryPhraseDraft,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        if (!prev.isValidatingPhrase && next.isValidatingPhrase) {
            scope.launch { validateAndAdvance(next, updateDraft) }
        } else if (!prev.isLookingUpHub && next.isLookingUpHub) {
            scope.launch { performStandaloneHubLookup(next, updateDraft) }
        }
        if (!prev.isSubmitting && next.isSubmitting) {
            val phrase = next.validatedPhrase ?: return
            scope.launch {
                submitRestoration(
                    phrase = phrase,
                    bundleText = next.validatedBundle,
                    statementWiresHex = next.validatedStatementWiresHex,
                    submitted = next,
                    updateDraft = updateDraft,
                )
            }
        }
    }

    private suspend fun performStandaloneHubLookup(
        snapshot: RestoreRecoveryPhraseDraft,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        val phraseResult = runSuspendCatching { RecoveryPhrase.parse(snapshot.phraseInput) }
        if (phraseResult.isFailure) {
            updateDraft {
                it.copy(
                    isLookingUpHub = false,
                    phraseError = phraseResult.exceptionOrNull()?.message,
                )
            }
            return
        }
        val parsedPhrase = phraseResult.getOrThrow()
        val lookupResult =
            lookupFromHub(
                recoveryPhrase = parsedPhrase,
                hubUrl = snapshot.hubUrlInput,
                pinnedCaCertificate = snapshot.pinnedCaCertificateInput,
            )
        lookupResult
            .onSuccess { match ->
                updateDraft {
                    it.copy(
                        isLookingUpHub = false,
                        resolvedHubBundle = match.bundle,
                        resolvedStatementWiresHex = match.statementWiresHex,
                        hubLookupStatus = "Matched Persona ${match.bundle.personaId} from Hub.",
                        hubLookupError = null,
                    )
                }
            }
            .onFailure { error ->
                updateDraft {
                    it.copy(
                        isLookingUpHub = false,
                        resolvedHubBundle = null,
                        resolvedStatementWiresHex = emptyList(),
                        hubLookupStatus = null,
                        hubLookupError = formatHubErrorMessage(error),
                    )
                }
            }
    }

    private suspend fun validateAndAdvance(
        snapshot: RestoreRecoveryPhraseDraft,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        val phraseResult = runSuspendCatching { RecoveryPhrase.parse(snapshot.phraseInput) }
        val parsedPhrase = phraseResult.getOrElse { error ->
            updateDraft {
                it.copy(
                    validatedPhrase = null,
                    phraseError = error.message,
                    isValidatingPhrase = false,
                )
            }
            return
        }

        if (snapshot.inceptionBundleInput.isNotBlank()) {
            advanceWithLocalBundle(parsedPhrase, snapshot.inceptionBundleInput, updateDraft)
            return
        }

        val cachedMatch = snapshot.resolvedHubBundle
        if (cachedMatch != null && matchesCommitment(parsedPhrase, cachedMatch)) {
            advanceToNames(
                updateDraft = updateDraft,
                phrase = parsedPhrase.phrase,
                bundleText = cachedMatch.toText(),
                statementWiresHex = snapshot.resolvedStatementWiresHex,
            )
            return
        }

        if (snapshot.hubUrlInput.isNotBlank()) {
            advanceWithHubLookup(parsedPhrase, snapshot, updateDraft)
            return
        }

        advanceToNames(
            updateDraft = updateDraft,
            phrase = parsedPhrase.phrase,
            bundleText = null,
            statementWiresHex = emptyList(),
        )
    }

    private suspend fun advanceWithLocalBundle(
        parsedPhrase: RecoveryPhrase,
        bundleInput: String,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        val bundleResult = runSuspendCatching { InceptionBundle.parse(bundleInput) }
        val parsedBundle = bundleResult.getOrElse { error ->
            updateDraft {
                it.copy(
                    validatedPhrase = null,
                    validatedBundle = null,
                    bundleError = error.message ?: "Invalid Inception bundle",
                    isValidatingPhrase = false,
                )
            }
            return
        }
        if (!matchesCommitment(parsedPhrase, parsedBundle)) {
            updateDraft {
                it.copy(
                    validatedPhrase = null,
                    validatedBundle = null,
                    bundleError = "Recovery phrase does not match the provided Inception bundle.",
                    isValidatingPhrase = false,
                )
            }
            return
        }
        advanceToNames(
            updateDraft = updateDraft,
            phrase = parsedPhrase.phrase,
            bundleText = bundleInput,
            statementWiresHex = emptyList(),
        )
    }

    private suspend fun advanceWithHubLookup(
        parsedPhrase: RecoveryPhrase,
        snapshot: RestoreRecoveryPhraseDraft,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        updateDraft {
            it.copy(
                isLookingUpHub = true,
                hubLookupError = null,
                hubLookupStatus = "Looking up public Inception on Hub...",
            )
        }
        lookupFromHub(
                recoveryPhrase = parsedPhrase,
                hubUrl = snapshot.hubUrlInput,
                pinnedCaCertificate = snapshot.pinnedCaCertificateInput,
            )
            .onSuccess { match ->
                updateDraft {
                    it.copy(
                        validatedPhrase = parsedPhrase.phrase,
                        phraseError = null,
                        validatedBundle = match.bundle.toText(),
                        validatedStatementWiresHex = match.statementWiresHex,
                        resolvedHubBundle = match.bundle,
                        resolvedStatementWiresHex = match.statementWiresHex,
                        bundleError = null,
                        hubLookupStatus = "Matched Persona ${match.bundle.personaId} from Hub.",
                        hubLookupError = null,
                        isLookingUpHub = false,
                        isValidatingPhrase = false,
                        step = RestoreRecoveryPhraseScreen.Step.NAMES,
                    )
                }
            }
            .onFailure { error ->
                updateDraft {
                    it.copy(
                        validatedPhrase = null,
                        validatedBundle = null,
                        validatedStatementWiresHex = emptyList(),
                        resolvedHubBundle = null,
                        resolvedStatementWiresHex = emptyList(),
                        hubLookupStatus = null,
                        hubLookupError = formatHubErrorMessage(error),
                        isLookingUpHub = false,
                        isValidatingPhrase = false,
                    )
                }
            }
    }

    private fun advanceToNames(
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
        phrase: String,
        bundleText: String?,
        statementWiresHex: List<String>,
    ) {
        updateDraft {
            it.copy(
                validatedPhrase = phrase,
                phraseError = null,
                validatedBundle = bundleText,
                validatedStatementWiresHex = statementWiresHex,
                bundleError = null,
                hubLookupError = null,
                isValidatingPhrase = false,
                step = RestoreRecoveryPhraseScreen.Step.NAMES,
            )
        }
    }

    private suspend fun lookupFromHub(
        recoveryPhrase: RecoveryPhrase,
        hubUrl: String,
        pinnedCaCertificate: String,
    ): Result<VerifiedHubPersonaMatch> = runSuspendCatching {
        val normalizedUrl = hubUrl.trim()
        val normalizedPin = pinnedCaCertificate.trim().ifEmpty { null }
        if (!supportsCustomCaPinning && normalizedPin != null) {
            throw HubInceptionLookupException.UnsupportedPinning(
                "Custom CA certificate pinning is not supported on this platform. " +
                    "Clear the pinned CA certificate or use a system-trusted CA.",
            )
        }
        val records =
            hubInceptionLookup.fetchInceptions(
                hubUrl = normalizedUrl,
                pinnedCaCertificate = normalizedPin,
            )
        if (records.isEmpty()) {
            throw RecoveryKeyMismatchException(
                "No Persona Inception records were found on this Hub.",
            )
        }
        HubInceptionVerifier.findMatchingPersona(recoveryPhrase, records)
            ?: throw RecoveryKeyMismatchException(
                "No matching Inception found on Hub for this recovery phrase.",
            )
    }

    private suspend fun submitRestoration(
        phrase: String,
        bundleText: String?,
        statementWiresHex: List<String>,
        submitted: RestoreRecoveryPhraseDraft,
        updateDraft: ((RestoreRecoveryPhraseDraft) -> RestoreRecoveryPhraseDraft) -> Unit,
    ) {
        val normalizedHubUrl = submitted.hubUrlInput.trim().ifEmpty { null }
        val normalizedPin = submitted.pinnedCaCertificateInput.trim().ifEmpty { null }
        val usedHubLookup =
            submitted.inceptionBundleInput.isBlank() &&
                normalizedHubUrl != null &&
                submitted.resolvedHubBundle != null
        completeVaultRestoration(
                phrase = phrase,
                bundleText = bundleText,
                statementWiresHex = statementWiresHex,
                hubUrl = normalizedHubUrl,
                pinnedCaCertificate = normalizedPin,
                usedHubLookup = usedHubLookup,
                displayName = submitted.displayName.trim(),
                deviceName = submitted.deviceName.trim(),
                biometricLockEnabled = submitted.biometricLockEnabled,
            )
            .onSuccess {
                updateDraft { it.copy(isSubmitting = false, errorMessage = null) }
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

    @Suppress("LongParameterList")
    private suspend fun completeVaultRestoration(
        phrase: String,
        bundleText: String?,
        statementWiresHex: List<String>,
        hubUrl: String?,
        pinnedCaCertificate: String?,
        usedHubLookup: Boolean,
        displayName: String,
        deviceName: String,
        biometricLockEnabled: Boolean,
    ): Result<Unit> = runSuspendCatching {
        identityStore.restoreFromRecoveryPhrase(
            phrase = phrase,
            bundleText = bundleText,
            accompanyingStatementWiresHex = statementWiresHex,
        )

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

        if (usedHubLookup && hubUrl != null) {
            settingsStore
                .slice(HubSettings.Key, SettingsScope.User)
                .set(
                    HubSettings(
                        hubUrl = hubUrl,
                        pinnedCaCertificate = pinnedCaCertificate,
                    ),
                )
        }

        onStartCore()
        if (treeStore.roots.value.isEmpty()) {
            treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
        }
    }
}

private suspend fun matchesCommitment(
    phrase: RecoveryPhrase,
    bundle: InceptionBundle,
): Boolean {
    val inception = runSuspendCatching { bundle.toInception() }.getOrNull() ?: return false
    if (inception.persona.value != bundle.personaId) return false
    return HubInceptionVerifier.verifyRecoveryCommitment(phrase, inception)
}
