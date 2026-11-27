package io.github.ptitjes.lava.ui.screens.pairing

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
import io.github.ptitjes.lava.core.di.CoreGraph
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.settings.set
import io.github.ptitjes.lava.ui.screens.onboarding.defaultDeviceName
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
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
                        ?: registryDeviceName?.takeIf { it.isNotBlank() && it != "Lava Device" }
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
                    registryDeviceName != "Lava Device"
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

        // Declarative host payload generation
        LaunchedEffect(refreshTrigger) {
            errorMessage = null
            isPairingSuccessful = false
            val payload = devicePairingCoordinator.generatePairingPayload(totalTtlSeconds.toLong())
            pairingPayload = payload
            remainingSeconds = totalTtlSeconds
        }

        // Keyed countdown timer: runs while payload is active and not successful
        LaunchedEffect(pairingPayload, isPairingSuccessful) {
            val payload = pairingPayload ?: return@LaunchedEffect
            if (isPairingSuccessful) return@LaunchedEffect
            while (isActive && remainingSeconds > 0) {
                delay(1000)
                if (remainingSeconds > 0) {
                    remainingSeconds--
                }
            }
        }

        // Keyed host pairing session: manages session lifetime declaratively
        LaunchedEffect(pairingPayload) {
            val payload = pairingPayload ?: return@LaunchedEffect
            val session = devicePairingCoordinator.startPairingHostSession(payload)
            try {
                session.state.collect { sessionState ->
                    when (sessionState) {
                        is DevicePairingState.Completed -> {
                            isPairingSuccessful = true
                            errorMessage = null
                            if (screen.enrollOnly) {
                                deviceRegistryStore.updateCurrentDeviceName(currentDeviceName)
                                settingsStore
                                    ?.slice(DeviceProfileSettings.Key, SettingsScope.CurrentDevice)
                                    ?.set(DeviceProfileSettings(deviceName = currentDeviceName))
                                onStartCore()
                                navigator?.resetRoot(WorkbenchScreen(showUsageTourPrompt = true))
                            }
                        }
                        is DevicePairingState.Failed -> {
                            errorMessage = sessionState.message
                        }
                        else -> {}
                    }
                }
            } finally {
                session.close()
            }
        }

        val countdownProgress =
            if (totalTtlSeconds > 0) remainingSeconds.toFloat() / totalTtlSeconds.toFloat() else 0f
        val isExpired = remainingSeconds <= 0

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
            isExpired = isExpired,
            sasCode = pairingPayload?.sasCode.orEmpty(),
            targetDeviceFingerprint = pairingPayload?.deviceFingerprint,
            isPairingSuccessful = isPairingSuccessful,
            errorMessage = errorMessage,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                        onUpdateCurrentDeviceName(event.name)
                    is DevicePairingScreen.Event.SetMode -> {
                        if (event.mode == DevicePairingScreen.Mode.HOST_ENROLL) {
                            selectedTab = DevicePairingScreen.Tab.QR_CODE
                        }
                        onSetMode(event.mode)
                    }
                    is DevicePairingScreen.Event.SelectTab -> selectedTab = event.tab
                    is DevicePairingScreen.Event.StartHostEnrollment -> {
                        totalTtlSeconds = event.ttlSeconds.toInt()
                        remainingSeconds = event.ttlSeconds.toInt()
                        refreshTrigger++
                    }
                    is DevicePairingScreen.Event.TickTimer ->
                        remainingSeconds = event.remainingSeconds.coerceAtLeast(0)
                    is DevicePairingScreen.Event.RefreshPairingPayload -> refreshTrigger++
                    is DevicePairingScreen.Event.CancelPairing -> refreshTrigger++
                    is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
                    else -> {}
                }
            },
        )
    }

    private class SessionHolder {
        var session: io.github.ptitjes.lava.core.repository.DevicePairingSession? = null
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
        var selectedTab by retain { mutableStateOf(DevicePairingScreen.Tab.CAMERA_SCANNER) }
        var scannedPayload by retain { mutableStateOf<PairingPayloadState?>(null) }
        var targetDeviceFingerprint by retain { mutableStateOf<String?>(null) }
        var targetDeviceName by retain { mutableStateOf<String?>(null) }
        var deviceNameInput by retain { mutableStateOf("New Secondary Device") }
        var sasInput by retain { mutableStateOf("") }
        var isSasValid by retain { mutableStateOf(false) }
        var isTorchEnabled by retain { mutableStateOf(false) }
        var isAuthorizing by retain { mutableStateOf(false) }
        var isPairingSuccessful by retain { mutableStateOf(false) }
        var errorMessage by retain { mutableStateOf<String?>(null) }
        var pendingConfirmDeviceName by retain { mutableStateOf<String?>(null) }
        val sessionHolder = remember { SessionHolder() }

        // Keyed joiner pairing session: manages joiner session keyed on scannedPayload
        LaunchedEffect(scannedPayload) {
            val payload = scannedPayload ?: return@LaunchedEffect
            val session = devicePairingCoordinator.createPairingJoinerSession(payload)
            sessionHolder.session = session
            val pendingName = pendingConfirmDeviceName
            if (pendingName != null) {
                session.confirmDelegation(pendingName)
            }
            try {
                session.state.collect { sessionState ->
                    when (sessionState) {
                        is DevicePairingState.WaitingForConfirmation -> {
                            targetDeviceFingerprint = sessionState.deviceFingerprint
                            targetDeviceName = sessionState.deviceName
                            if (
                                (deviceNameInput.isBlank() ||
                                    deviceNameInput == "New Secondary Device") &&
                                    pendingConfirmDeviceName == null
                            ) {
                                deviceNameInput = sessionState.deviceName
                            }
                        }
                        is DevicePairingState.Delegating -> {
                            isAuthorizing = true
                        }
                        is DevicePairingState.Completed -> {
                            isAuthorizing = false
                            isPairingSuccessful = true
                            errorMessage = null
                        }
                        is DevicePairingState.Failed -> {
                            isAuthorizing = false
                            errorMessage = sessionState.message
                        }
                        else -> {}
                    }
                }
            } finally {
                sessionHolder.session = null
                session.close()
            }
        }

        LaunchedEffect(scannedPayload, pendingConfirmDeviceName) {
            val pendingName = pendingConfirmDeviceName ?: return@LaunchedEffect
            sessionHolder.session?.confirmDelegation(pendingName)
        }

        return DevicePairingScreen.State.ScannerAuthorize(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            scrollable = screen.scrollable,
            selectedTab = selectedTab,
            scannedPayload = scannedPayload,
            targetDeviceFingerprint = targetDeviceFingerprint ?: scannedPayload?.deviceFingerprint,
            targetDeviceName = targetDeviceName,
            deviceNameInput = deviceNameInput,
            sasInput = sasInput,
            isSasValid = isSasValid,
            isTorchEnabled = isTorchEnabled,
            isAuthorizing = isAuthorizing,
            isPairingSuccessful = isPairingSuccessful,
            errorMessage = errorMessage,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.UpdateCurrentDeviceName ->
                        onUpdateCurrentDeviceName(event.name)
                    is DevicePairingScreen.Event.SetMode -> {
                        if (event.mode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER
                        }
                        onSetMode(event.mode)
                    }
                    is DevicePairingScreen.Event.SelectTab -> selectedTab = event.tab
                    is DevicePairingScreen.Event.ScanQrPayload -> {
                        val uri = event.uri.trim()
                        val payload = LavaRendezvous.parsePairingUri(uri)
                        if (payload != null) {
                            pendingConfirmDeviceName = null
                            scannedPayload = payload
                            isSasValid = true
                            targetDeviceFingerprint = payload.deviceFingerprint
                            errorMessage = null
                        } else {
                            errorMessage = "Invalid pairing QR code format"
                        }
                    }
                    is DevicePairingScreen.Event.UpdateSasInput -> {
                        sasInput = event.code
                        val currentPayload = scannedPayload
                        if (currentPayload != null) {
                            isSasValid =
                                event.code
                                    .trim()
                                    .equals(currentPayload.sasCode.trim(), ignoreCase = true)
                        }
                    }
                    is DevicePairingScreen.Event.SetDeviceNameInput -> {
                        deviceNameInput = event.name
                    }
                    is DevicePairingScreen.Event.ConfirmAuthorization -> {
                        val name =
                            event.deviceName
                                .ifBlank { targetDeviceName?.ifBlank { null } ?: deviceNameInput }
                                .takeIf { it.isNotBlank() }
                        pendingConfirmDeviceName = name
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            sessionHolder.session?.confirmDelegation(name)
                        }
                    }
                    is DevicePairingScreen.Event.ToggleTorch -> isTorchEnabled = !isTorchEnabled
                    is DevicePairingScreen.Event.CancelPairing -> {
                        scannedPayload = null
                        pendingConfirmDeviceName = null
                        onSetMode(DevicePairingScreen.Mode.HOST_ENROLL)
                    }
                    is DevicePairingScreen.Event.RevokeDevice -> onRevokeDevice(event.deviceId)
                    else -> {}
                }
            },
        )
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
}
