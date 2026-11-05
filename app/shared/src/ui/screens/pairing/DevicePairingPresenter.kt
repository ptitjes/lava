package io.github.ptitjes.lava.ui.screens.pairing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.identity.DevicePairingCoordinator
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.DevicePairingSession
import io.github.ptitjes.lava.core.repository.DevicePairingState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.SyncRepository
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@AssistedInject
public class DevicePairingPresenter(
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val devicePairingCoordinator: DevicePairingCoordinator,
    @Assisted private val screen: DevicePairingScreen,
) : Presenter<DevicePairingScreen.State> {

    public constructor(
        identityRepository: IdentityRepository,
        syncRepository: SyncRepository,
        screen: DevicePairingScreen,
    ) : this(
        identityStore = identityRepository.identityStore,
        deviceRegistryStore = identityRepository.deviceRegistryStore,
        devicePairingCoordinator = object : DevicePairingCoordinator {
            override suspend fun generatePairingPayload(ttlSeconds: Long) = identityRepository.generatePairingPayload(ttlSeconds)
            override suspend fun startPairingHostSession(payload: PairingPayloadState) = syncRepository.startPairingHostSession(payload)
            override suspend fun createPairingJoinerSession(payload: PairingPayloadState) = syncRepository.createPairingJoinerSession(payload)
            override suspend fun createPairingJoinerSession(pairingUri: String) = syncRepository.createPairingJoinerSession(pairingUri)
            override suspend fun executeHost(payload: PairingPayloadState, onPairingCompleted: (suspend () -> Unit)?) =
                syncRepository.startPairingHost(payload, { _, _, _ -> }, onPairingCompleted ?: {})
            override suspend fun executeJoin(pairingUri: String, deviceName: String) = syncRepository.executeJoinPairing(pairingUri, deviceName)
        },
        screen = screen,
    )

    @CircuitInject(DevicePairingScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: DevicePairingScreen): DevicePairingPresenter
    }

    @Composable
    override fun present(): DevicePairingScreen.State {
        val scope = rememberStableCoroutineScope()
        var mode by retain { mutableStateOf(screen.initialMode) }
        var selectedTab by retain {
            mutableStateOf(
                if (screen.initialMode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE) DevicePairingScreen.Tab.CAMERA_SCANNER else DevicePairingScreen.Tab.QR_CODE
            )
        }
        var pairingPayload by retain { mutableStateOf<PairingPayloadState?>(null) }
        var remainingSeconds by retain { mutableStateOf(180) }
        var totalTtlSeconds by retain { mutableStateOf(180) }
        var sasInput by retain { mutableStateOf("") }
        var isSasValid by retain { mutableStateOf(false) }
        var scannedPayload by retain { mutableStateOf<PairingPayloadState?>(null) }
        var targetDeviceFingerprint by retain { mutableStateOf<String?>(null) }
        var targetDeviceName by retain { mutableStateOf<String?>(null) }
        var deviceNameInput by retain { mutableStateOf("New Secondary Device") }
        var isTorchEnabled by retain { mutableStateOf(false) }
        var isAuthorizing by retain { mutableStateOf(false) }
        var isPairingSuccessful by retain { mutableStateOf(false) }
        var errorMessage by retain { mutableStateOf<String?>(null) }

        var timerJob by retain { mutableStateOf<Job?>(null) }
        var hostSession by retain { mutableStateOf<DevicePairingSession?>(null) }
        var hostSessionCollectorJob by retain { mutableStateOf<Job?>(null) }
        var joinerSession by retain { mutableStateOf<DevicePairingSession?>(null) }
        var joinerSessionCollectorJob by retain { mutableStateOf<Job?>(null) }
        var pendingConfirmDeviceName by retain { mutableStateOf<String?>(null) }

        val localUser by identityStore.identityState.collectAsRetainedState(null)
        val enrolledDevices by deviceRegistryStore.enrolledDevices.collectAsRetainedState(emptyList())
        val currentDeviceName = enrolledDevices.firstOrNull { it.isCurrentDevice }?.deviceName ?: "Lava Device"

        fun startCountdown(ttlSeconds: Int) {
            timerJob?.cancel()
            remainingSeconds = ttlSeconds
            totalTtlSeconds = ttlSeconds
            timerJob = scope.launch {
                while (isActive && remainingSeconds > 0) {
                    delay(1000)
                    remainingSeconds--
                }
            }
        }

        fun startHostListener(payload: PairingPayloadState) {
            hostSessionCollectorJob?.cancel()
            hostSession?.close()
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val session = devicePairingCoordinator.startPairingHostSession(payload)
                hostSession = session
                hostSessionCollectorJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.state.collect { sessionState: DevicePairingState ->
                        when (sessionState) {
                            is DevicePairingState.Completed -> {
                                timerJob?.cancel()
                                isPairingSuccessful = true
                                errorMessage = null
                            }
                            is DevicePairingState.Failed -> {
                                errorMessage = sessionState.message
                            }
                            else -> {
                            }
                        }
                    }
                }
            }
        }

        fun generateHostPayload(ttlSeconds: Long = 180) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                errorMessage = null
                isPairingSuccessful = false
                val payload = devicePairingCoordinator.generatePairingPayload(ttlSeconds)
                pairingPayload = payload
                startCountdown(ttlSeconds.toInt())
                startHostListener(payload)
            }
        }

        fun startJoinerSession(payload: PairingPayloadState) {
            joinerSessionCollectorJob?.cancel()
            joinerSession?.close()
            joinerSession = null
            joinerSessionCollectorJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val session = devicePairingCoordinator.createPairingJoinerSession(payload)
                joinerSession = session
                val pendingName = pendingConfirmDeviceName
                if (pendingName != null) {
                    session.confirmDelegation(pendingName.takeIf { it.isNotBlank() })
                }
                session.state.collect { sessionState: DevicePairingState ->
                    when (sessionState) {
                        is DevicePairingState.WaitingForConfirmation -> {
                            targetDeviceFingerprint = sessionState.deviceFingerprint
                            targetDeviceName = sessionState.deviceName
                            if (pendingConfirmDeviceName == null) {
                                deviceNameInput = sessionState.deviceName
                            }
                            isSasValid = true
                        }
                        is DevicePairingState.Delegating -> {
                            isAuthorizing = true
                        }
                        is DevicePairingState.Completed -> {
                            timerJob?.cancel()
                            isAuthorizing = false
                            isPairingSuccessful = true
                            errorMessage = null
                        }
                        is DevicePairingState.Failed -> {
                            isAuthorizing = false
                            errorMessage = sessionState.message
                        }
                        else -> {
                        }
                    }
                }
            }
        }

        LaunchedEffect(mode) {
            if (mode == DevicePairingScreen.Mode.HOST_ENROLL) {
                generateHostPayload()
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                timerJob?.cancel()
                hostSessionCollectorJob?.cancel()
                hostSession?.close()
                joinerSessionCollectorJob?.cancel()
                joinerSession?.close()
            }
        }

        val countdownProgress = if (totalTtlSeconds > 0) remainingSeconds.toFloat() / totalTtlSeconds.toFloat() else 0f
        val isExpired = remainingSeconds <= 0

        return DevicePairingScreen.State(
            currentDeviceName = currentDeviceName,
            localUser = localUser,
            mode = mode,
            selectedTab = selectedTab,
            pairingPayload = pairingPayload,
            remainingSeconds = remainingSeconds,
            totalTtlSeconds = totalTtlSeconds,
            countdownProgress = countdownProgress,
            isExpired = isExpired,
            sasCode = pairingPayload?.sasCode.orEmpty(),
            sasInput = sasInput,
            isSasValid = isSasValid,
            scannedPayload = scannedPayload,
            targetDeviceFingerprint = targetDeviceFingerprint ?: scannedPayload?.deviceFingerprint,
            targetDeviceName = targetDeviceName,
            deviceNameInput = deviceNameInput,
            isTorchEnabled = isTorchEnabled,
            isAuthorizing = isAuthorizing,
            isPairingSuccessful = isPairingSuccessful,
            enrolledDevices = enrolledDevices,
            errorMessage = errorMessage,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.UpdateCurrentDeviceName -> {
                        scope.launch {
                            deviceRegistryStore.updateCurrentDeviceName(event.name)
                        }
                    }
                    is DevicePairingScreen.Event.SetMode -> {
                        mode = event.mode
                        errorMessage = null
                        isPairingSuccessful = false
                        if (event.mode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                            selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER
                        } else {
                            selectedTab = DevicePairingScreen.Tab.QR_CODE
                        }
                    }
                    is DevicePairingScreen.Event.SelectTab -> {
                        selectedTab = event.tab
                    }
                    is DevicePairingScreen.Event.StartHostEnrollment -> {
                        generateHostPayload(event.ttlSeconds)
                    }
                    is DevicePairingScreen.Event.ScanQrPayload -> {
                        val uri = event.uri.trim()
                        val payload = LavaRendezvous.parsePairingUri(uri)
                        if (payload != null) {
                            pendingConfirmDeviceName = null
                            scannedPayload = payload
                            isSasValid = true
                            targetDeviceFingerprint = payload.deviceFingerprint
                            startJoinerSession(payload)
                        } else {
                            errorMessage = "Invalid pairing QR code format"
                        }
                    }
                    is DevicePairingScreen.Event.UpdateSasInput -> {
                        sasInput = event.code
                        val currentPayload = pairingPayload ?: scannedPayload
                        if (currentPayload != null) {
                            isSasValid = (event.code.trim().equals(currentPayload.sasCode.trim(), ignoreCase = true))
                        }
                    }
                    is DevicePairingScreen.Event.SetDeviceNameInput -> {
                        deviceNameInput = event.name
                    }
                    is DevicePairingScreen.Event.ConfirmAuthorization -> {
                        pendingConfirmDeviceName = event.deviceName
                        val session = joinerSession
                        if (session != null) {
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                session.confirmDelegation(event.deviceName.takeIf { it.isNotBlank() })
                            }
                        } else if (joinerSessionCollectorJob?.isActive != true) {
                            val payload = scannedPayload
                            if (payload != null) {
                                startJoinerSession(payload)
                            }
                        }
                    }
                    is DevicePairingScreen.Event.RevokeDevice -> {
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            deviceRegistryStore.revokeDevice(event.deviceId)
                        }
                    }
                    is DevicePairingScreen.Event.ToggleTorch -> {
                        isTorchEnabled = !isTorchEnabled
                    }
                    is DevicePairingScreen.Event.TickTimer -> {
                        remainingSeconds = event.remainingSeconds
                    }
                    is DevicePairingScreen.Event.CancelPairing -> {
                        timerJob?.cancel()
                        hostSessionCollectorJob?.cancel()
                        hostSession?.close()
                        joinerSessionCollectorJob?.cancel()
                        joinerSession?.close()
                        mode = DevicePairingScreen.Mode.HOST_ENROLL
                    }
                    is DevicePairingScreen.Event.RefreshPairingPayload -> {
                        generateHostPayload()
                    }
                }
            },
        )
    }
}
