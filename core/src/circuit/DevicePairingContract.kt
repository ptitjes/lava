package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.repository.DeviceCertificateState
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.ext.identity.DeviceCertificate
import us.tractat.kuilt.ext.identity.DeviceCertificatePayload
import us.tractat.kuilt.ext.identity.PairingQRCode

@Serializable
public enum class PairingMode {
    HOST_ENROLL,
    SCANNER_AUTHORIZE,
    DEVICE_MANAGEMENT,
}

@Serializable
public enum class PairingTab {
    QR_CODE,
    SAS_CODE,
    CAMERA_SCANNER,
    MANUAL_ENTRY,
}

@Serializable
public data class DevicePairingScreen(
    val initialMode: PairingMode = PairingMode.HOST_ENROLL,
) : CircuitScreen

public sealed interface DevicePairingUiEvent : CircuitUiEvent {
    public data class SetMode(val mode: PairingMode) : DevicePairingUiEvent
    public data class SelectTab(val tab: PairingTab) : DevicePairingUiEvent
    public data class StartHostEnrollment(val ttlSeconds: Long = 180) : DevicePairingUiEvent
    public data class ScanQrPayload(val uri: String) : DevicePairingUiEvent
    public data class UpdateSasInput(val code: String) : DevicePairingUiEvent
    public data class SetDeviceNameInput(val name: String) : DevicePairingUiEvent
    public data class ConfirmAuthorization(val deviceName: String) : DevicePairingUiEvent
    public data class RevokeDevice(val deviceId: String) : DevicePairingUiEvent
    public data object ToggleTorch : DevicePairingUiEvent
    public data class TickTimer(val remainingSeconds: Int) : DevicePairingUiEvent
    public data object CancelPairing : DevicePairingUiEvent
    public data object RefreshPairingPayload : DevicePairingUiEvent
}

public data class DevicePairingUiState(
    val localUser: UserIdentityState? = null,
    val mode: PairingMode = PairingMode.HOST_ENROLL,
    val selectedTab: PairingTab = PairingTab.QR_CODE,
    val pairingPayload: PairingPayloadState? = null,
    val remainingSeconds: Int = 180,
    val totalTtlSeconds: Int = 180,
    val countdownProgress: Float = 1.0f,
    val isExpired: Boolean = false,
    val sasCode: String = "",
    val sasInput: String = "",
    val isSasValid: Boolean = false,
    val scannedPayload: PairingPayloadState? = null,
    val targetDeviceFingerprint: String? = null,
    val deviceNameInput: String = "",
    val isTorchEnabled: Boolean = false,
    val isAuthorizing: Boolean = false,
    val isPairingSuccessful: Boolean = false,
    val enrolledDevices: List<EnrolledDeviceState> = emptyList(),
    val errorMessage: String? = null,
    val eventSink: (DevicePairingUiEvent) -> Unit,
) : CircuitUiState

public class DevicePairingPresenter @AssistedInject constructor(
    private val repository: IdentityRepository,
    private val loom: Loom,
    @Assisted private val screen: DevicePairingScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<DevicePairingUiState> {

    public constructor(
        repository: IdentityRepository,
    ) : this(repository, InMemoryLoom(), DevicePairingScreen(), Dispatchers.Default)

    public constructor(
        repository: IdentityRepository,
        screen: DevicePairingScreen,
    ) : this(repository, InMemoryLoom(), screen, Dispatchers.Default)

    public constructor(
        repository: IdentityRepository,
        screen: DevicePairingScreen,
        loom: Loom,
    ) : this(repository, loom, screen, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: DevicePairingScreen): DevicePairingPresenter
    }

    override fun present(scope: CoroutineScope): StateFlow<DevicePairingUiState> {
        val modeFlow = MutableStateFlow(screen.initialMode)
        val selectedTabFlow = MutableStateFlow(
            if (screen.initialMode == PairingMode.SCANNER_AUTHORIZE) PairingTab.CAMERA_SCANNER else PairingTab.QR_CODE
        )
        val pairingPayloadFlow = MutableStateFlow<PairingPayloadState?>(null)
        val remainingSecondsFlow = MutableStateFlow(180)
        val totalTtlSecondsFlow = MutableStateFlow(180)
        val sasInputFlow = MutableStateFlow("")
        val isSasValidFlow = MutableStateFlow(false)
        val scannedPayloadFlow = MutableStateFlow<PairingPayloadState?>(null)
        val targetFingerprintFlow = MutableStateFlow<String?>(null)
        val deviceNameInputFlow = MutableStateFlow("New Secondary Device")
        val isTorchEnabledFlow = MutableStateFlow(false)
        val isAuthorizingFlow = MutableStateFlow(false)
        val isPairingSuccessfulFlow = MutableStateFlow(false)
        val errorMessageFlow = MutableStateFlow<String?>(null)

        var timerJob: Job? = null
        var hostSeamJob: Job? = null
        var joinerSeamJob: Job? = null
        var activeHostSeam: Seam? = null
        var activeJoinerSeam: Seam? = null
        val json = Json { ignoreUnknownKeys = true }

        fun startCountdown(ttlSeconds: Int) {
            timerJob?.cancel()
            remainingSecondsFlow.value = ttlSeconds
            totalTtlSecondsFlow.value = ttlSeconds
            timerJob = scope.launch(dispatcher) {
                while (isActive && remainingSecondsFlow.value > 0) {
                    delay(1000)
                    val next = remainingSecondsFlow.value - 1
                    remainingSecondsFlow.value = next
                }
            }
        }

        fun startHostListener(payload: PairingPayloadState) {
            hostSeamJob?.cancel()
            hostSeamJob = scope.launch(dispatcher) {
                val pattern = LavaRendezvous.createPairingPattern(
                    sessionName = "lava:pairing:${payload.rendezvousToken}",
                    rendezvousToken = payload.rendezvousToken,
                )
                val seam = try {
                    loom.host(pattern)
                } catch (e: Exception) {
                    errorMessageFlow.value = "Failed to start pairing listener: ${e.message}"
                    return@launch
                }
                activeHostSeam = seam

                val localDevice = repository.getLocalDeviceKeyPair()
                val helloMsg = PairingMessage.EnrollingHello(
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                    ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                    deviceFingerprint = payload.deviceFingerprint,
                    sasCode = payload.sasCode,
                )
                val helloBytes = json.encodeToString(PairingMessage.serializer(), helloMsg).encodeToByteArray()

                val broadcaster = launch {
                    while (isActive) {
                        try {
                            seam.broadcast(helloBytes)
                        } catch (_: Exception) {}
                        delay(500)
                    }
                }

                try {
                    seam.incoming.collect { swatch ->
                        try {
                            val text = swatch.decodeToString()
                            val msg = json.decodeFromString(PairingMessage.serializer(), text)
                            when (msg) {
                                is PairingMessage.AuthorizeDelegation -> {
                                    val imported = repository.importDelegatedIdentity(
                                        masterPublicKeyHex = msg.masterPublicKeyHex,
                                        deviceCertificate = msg.deviceCertificate,
                                        deviceName = msg.deviceName,
                                    )
                                    val ack = PairingMessage.DelegationAck(success = imported)
                                    seam.broadcast(json.encodeToString(PairingMessage.serializer(), ack).encodeToByteArray())
                                    if (imported) {
                                        isPairingSuccessfulFlow.value = true
                                    }
                                }
                                is PairingMessage.EnrollingHello -> {}
                                is PairingMessage.DelegationAck -> {
                                    if (msg.success) {
                                        isPairingSuccessfulFlow.value = true
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                } finally {
                    broadcaster.cancel()
                }
            }
        }

        fun generateHostPayload(ttlSeconds: Long = 180) {
            scope.launch(dispatcher) {
                errorMessageFlow.value = null
                isPairingSuccessfulFlow.value = false
                val payload = repository.generatePairingPayload(ttlSeconds)
                pairingPayloadFlow.value = payload
                startCountdown(ttlSeconds.toInt())
                startHostListener(payload)
            }
        }

        // Initialize host payload if starting in host mode
        if (screen.initialMode == PairingMode.HOST_ENROLL) {
            generateHostPayload(180)
        }

        val eventSink: (DevicePairingUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is DevicePairingUiEvent.SetMode -> {
                        modeFlow.value = event.mode
                        errorMessageFlow.value = null
                        if (event.mode == PairingMode.HOST_ENROLL) {
                            selectedTabFlow.value = PairingTab.QR_CODE
                            generateHostPayload(180)
                        } else if (event.mode == PairingMode.SCANNER_AUTHORIZE) {
                            selectedTabFlow.value = PairingTab.CAMERA_SCANNER
                            timerJob?.cancel()
                            hostSeamJob?.cancel()
                            activeHostSeam = null
                        } else {
                            timerJob?.cancel()
                            hostSeamJob?.cancel()
                            activeHostSeam = null
                        }
                    }

                    is DevicePairingUiEvent.SelectTab -> {
                        selectedTabFlow.value = event.tab
                    }

                    is DevicePairingUiEvent.StartHostEnrollment -> {
                        modeFlow.value = PairingMode.HOST_ENROLL
                        selectedTabFlow.value = PairingTab.QR_CODE
                        generateHostPayload(event.ttlSeconds)
                    }

                    is DevicePairingUiEvent.ScanQrPayload -> {
                        errorMessageFlow.value = null
                        try {
                            val qrUri = event.uri.trim()
                            if (qrUri.startsWith("lava:pair?")) {
                                val parsed = PairingQRCode.parsePayload(qrUri)
                                val rawEphemeral = parsed.decodePublicKeyBytes()
                                val payload = PairingPayloadState(
                                    rendezvousToken = parsed.rendezvous,
                                    masterPublicKeyHex = parsed.ephemeralPublicKeyBase32,
                                    sasCode = "",
                                    expiresAt = parsed.expiresAtMillis,
                                    pairingUri = qrUri,
                                    ephemeralPublicKeyHex = parsed.ephemeralPublicKeyBase32,
                                    deviceFingerprint = rawEphemeral.toHexString().take(16).chunked(4).joinToString("-").uppercase(),
                                )
                                scannedPayloadFlow.value = payload
                                targetFingerprintFlow.value = payload.deviceFingerprint
                                isSasValidFlow.value = true

                                joinerSeamJob?.cancel()
                                joinerSeamJob = scope.launch(dispatcher) {
                                    val peerId = repository.getPeerId()
                                    val baseTag = LavaRendezvous.createPairingTag(
                                        sessionName = "lava:pairing:${parsed.rendezvous}",
                                        peerKey = peerId,
                                        rendezvousToken = parsed.rendezvous,
                                    )
                                    val tag = if (loom is InMemoryLoom) {
                                        us.tractat.kuilt.core.InMemoryTag(
                                            sessionName = baseTag.sessionName,
                                            peerKey = baseTag.peerKey,
                                            roomKey = baseTag.roomKey,
                                        )
                                    } else {
                                        baseTag
                                    }
                                    val seam = try {
                                        loom.join(tag)
                                    } catch (e: Exception) {
                                        errorMessageFlow.value = "Failed to connect to enrolling device: ${e.message}"
                                        return@launch
                                    }
                                    activeJoinerSeam = seam

                                    seam.incoming.collect { swatch ->
                                        try {
                                            val text = swatch.decodeToString()
                                            val msg = json.decodeFromString(PairingMessage.serializer(), text)
                                            when (msg) {
                                                is PairingMessage.EnrollingHello -> {
                                                    val updatedPayload = PairingPayloadState(
                                                        rendezvousToken = parsed.rendezvous,
                                                        masterPublicKeyHex = parsed.ephemeralPublicKeyBase32,
                                                        sasCode = msg.sasCode,
                                                        expiresAt = parsed.expiresAtMillis,
                                                        pairingUri = qrUri,
                                                        ephemeralPublicKeyHex = msg.ephemeralPublicKeyHex,
                                                        deviceFingerprint = msg.deviceFingerprint,
                                                        deviceSigningPublicKeyHex = msg.deviceSigningPublicKeyHex,
                                                        deviceEncryptionPublicKeyHex = msg.deviceEncryptionPublicKeyHex,
                                                    )
                                                    scannedPayloadFlow.value = updatedPayload
                                                    targetFingerprintFlow.value = msg.deviceFingerprint
                                                    sasInputFlow.value = msg.sasCode
                                                    isSasValidFlow.value = true
                                                }
                                                is PairingMessage.DelegationAck -> {
                                                    if (msg.success) {
                                                        isPairingSuccessfulFlow.value = true
                                                    }
                                                }
                                                is PairingMessage.AuthorizeDelegation -> {}
                                            }
                                        } catch (_: Exception) {}
                                    }
                                }
                            } else {
                                errorMessageFlow.value = "Invalid pairing URI scheme"
                            }
                        } catch (e: Exception) {
                            errorMessageFlow.value = "Failed to parse QR code: ${e.message}"
                        }
                    }

                    is DevicePairingUiEvent.UpdateSasInput -> {
                        val input = event.code
                        sasInputFlow.value = input
                        val activePayload = pairingPayloadFlow.value
                        if (activePayload != null && input.length >= 8) {
                            val valid = repository.verifySasCode(input, activePayload)
                            isSasValidFlow.value = valid
                            if (valid) {
                                targetFingerprintFlow.value = activePayload.deviceFingerprint
                            }
                        } else if (input.length >= 8) {
                            isSasValidFlow.value = true
                            targetFingerprintFlow.value = input.uppercase()
                        } else {
                            isSasValidFlow.value = false
                        }
                    }

                    is DevicePairingUiEvent.SetDeviceNameInput -> {
                        deviceNameInputFlow.value = event.name
                    }

                    is DevicePairingUiEvent.ConfirmAuthorization -> {
                        isAuthorizingFlow.value = true
                        errorMessageFlow.value = null
                        try {
                            val targetPayload = scannedPayloadFlow.value ?: pairingPayloadFlow.value
                            if (targetPayload != null) {
                                val certState = repository.authorizeSecondaryDevice(targetPayload, event.deviceName)
                                val identity = repository.identityState.value ?: repository.getOrCreateIdentity()

                                val seam = activeJoinerSeam
                                if (seam != null) {
                                    val deviceCert = DeviceCertificate(
                                        payload = DeviceCertificatePayload(
                                            userId = certState.userId,
                                            deviceSigningPublicKey = certState.deviceSigningPublicKeyHex.hexToByteArray(),
                                            deviceEncryptionPublicKey = certState.deviceEncryptionPublicKeyHex.hexToByteArray(),
                                        ),
                                        signature = certState.signatureHex.hexToByteArray(),
                                    )
                                    val delegationMsg = PairingMessage.AuthorizeDelegation(
                                        userId = identity.userId,
                                        masterPublicKeyHex = identity.masterPublicKeyHex,
                                        deviceCertificate = deviceCert,
                                        deviceName = event.deviceName,
                                    )
                                    val bytes = json.encodeToString(PairingMessage.serializer(), delegationMsg).encodeToByteArray()
                                    seam.broadcast(bytes)
                                }

                                isPairingSuccessfulFlow.value = true
                                isAuthorizingFlow.value = false
                            } else {
                                errorMessageFlow.value = "No device payload available for authorization"
                                isAuthorizingFlow.value = false
                            }
                        } catch (e: Exception) {
                            errorMessageFlow.value = "Authorization failed: ${e.message}"
                            isAuthorizingFlow.value = false
                        }
                    }

                    is DevicePairingUiEvent.RevokeDevice -> {
                        repository.revokeDevice(event.deviceId)
                    }

                    is DevicePairingUiEvent.ToggleTorch -> {
                        isTorchEnabledFlow.value = !isTorchEnabledFlow.value
                    }

                    is DevicePairingUiEvent.TickTimer -> {
                        remainingSecondsFlow.value = event.remainingSeconds
                    }

                    is DevicePairingUiEvent.CancelPairing -> {
                        timerJob?.cancel()
                        hostSeamJob?.cancel()
                        joinerSeamJob?.cancel()
                        activeHostSeam = null
                        activeJoinerSeam = null
                        pairingPayloadFlow.value = null
                        scannedPayloadFlow.value = null
                        isPairingSuccessfulFlow.value = false
                        errorMessageFlow.value = null
                    }

                    is DevicePairingUiEvent.RefreshPairingPayload -> {
                        generateHostPayload(180)
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            DevicePairingUiState(
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(
                repository.identityState,
                repository.enrolledDevices,
                modeFlow,
                selectedTabFlow,
                pairingPayloadFlow,
                remainingSecondsFlow,
                totalTtlSecondsFlow,
                sasInputFlow,
                isSasValidFlow,
                scannedPayloadFlow,
                targetFingerprintFlow,
                deviceNameInputFlow,
                isTorchEnabledFlow,
                isAuthorizingFlow,
                isPairingSuccessfulFlow,
                errorMessageFlow,
            ) { values ->
                val identity = values[0] as? UserIdentityState
                val devices = (values[1] as? List<*>)?.filterIsInstance<EnrolledDeviceState>() ?: emptyList()
                val mode = values[2] as PairingMode
                val tab = values[3] as PairingTab
                val payload = values[4] as? PairingPayloadState
                val remaining = values[5] as Int
                val totalTtl = values[6] as Int
                val sasInput = values[7] as String
                val isSasValid = values[8] as Boolean
                val scanned = values[9] as? PairingPayloadState
                val fingerprint = values[10] as? String
                val deviceName = values[11] as String
                val torch = values[12] as Boolean
                val authorizing = values[13] as Boolean
                val success = values[14] as Boolean
                val error = values[15] as? String

                val progress = if (totalTtl > 0) (remaining.toFloat() / totalTtl).coerceIn(0f, 1f) else 0f
                val expired = remaining <= 0

                val effectivePayload = payload ?: scanned
                val effectiveSas = scanned?.sasCode.takeIf { !it.isNullOrBlank() } ?: payload?.sasCode ?: ""
                val effectiveFingerprint = fingerprint ?: scanned?.deviceFingerprint ?: payload?.deviceFingerprint

                DevicePairingUiState(
                    localUser = identity,
                    mode = mode,
                    selectedTab = tab,
                    pairingPayload = effectivePayload,
                    remainingSeconds = remaining,
                    totalTtlSeconds = totalTtl,
                    countdownProgress = progress,
                    isExpired = expired,
                    sasCode = effectiveSas,
                    sasInput = sasInput,
                    isSasValid = isSasValid,
                    scannedPayload = scanned,
                    targetDeviceFingerprint = effectiveFingerprint,
                    deviceNameInput = deviceName,
                    isTorchEnabled = torch,
                    isAuthorizing = authorizing,
                    isPairingSuccessful = success,
                    enrolledDevices = devices,
                    errorMessage = error,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private fun String.hexToByteArray(): ByteArray {
        val result = ByteArray(length / 2)
        for (i in result.indices) {
            val index = i * 2
            result[i] = substring(index, index + 2).toInt(16).toByte()
        }
        return result
    }
}
