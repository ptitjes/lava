package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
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

    @Composable
    override fun present(): DevicePairingScreen.State {
        val scope = rememberStableCoroutineScope()
        var mode by retain { mutableStateOf(screen.initialMode) }

        val localUser by identityStore.identityState.collectAsRetainedState(null)
        val enrolledDevices by
            deviceRegistryStore.enrolledDevices.collectAsRetainedState(emptyList())
        val currentDeviceName =
            rememberSyncedDeviceName(
                enrolledDevices = enrolledDevices,
            )
        val onSetMode: (DevicePairingScreen.Mode) -> Unit = {
            if (!screen.enrollOnly) {
                mode = it
            }
        }
        val onUpdateCurrentDeviceName: (String) -> Unit = { name ->
            scope.launch {
                deviceRegistryStore.updateCurrentDeviceName(name)
                settingsStore
                    ?.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
                    ?.set(DeviceProfileSettings(deviceName = name))
            }
        }
        val onRevokeDevice: (String) -> Unit = { deviceId ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                deviceRegistryStore.revokeDevice(deviceId)
            }
        }

        return when (mode) {
            DevicePairingScreen.Mode.HOST_ENROLL ->
                presentHostEnroll(
                    currentDeviceName = currentDeviceName,
                    localUser = localUser,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                )
            DevicePairingScreen.Mode.SCANNER_AUTHORIZE ->
                presentScannerAuthorize(
                    currentDeviceName = currentDeviceName,
                    localUser = localUser,
                    scope = scope,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                )
            DevicePairingScreen.Mode.DEVICE_MANAGEMENT ->
                presentDeviceManagement(
                    currentDeviceName = currentDeviceName,
                    localUser = localUser,
                    enrolledDevices = enrolledDevices,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                )
        }
    }

    @Composable
    @Suppress("CyclomaticComplexMethod")
    private fun rememberSyncedDeviceName(
        enrolledDevices: List<EnrolledDeviceState>,
    ): String {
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
                            it.isNotBlank() && it != "Lava Device" && it != "Primary Workstation"
                        }
                        ?: defaultDeviceName()
                } else {
                    registryDeviceName ?: "Lava Device"
                },
            )
        }

        LaunchedEffect(screen.enrollOnly) {
            if (screen.enrollOnly) {
                val initialName = localDeviceName
                deviceRegistryStore.updateCurrentDeviceName(initialName)
                if (deviceProfile?.deviceName.isNullOrBlank()) {
                    deviceProfileSlice?.set(DeviceProfileSettings(deviceName = initialName))
                }
            }
        }

        LaunchedEffect(registryDeviceName) {
            if (
                screen.enrollOnly &&
                    !registryDeviceName.isNullOrBlank() &&
                    registryDeviceName != "Lava Device" &&
                    registryDeviceName != "Primary Workstation"
            ) {
                localDeviceName = registryDeviceName
            }
        }

        return if (screen.enrollOnly) localDeviceName else (registryDeviceName ?: "Lava Device")
    }

    @Composable
    private fun presentHostEnroll(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
    ): DevicePairingScreen.State.HostEnroll {
        var selectedTab by retain { mutableStateOf(DevicePairingScreen.Tab.QR_CODE) }
        var totalTtlSeconds by retain { mutableStateOf(180) }
        var remainingSeconds by retain { mutableStateOf(180) }
        var isPairingSuccessful by retain { mutableStateOf(false) }
        var errorMessage by retain { mutableStateOf<String?>(null) }
        var pairingPayload by retain { mutableStateOf<PairingPayloadState?>(null) }
        var refreshTrigger by retain { mutableStateOf(0L) }

        HostEnrollEffects(
            refreshTrigger = refreshTrigger,
            totalTtlSeconds = totalTtlSeconds,
            pairingPayload = pairingPayload,
            isPairingSuccessful = isPairingSuccessful,
            currentDeviceName = currentDeviceName,
            getRemainingSeconds = { remainingSeconds },
            setRemainingSeconds = { remainingSeconds = it },
            setPairingPayload = { pairingPayload = it },
            setPairingSuccessful = { isPairingSuccessful = it },
            setErrorMessage = { errorMessage = it },
        )

        val countdownProgress =
            if (totalTtlSeconds > 0) remainingSeconds.toFloat() / totalTtlSeconds.toFloat() else 0f

        return DevicePairingScreen.State.HostEnroll(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            enrollOnly = screen.enrollOnly,
            selectedTab = selectedTab,
            pairingPayload = pairingPayload,
            remainingSeconds = remainingSeconds,
            totalTtlSeconds = totalTtlSeconds,
            countdownProgress = countdownProgress,
            isExpired = remainingSeconds <= 0,
            sasCode = pairingPayload?.sasCode.orEmpty(),
            targetDeviceFingerprint = pairingPayload?.deviceFingerprint,
            isPairingSuccessful = isPairingSuccessful,
            errorMessage = errorMessage,
            eventSink = { event ->
                handleHostEnrollEvent(
                    event = event,
                    onSetMode = onSetMode,
                    onUpdateCurrentDeviceName = onUpdateCurrentDeviceName,
                    onRevokeDevice = onRevokeDevice,
                    setSelectedTab = { selectedTab = it },
                    setTotalTtlSeconds = { totalTtlSeconds = it },
                    setRemainingSeconds = { remainingSeconds = it },
                    incrementRefreshTrigger = { refreshTrigger++ },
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
        setPairingSuccessful: (Boolean) -> Unit,
        setErrorMessage: (String?) -> Unit,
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

        LaunchedEffect(pairingPayload) {
            val payload = pairingPayload ?: return@LaunchedEffect
            val session = devicePairingCoordinator.startPairingHostSession(payload)
            try {
                session.state.collect { sessionState ->
                    when (sessionState) {
                        is DevicePairingState.Completed -> {
                            setPairingSuccessful(true)
                            setErrorMessage(null)
                            if (screen.enrollOnly) {
                                completeEnrollOnly(currentDeviceName)
                            }
                        }
                        is DevicePairingState.Failed -> setErrorMessage(sessionState.message)
                        else -> {}
                    }
                }
            } finally {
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
    private fun presentScannerAuthorize(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        scope: CoroutineScope,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
    ): DevicePairingScreen.State.ScannerAuthorize {
        val state = retain { ScannerAuthorizeHolder() }

        ScannerAuthorizeEffects(state)

        return DevicePairingScreen.State.ScannerAuthorize(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            selectedTab = state.selectedTab,
            scannedPayload = state.scannedPayload,
            targetDeviceFingerprint =
                state.targetDeviceFingerprint ?: state.scannedPayload?.deviceFingerprint,
            targetDeviceName = state.targetDeviceName,
            deviceNameInput = state.deviceNameInput,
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
    private fun ScannerAuthorizeEffects(state: ScannerAuthorizeHolder) {
        LaunchedEffect(state.scannedPayload) {
            val payload = state.scannedPayload ?: return@LaunchedEffect
            val session = devicePairingCoordinator.createPairingJoinerSession(payload)
            state.session = session
            state.pendingConfirmDeviceName?.let { session.confirmDelegation(it) }
            try {
                session.state.collect { sessionState ->
                    handleJoinerSessionState(sessionState, state)
                }
            } finally {
                state.session = null
                session.close()
            }
        }

        LaunchedEffect(state.scannedPayload, state.pendingConfirmDeviceName) {
            val pendingName = state.pendingConfirmDeviceName ?: return@LaunchedEffect
            state.session?.confirmDelegation(pendingName)
        }
    }

    @Composable
    private fun presentDeviceManagement(
        currentDeviceName: String,
        localUser: UserIdentityState?,
        enrolledDevices: List<EnrolledDeviceState>,
        onSetMode: (DevicePairingScreen.Mode) -> Unit,
        onUpdateCurrentDeviceName: (String) -> Unit,
        onRevokeDevice: (String) -> Unit,
    ): DevicePairingScreen.State.DeviceManagement {
        return DevicePairingScreen.State.DeviceManagement(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            enrolledDevices = enrolledDevices,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                        onUpdateCurrentDeviceName(event.name)
                    is DevicePairingScreen.Event.SetMode -> onSetMode(event.mode)
                    is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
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
                state.targetDeviceFingerprint = sessionState.deviceFingerprint
                state.targetDeviceName = sessionState.deviceName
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
            is DevicePairingScreen.Event.UpdateSasInput -> {
                state.sasInput = event.code
                state.scannedPayload?.let { currentPayload ->
                    state.isSasValid =
                        event.code.trim().equals(currentPayload.sasCode.trim(), ignoreCase = true)
                }
            }
            is DevicePairingScreen.Event.SetDeviceNameInput -> state.deviceNameInput = event.name
            is DevicePairingScreen.Event.ConfirmAuthorization ->
                handleConfirmAuthorization(event.deviceName, scope, state)
            is DevicePairingScreen.Event.ToggleTorch -> state.isTorchEnabled = !state.isTorchEnabled
            is DevicePairingScreen.Event.CancelPairing -> {
                state.scannedPayload = null
                state.pendingConfirmDeviceName = null
                onSetMode(DevicePairingScreen.Mode.HOST_ENROLL)
            }
            is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
            else -> {}
        }
    }
}

private fun handleScanQrPayload(
    rawUri: String,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    val payload = LavaRendezvous.parsePairingUri(rawUri.trim())
    if (payload != null) {
        state.pendingConfirmDeviceName = null
        state.scannedPayload = payload
        state.isSasValid = true
        state.targetDeviceFingerprint = payload.deviceFingerprint
        state.errorMessage = null
    } else {
        state.errorMessage = "Invalid pairing QR code format"
    }
}

private fun handleConfirmAuthorization(
    eventDeviceName: String,
    scope: CoroutineScope,
    state: DevicePairingPresenter.ScannerAuthorizeHolder,
) {
    val name =
        eventDeviceName
            .ifBlank { state.targetDeviceName?.ifBlank { null } ?: state.deviceNameInput }
            .takeIf { it.isNotBlank() }
    state.pendingConfirmDeviceName = name
    scope.launch(start = CoroutineStart.UNDISPATCHED) { state.session?.confirmDelegation(name) }
}
