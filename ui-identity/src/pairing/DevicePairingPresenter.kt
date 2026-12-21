package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DevicePairingSession
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.DeviceRevocationResult
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.PairingPayloadState
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.util.defaultDeviceName
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

public class DevicePairingPresenter(
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val devicePairingCoordinator: DevicePairingCoordinator,
    private val screen: DevicePairingScreen,
    private val settingsStore: SettingsStore? = null,
    private val onStartCore: () -> Unit = {},
    private val navigator: Navigator? = null,
) : Presenter<DevicePairingScreen.State> {

    @AssistedInject
    public constructor(
        coreGraph: CoreGraph,
        @Assisted navigator: Navigator,
        @Assisted screen: DevicePairingScreen,
    ) : this(
        identityStore = coreGraph.identityStore,
        deviceRegistryStore = coreGraph.deviceRegistryStore,
        devicePairingCoordinator = coreGraph.devicePairingCoordinator,
        screen = screen,
        settingsStore = coreGraph.settingsStore,
        onStartCore = { coreGraph.start() },
        navigator = navigator,
    )

    @CircuitInject(DevicePairingScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(navigator: Navigator, screen: DevicePairingScreen): DevicePairingPresenter
    }

    internal class PairingScreenHolder(initialMode: DevicePairingScreen.Mode) {
        var mode by mutableStateOf(initialMode)
        var activeHostSession by mutableStateOf<DevicePairingSession?>(null)
        var isEnrollCompleted by mutableStateOf(false)
        var deviceManagementRefresh by mutableStateOf(0L)
        var revocationFeedback by mutableStateOf<DevicePairingScreen.RevocationFeedback?>(null)
        var managementErrorMessage by mutableStateOf<String?>(null)
        var personaDevices by mutableStateOf<List<EnrolledDeviceState>?>(null)
    }

    @Composable
    override fun present(): DevicePairingScreen.State {
        val scope = rememberStableCoroutineScope()
        val state = retain { PairingScreenHolder(screen.initialMode) }
        val localUser by identityStore.identityState.collectAsRetainedState(null)
        val personaGraph by identityStore.personaGraph.collectAsRetainedState(null)
        val personaAnomalies = rememberPersonaAnomalies(identityStore)
        val enrolledDevices by
            deviceRegistryStore.enrolledDevices.collectAsRetainedState(emptyList())
        val (currentDeviceName, updateSyncedDeviceName) =
            rememberSyncedDeviceName(enrolledDevices, state.isEnrollCompleted)

        RefreshPersonaDevicesEffect(
            state = state,
            identityStore = identityStore,
            localUser = localUser,
            enrolledDevices = enrolledDevices,
            personaGraph = personaGraph,
            currentDeviceName = currentDeviceName,
        )

        val effectiveDevices = state.personaDevices ?: enrolledDevices
        return presentActiveMode(
            presenter = this,
            scope = scope,
            state = state,
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            effectiveDevices = effectiveDevices,
            personaAnomalies = personaAnomalies,
            onSetMode = { nextMode -> updateScreenMode(screen.enrollOnly, state, nextMode) },
            onUpdateName = { name ->
                updateSyncedDeviceName(name)
                state.activeHostSession?.updateLocalDeviceName(name)
            },
            onRevoke = { deviceId ->
                launchRevokeDevice(
                    scope = scope,
                    identityStore = identityStore,
                    deviceRegistryStore = deviceRegistryStore,
                    state = state,
                    effectiveDevices = effectiveDevices,
                    currentDeviceName = currentDeviceName,
                    deviceId = deviceId,
                )
            },
            onAcknowledgeAnomaly = { anomalyId ->
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    identityStore.acknowledgePersonaAnomaly(anomalyId)
                }
            },
        )
    }

    @Composable
    @Suppress("CyclomaticComplexMethod")
    private fun rememberSyncedDeviceName(
        enrolledDevices: List<EnrolledDeviceState>,
        isEnrollCompleted: Boolean,
    ): Pair<String, (String) -> Unit> {
        val scope = rememberStableCoroutineScope()
        val deviceProfileSlice =
            remember(settingsStore) {
                settingsStore?.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
            }
        val deviceProfile = deviceProfileSlice?.state?.collectAsRetainedState()?.value
        val registryDeviceName = enrolledDevices.firstOrNull { it.isCurrentDevice }?.deviceName
        var localDeviceName by retain {
            mutableStateOf(
                if (screen.enrollOnly) {
                    deviceProfile?.deviceName?.takeIf { it.isNotBlank() }
                        ?: registryDeviceName?.takeIf {
                            it.isNotBlank() && it != "Lava Device"
                        }
                        ?: defaultDeviceName()
                } else {
                    registryDeviceName ?: "Lava Device"
                },
            )
        }

        LaunchedEffect(registryDeviceName, isEnrollCompleted) {
            if (
                screen.enrollOnly &&
                    isEnrollCompleted &&
                    !registryDeviceName.isNullOrBlank() &&
                    registryDeviceName != "Lava Device"
            ) {
                localDeviceName = registryDeviceName
            }
        }

        val current =
            if (screen.enrollOnly) localDeviceName else (registryDeviceName ?: "Lava Device")
        val updater: (String) -> Unit = { newName ->
            localDeviceName = newName
            if (!screen.enrollOnly || isEnrollCompleted) {
                scope.launch {
                    deviceRegistryStore.updateCurrentDeviceName(newName)
                    deviceProfileSlice?.set(DeviceProfileSettings(deviceName = newName))
                }
            }
        }
        return current to updater
    }

    internal class HostEnrollHolder {
        var selectedTab by mutableStateOf(DevicePairingScreen.Tab.QR_CODE)
        var totalTtlSeconds by mutableStateOf(180)
        var remainingSeconds by mutableStateOf(180)
        var isPairingSuccessful by mutableStateOf(false)
        var errorMessage by mutableStateOf<String?>(null)
        var pairingPayload by mutableStateOf<PairingPayloadState?>(null)
        var hostSasOverride by mutableStateOf<String?>(null)
        var refreshTrigger by mutableStateOf(0L)
    }

    @Composable
    internal fun presentHostEnroll(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
        onSessionChanged: (DevicePairingSession?) -> Unit,
        onEnrollCompleted: () -> Unit,
    ): DevicePairingScreen.State.HostEnroll {
        val state = retain { HostEnrollHolder() }

        HostEnrollEffects(
            refreshTrigger = state.refreshTrigger,
            totalTtlSeconds = state.totalTtlSeconds,
            pairingPayload = state.pairingPayload,
            isPairingSuccessful = state.isPairingSuccessful,
            currentDeviceName = currentDeviceName,
            getRemainingSeconds = { state.remainingSeconds },
            setRemainingSeconds = { state.remainingSeconds = it },
            setPairingPayload = {
                state.pairingPayload = it
                state.hostSasOverride = null
            },
            setHostSasOverride = { state.hostSasOverride = it },
            setPairingSuccessful = {
                state.isPairingSuccessful = it
                if (it) onEnrollCompleted()
            },
            setErrorMessage = { state.errorMessage = it },
            onSessionChanged = onSessionChanged,
        )

        val countdownProgress =
            if (state.totalTtlSeconds > 0) {
                state.remainingSeconds.toFloat() / state.totalTtlSeconds.toFloat()
            } else {
                0f
            }

        return DevicePairingScreen.State.HostEnroll(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            enrollOnly = screen.enrollOnly,
            showModeHeader = screen.showModeHeader,
            selectedTab = state.selectedTab,
            pairingPayload = state.pairingPayload,
            remainingSeconds = state.remainingSeconds,
            totalTtlSeconds = state.totalTtlSeconds,
            countdownProgress = countdownProgress,
            isExpired = state.remainingSeconds <= 0,
            sasCode = state.hostSasOverride ?: state.pairingPayload?.sasCode.orEmpty(),
            targetDeviceFingerprint = state.pairingPayload?.deviceFingerprint,
            isPairingSuccessful = state.isPairingSuccessful,
            errorMessage = state.errorMessage,
            eventSink = { event ->
                handleHostEnrollEvent(
                    event = event,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                    setSelectedTab = { state.selectedTab = it },
                    setTotalTtlSeconds = { state.totalTtlSeconds = it },
                    setRemainingSeconds = { state.remainingSeconds = it },
                    incrementRefreshTrigger = { state.refreshTrigger++ },
                )
            },
        )
    }

    @Composable
    private fun HostEnrollEffects(
        refreshTrigger: Long,
        totalTtlSeconds: Int,
        pairingPayload: PairingPayloadState?,
        isPairingSuccessful: Boolean,
        currentDeviceName: String,
        getRemainingSeconds: () -> Int,
        setRemainingSeconds: (Int) -> Unit,
        setPairingPayload: (PairingPayloadState?) -> Unit,
        setHostSasOverride: (String?) -> Unit,
        setPairingSuccessful: (Boolean) -> Unit,
        setErrorMessage: (String?) -> Unit,
        onSessionChanged: (DevicePairingSession?) -> Unit,
    ) {
        LaunchedEffect(refreshTrigger) {
            setErrorMessage(null)
            setPairingSuccessful(false)
            val payload = devicePairingCoordinator.generatePairingPayload(totalTtlSeconds.toLong())
            setPairingPayload(payload)
            setRemainingSeconds(totalTtlSeconds)
        }

        LaunchedEffect(pairingPayload, isPairingSuccessful) {
            if (pairingPayload == null || isPairingSuccessful) return@LaunchedEffect
            while (isActive && getRemainingSeconds() > 0) {
                delay(1000)
                val current = getRemainingSeconds()
                if (current > 0) setRemainingSeconds(current - 1)
            }
        }

        val latestDeviceName by rememberUpdatedState(currentDeviceName)

        LaunchedEffect(pairingPayload) {
            val payload = pairingPayload ?: return@LaunchedEffect
            val session =
                devicePairingCoordinator.startPairingHostSession(payload, latestDeviceName)
            onSessionChanged(session)
            try {
                session.state.collect { sessionState ->
                    when (sessionState) {
                        is DevicePairingState.WaitingForConfirmation ->
                            setHostSasOverride(sessionState.sasCode)
                        is DevicePairingState.Completed -> {
                            setPairingSuccessful(true)
                            setErrorMessage(null)
                            if (screen.enrollOnly) {
                                completeEnrollOnly(latestDeviceName)
                            }
                        }
                        is DevicePairingState.Failed -> setErrorMessage(sessionState.message)
                        else -> {}
                    }
                }
            } finally {
                onSessionChanged(null)
                session.close()
            }
        }
    }

    private suspend fun completeEnrollOnly(currentDeviceName: String) {
        deviceRegistryStore.updateCurrentDeviceName(currentDeviceName)
        settingsStore
            ?.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
            ?.set(DeviceProfileSettings(deviceName = currentDeviceName))
        onStartCore()
        navigator?.resetRoot(WorkbenchScreen(showUsageTourPrompt = true))
    }

    private fun handleHostEnrollEvent(
        event: DevicePairingScreen.Event,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
        setSelectedTab: (DevicePairingScreen.Tab) -> Unit,
        setTotalTtlSeconds: (Int) -> Unit,
        setRemainingSeconds: (Int) -> Unit,
        incrementRefreshTrigger: () -> Unit,
    ) {
        when (event) {
            is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                onUpdateCurrentDeviceName(event.name)
            is DevicePairingScreen.Event.SetMode -> {
                if (event.mode == DevicePairingScreen.Mode.HOST_ENROLL) {
                    setSelectedTab(DevicePairingScreen.Tab.QR_CODE)
                }
                onSetMode(event.mode)
            }
            is DevicePairingScreen.Event.SelectTab -> setSelectedTab(event.tab)
            is DevicePairingScreen.Event.StartHostEnrollment -> {
                setTotalTtlSeconds(event.ttlSeconds.toInt())
                setRemainingSeconds(event.ttlSeconds.toInt())
                incrementRefreshTrigger()
            }
            is DevicePairingScreen.Event.TickTimer ->
                setRemainingSeconds(event.remainingSeconds.coerceAtLeast(0))
            is DevicePairingScreen.Event.RefreshPairingPayload,
            is DevicePairingScreen.Event.CancelPairing -> incrementRefreshTrigger()
            is DevicePairingScreen.Event.Back -> if (screen.enrollOnly) navigator?.pop()
            is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
            else -> {}
        }
    }

    internal class ScannerAuthorizeHolder {
        var selectedTab by mutableStateOf(DevicePairingScreen.Tab.CAMERA_SCANNER)
        var scannedPayload by mutableStateOf<PairingPayloadState?>(null)
        var targetDeviceFingerprint by mutableStateOf<String?>(null)
        var targetDeviceName by mutableStateOf<String?>(null)
        var deviceNameInput by mutableStateOf("New Secondary Device")
        var sasCode by mutableStateOf("")
        var sasInput by mutableStateOf("")
        var isSasValid by mutableStateOf(false)
        var isTorchEnabled by mutableStateOf(false)
        var isAuthorizing by mutableStateOf(false)
        var isPairingSuccessful by mutableStateOf(false)
        var errorMessage by mutableStateOf<String?>(null)
        var pendingConfirmDeviceName by mutableStateOf<String?>(null)
        var session: io.github.ptitjes.lava.core.identity.DevicePairingSession? = null
    }

    @Composable
    internal fun presentScannerAuthorize(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        scope: CoroutineScope,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
        onAuthorizationCompleted: () -> Unit,
    ): DevicePairingScreen.State.ScannerAuthorize {
        val state = retain { ScannerAuthorizeHolder() }

        ScannerAuthorizeEffects(state, onAuthorizationCompleted)

        return DevicePairingScreen.State.ScannerAuthorize(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            enrollOnly = screen.enrollOnly,
            showModeHeader = screen.showModeHeader,
            selectedTab = state.selectedTab,
            scannedPayload = state.scannedPayload,
            targetDeviceFingerprint =
                state.targetDeviceFingerprint ?: state.scannedPayload?.deviceFingerprint,
            targetDeviceName = state.targetDeviceName,
            deviceNameInput = state.deviceNameInput,
            sasCode = state.sasCode,
            sasInput = state.sasInput,
            isSasValid = state.isSasValid,
            isTorchEnabled = state.isTorchEnabled,
            isAuthorizing = state.isAuthorizing,
            isPairingSuccessful = state.isPairingSuccessful,
            errorMessage = state.errorMessage,
            eventSink = { event ->
                handleScannerAuthorizeEvent(
                    event = event,
                    scope = scope,
                    state = state,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                )
            },
        )
    }

    @Composable
    private fun ScannerAuthorizeEffects(
        state: ScannerAuthorizeHolder,
        onAuthorizationCompleted: () -> Unit,
    ) {
        LaunchedEffect(state.scannedPayload) {
            val payload = state.scannedPayload ?: return@LaunchedEffect
            state.sasCode = ""
            val session = devicePairingCoordinator.createPairingJoinerSession(payload)
            state.session = session
            state.pendingConfirmDeviceName?.let {
                session.confirmDelegation(it, state.sasCode.ifBlank { null })
            }
            try {
                session.state.collect { sessionState ->
                    handleJoinerSessionState(sessionState, state)
                    if (sessionState is DevicePairingState.Completed) {
                        onAuthorizationCompleted()
                    }
                }
            } finally {
                state.session = null
                session.close()
            }
        }

        LaunchedEffect(state.scannedPayload, state.pendingConfirmDeviceName) {
            val pendingName = state.pendingConfirmDeviceName ?: return@LaunchedEffect
            state.session?.confirmDelegation(pendingName, state.sasCode.ifBlank { null })
        }
    }

    @Composable
    internal fun presentDeviceManagement(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        enrolledDevices: List<EnrolledDeviceState>,
        revocationFeedback: DevicePairingScreen.RevocationFeedback?,
        personaAnomalies: List<PersonaAnomalyBannerItem>,
        errorMessage: String?,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
        onAcknowledgeAnomaly: (String) -> Unit,
    ): DevicePairingScreen.State.DeviceManagement {
        return DevicePairingScreen.State.DeviceManagement(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            enrolledDevices = enrolledDevices,
            revocationFeedback = revocationFeedback,
            personaAnomalies = personaAnomalies,
            errorMessage = errorMessage,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                        onUpdateCurrentDeviceName(event.name)
                    is DevicePairingScreen.Event.SetMode -> onSetMode(event.mode)
                    is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
                    is DevicePairingScreen.Event.AcknowledgeAnomaly ->
                        onAcknowledgeAnomaly(event.anomalyId)
                    is DevicePairingScreen.Event.CancelPairing ->
                        onSetMode(DevicePairingScreen.Mode.HOST_ENROLL)
                    else -> {}
                }
            },
        )
    }

    private fun handleJoinerSessionState(
        sessionState: DevicePairingState,
        state: ScannerAuthorizeHolder,
    ) {
        when (sessionState) {
            is DevicePairingState.WaitingForConfirmation -> {
                state.sasCode = sessionState.sasCode
                state.targetDeviceFingerprint = sessionState.deviceFingerprint
                state.targetDeviceName = sessionState.deviceName
                if (state.sasInput.isNotBlank()) {
                    state.isSasValid =
                        state.sasInput.trim().equals(sessionState.sasCode.trim(), ignoreCase = true)
                }
                val isDefaultInput =
                    state.deviceNameInput.isBlank() ||
                        state.deviceNameInput == "New Secondary Device"
                if (isDefaultInput && state.pendingConfirmDeviceName == null) {
                    state.deviceNameInput = sessionState.deviceName
                }
            }
            is DevicePairingState.Delegating -> state.isAuthorizing = true
            is DevicePairingState.Completed -> {
                state.isAuthorizing = false
                state.isPairingSuccessful = true
                state.errorMessage = null
            }
            is DevicePairingState.Failed -> {
                state.isAuthorizing = false
                state.errorMessage = sessionState.message
            }
            is DevicePairingState.Cancelled -> {
                state.isAuthorizing = false
            }
            else -> {}
        }
    }

    private fun handleScannerAuthorizeEvent(
        event: DevicePairingScreen.Event,
        scope: CoroutineScope,
        state: ScannerAuthorizeHolder,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
    ) {
        when (event) {
            is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                onUpdateCurrentDeviceName(event.name)
            is DevicePairingScreen.Event.SetMode -> {
                if (event.mode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                    state.selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER
                }
                onSetMode(event.mode)
            }
            is DevicePairingScreen.Event.SelectTab -> state.selectedTab = event.tab
            is DevicePairingScreen.Event.ScanQrPayload -> handleScanQrPayload(event.uri, state)
            is DevicePairingScreen.Event.UpdateSasInput -> handleUpdateSasInput(event.code, state)
            is DevicePairingScreen.Event.SetDeviceNameInput -> state.deviceNameInput = event.name
            is DevicePairingScreen.Event.ConfirmAuthorization ->
                handleConfirmAuthorization(event.deviceName, scope, state)
            is DevicePairingScreen.Event.RejectSasMismatch -> handleRejectSasMismatch(scope, state)
            is DevicePairingScreen.Event.ToggleTorch -> state.isTorchEnabled = !state.isTorchEnabled
            is DevicePairingScreen.Event.CancelPairing -> {
                state.scannedPayload = null
                state.pendingConfirmDeviceName = null
                onSetMode(DevicePairingScreen.Mode.HOST_ENROLL)
            }
            is DevicePairingScreen.Event.Back -> if (screen.enrollOnly) navigator?.pop()
            is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
            else -> {}
        }
    }
}

@Composable
private fun RefreshPersonaDevicesEffect(
    state: DevicePairingPresenter.PairingScreenHolder,
    identityStore: IdentityStore,
    localUser: UserIdentityState?,
    enrolledDevices: List<EnrolledDeviceState>,
    personaGraph: us.tractat.kuilt.identity.PersonaGraph?,
    currentDeviceName: String,
) {
    LaunchedEffect(
        state.mode,
        localUser,
        enrolledDevices,
        personaGraph,
        state.deviceManagementRefresh,
    ) {
        if (state.mode == DevicePairingScreen.Mode.DEVICE_MANAGEMENT) {
            state.personaDevices =
                loadPersonaDevices(identityStore, enrolledDevices, currentDeviceName)
        }
    }
}

@Composable
private fun rememberPersonaAnomalies(
    identityStore: IdentityStore,
): List<PersonaAnomalyBannerItem> {
    val rawAnomalies by identityStore.personaAnomalies.collectAsRetainedState(emptyList())
    return remember(rawAnomalies) {
        rawAnomalies.map { record ->
            PersonaAnomalyBannerItem(
                id = record.id,
                kind = record.kind,
                deviceDidKey = record.deviceDidKey,
                proposerDidKey = record.proposerDidKey,
                statementHashHex = record.statementHashHex,
                secondStatementHashHex = record.secondStatementHashHex,
                detectedAtMillis = record.detectedAtMillis,
            )
        }
    }
}

@Composable
private fun presentActiveMode(
    presenter: DevicePairingPresenter,
    scope: CoroutineScope,
    state: DevicePairingPresenter.PairingScreenHolder,
    currentDeviceName: String,
    localUser: UserIdentityState?,
    effectiveDevices: List<EnrolledDeviceState>,
    personaAnomalies: List<PersonaAnomalyBannerItem>,
    onSetMode: (DevicePairingScreen.Mode) -> Unit,
    onUpdateName: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onAcknowledgeAnomaly: (String) -> Unit,
): DevicePairingScreen.State =
    when (state.mode) {
        DevicePairingScreen.Mode.HOST_ENROLL ->
            presenter.presentHostEnroll(
                currentDeviceName,
                localUser,
                onSetMode,
                onUpdateName,
                onRevoke,
                { state.activeHostSession = it },
                { state.isEnrollCompleted = true },
            )
        DevicePairingScreen.Mode.SCANNER_AUTHORIZE ->
            presenter.presentScannerAuthorize(
                currentDeviceName,
                localUser,
                scope,
                onSetMode,
                onUpdateName,
                onRevoke,
                { state.deviceManagementRefresh++ },
            )
        DevicePairingScreen.Mode.DEVICE_MANAGEMENT ->
            presenter.presentDeviceManagement(
                currentDeviceName,
                localUser,
                effectiveDevices,
                state.revocationFeedback,
                personaAnomalies,
                state.managementErrorMessage,
                onSetMode,
                onUpdateName,
                onRevoke,
                onAcknowledgeAnomaly,
            )
    }

private fun handleScanQrPayload(
    rawUri: String,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    val payload = LavaRendezvous.parsePairingUri(rawUri.trim())
    if (payload != null) {
        state.pendingConfirmDeviceName = null
        state.targetDeviceName = null
        state.sasCode = ""
        state.isAuthorizing = false
        state.isPairingSuccessful = false
        state.scannedPayload = payload
        state.isSasValid = true
        state.targetDeviceFingerprint = payload.deviceFingerprint
        state.errorMessage = null
    } else {
        state.errorMessage = "Invalid pairing QR code format"
    }
}

private fun handleUpdateSasInput(
    code: String,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    state.sasInput = code
    state.scannedPayload?.let { currentPayload ->
        val expectedSas = state.sasCode.ifBlank { currentPayload.sasCode }
        state.isSasValid = code.trim().equals(expectedSas.trim(), ignoreCase = true)
    }
}

private fun handleRejectSasMismatch(
    scope: CoroutineScope,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) { state.session?.rejectSasMismatch() }
    state.scannedPayload = null
    state.sasCode = ""
    state.pendingConfirmDeviceName = null
    state.isAuthorizing = false
    state.errorMessage = "SAS verification rejected by user"
}

private fun handleConfirmAuthorization(
    eventDeviceName: String,
    scope: CoroutineScope,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    val name =
        eventDeviceName
            .ifBlank { state.targetDeviceName?.ifBlank { null } ?: state.deviceNameInput }
            .takeIf {
                it.isNotBlank() && (state.targetDeviceName != null || it != "New Secondary Device")
            }
    state.pendingConfirmDeviceName = name
    state.isAuthorizing = true
    state.errorMessage = null
    val verifiedSas = state.sasCode.ifBlank { null }
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        state.session?.confirmDelegation(name, verifiedSas)
    }
}

private fun updateScreenMode(
    enrollOnly: Boolean,
    state: DevicePairingPresenter.PairingScreenHolder,
    nextMode: DevicePairingScreen.Mode,
) {
    if (!enrollOnly) {
        state.mode = nextMode
        if (nextMode == DevicePairingScreen.Mode.DEVICE_MANAGEMENT) {
            state.deviceManagementRefresh++
        }
    }
}

private fun launchRevokeDevice(
    scope: CoroutineScope,
    identityStore: IdentityStore,
    deviceRegistryStore: DeviceRegistryStore,
    state: DevicePairingPresenter.PairingScreenHolder,
    effectiveDevices: List<EnrolledDeviceState>,
    currentDeviceName: String,
    deviceId: String,
) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        revokeDeviceAndRefresh(
            identityStore = identityStore,
            deviceRegistryStore = deviceRegistryStore,
            state = state,
            effectiveDevices = effectiveDevices,
            currentDeviceName = currentDeviceName,
            deviceId = deviceId,
        )
    }
}

private suspend fun revokeDeviceAndRefresh(
    identityStore: IdentityStore,
    deviceRegistryStore: DeviceRegistryStore,
    state: DevicePairingPresenter.PairingScreenHolder,
    effectiveDevices: List<EnrolledDeviceState>,
    currentDeviceName: String,
    deviceId: String,
) {
    state.managementErrorMessage = null
    val targetName =
        effectiveDevices.find { it.deviceId == deviceId || it.deviceDidKey == deviceId }?.deviceName
            ?: deviceId
    val outcomeResult = runSuspendCatching { identityStore.revokeDeviceWithOutcome(deviceId) }
    val result = outcomeResult.getOrElse {
        val fallbackOk = runSuspendCatching {
            identityStore.revokeDevice(deviceId)
        }
            .getOrDefault(false)
        if (fallbackOk) {
            DeviceRevocationResult.Revoked(deviceId, emptyList())
        } else {
            DeviceRevocationResult.Refused("Device revocation failed")
        }
    }
    when (result) {
        is DeviceRevocationResult.Revoked -> {
            state.revocationFeedback =
                DevicePairingScreen.RevocationFeedback(
                    revokedDeviceDidKey = result.deviceDidKey,
                    revokedDeviceName = targetName,
                    hostsToTell = result.hostsToTell,
                )
            runSuspendCatching { deviceRegistryStore.loadDevices() }
            val refreshedRegistry = deviceRegistryStore.enrolledDevices.value
            state.personaDevices =
                loadPersonaDevices(identityStore, refreshedRegistry, currentDeviceName)
            state.deviceManagementRefresh++
        }
        is DeviceRevocationResult.Refused -> state.managementErrorMessage = result.reason
    }
}

private suspend fun loadPersonaDevices(
    identityStore: IdentityStore,
    registryDevices: List<EnrolledDeviceState>,
    currentDeviceName: String,
): List<EnrolledDeviceState>? {
    val persisted = runSuspendCatching { identityStore.hasPersistedIdentity() }.getOrDefault(false)
    if (!persisted) return null
    val persona =
        runSuspendCatching { identityStore.getActivePersonaOrNull() }.getOrNull() ?: return null
    val graph =
        runSuspendCatching { identityStore.getPersonaStore().graph(persona.id) }.getOrNull()
            ?: return null
    val announcements = runSuspendCatching {
        identityStore.getDeviceSealAnnouncements()
    }
        .getOrDefault(emptyMap())
    val byDid = registryDevices.associateBy { it.deviceDidKey }
    return graph.validKeys.keys
        .map { validKey ->
            val didStr = validKey.value
            val ann = announcements[didStr] ?: byDid[didStr]?.sealAnnouncement
            val reg = byDid[didStr]
            val isCurrent = validKey == persona.key.id
            val friendlyName =
                ann?.friendlyName?.takeIf { it.isNotBlank() }
                    ?: reg?.deviceName?.takeIf { it.isNotBlank() }
                    ?: if (isCurrent) currentDeviceName else "Device ${didStr.takeLast(6)}"
            EnrolledDeviceState(
                deviceId = didStr,
                deviceName = friendlyName,
                deviceDidKey = didStr,
                deviceSigningPublicKeyHex = reg?.deviceSigningPublicKeyHex ?: didStr,
                deviceEncryptionPublicKeyHex =
                    ann?.payload?.sealPublicKeyHex ?: reg?.deviceEncryptionPublicKeyHex ?: "",
                enrolledAt = reg?.enrolledAt ?: 0L,
                isRevoked = false,
                isCurrentDevice = isCurrent,
                sealAnnouncement = ann,
            )
        }
        .sortedWith(
            compareByDescending<EnrolledDeviceState> { it.isCurrentDevice }
                .thenBy { it.enrolledAt }
                .thenBy { it.deviceName },
        )
}
