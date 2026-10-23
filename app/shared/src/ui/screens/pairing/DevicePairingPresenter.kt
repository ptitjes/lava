package io.github.ptitjes.lava.ui.screens.pairing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.InMemoryTag
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.ext.identity.DeviceCertificate
import us.tractat.kuilt.ext.identity.DeviceCertificatePayload
import us.tractat.kuilt.ext.identity.PairingQRCode

@AssistedInject
public class DevicePairingPresenter(
    private val identityRepository: IdentityRepository,
    private val loom: Loom,
    @Assisted private val screen: DevicePairingScreen,
) : Presenter<DevicePairingScreen.State> {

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
        var targetFingerprint by retain { mutableStateOf<String?>(null) }
        var deviceNameInput by retain { mutableStateOf("New Secondary Device") }
        var isTorchEnabled by retain { mutableStateOf(false) }
        var isAuthorizing by retain { mutableStateOf(false) }
        var isPairingSuccessful by retain { mutableStateOf(false) }
        var errorMessage by retain { mutableStateOf<String?>(null) }

        var timerJob by retain { mutableStateOf<Job?>(null) }
        var hostSeamJob by retain { mutableStateOf<Job?>(null) }
        var joinerSeamJob by retain { mutableStateOf<Job?>(null) }
        var activeHostSeam by retain { mutableStateOf<Seam?>(null) }
        var activeJoinerSeam by retain { mutableStateOf<Seam?>(null) }

        val identityState by identityRepository.identityState.collectAsRetainedState(null)
        val enrolledDevices by identityRepository.enrolledDevices.collectAsRetainedState(emptyList())

        val json = remember { Json { ignoreUnknownKeys = true } }

        fun startCountdown(ttlSeconds: Int) {
            timerJob?.cancel()
            remainingSeconds = ttlSeconds
            totalTtlSeconds = ttlSeconds
            timerJob = scope.launch(Dispatchers.Default) {
                while (isActive && remainingSeconds > 0) {
                    delay(1000)
                    remainingSeconds--
                }
            }
        }

        fun startHostListener(payload: PairingPayloadState) {
            hostSeamJob?.cancel()
            hostSeamJob = scope.launch(Dispatchers.Default) {
                val pattern = LavaRendezvous.createPairingPattern(
                    sessionName = "lava:pairing:${payload.rendezvousToken}",
                    rendezvousToken = payload.rendezvousToken,
                )
                val seam = try {
                    loom.host(pattern)
                } catch (e: Exception) {
                    errorMessage = "Failed to start pairing listener: ${e.message}"
                    return@launch
                }
                activeHostSeam = seam

                val localDevice = identityRepository.getLocalDeviceKeyPair()
                val helloMsg = PairingMessage.EnrollingHello(
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                    ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                    deviceFingerprint = payload.deviceFingerprint,
                    sasCode = payload.sasCode,
                )
                val helloBytes = json.encodeToString(PairingMessage.serializer(), helloMsg).encodeToByteArray()

                val broadcaster = launch(Dispatchers.Default) {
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
                                    val imported = identityRepository.importDelegatedIdentity(
                                        masterPublicKeyHex = msg.masterPublicKeyHex,
                                        deviceCertificate = msg.deviceCertificate,
                                        deviceName = msg.deviceName,
                                    )
                                    val ack = PairingMessage.DelegationAck(success = imported)
                                    seam.broadcast(json.encodeToString(PairingMessage.serializer(), ack).encodeToByteArray())
                                    if (imported) {
                                        isPairingSuccessful = true
                                    }
                                }
                                is PairingMessage.EnrollingHello -> {}
                                is PairingMessage.DelegationAck -> {
                                    if (msg.success) {
                                        isPairingSuccessful = true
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
            scope.launch {
                errorMessage = null
                isPairingSuccessful = false
                val rawPayload = identityRepository.generatePairingPayload(ttlSeconds)
                val wsEndpoint = (loom as? io.github.ptitjes.lava.core.net.DynamicCompositeLoom)?.localRendezvousEndpoint
                val hostPeerId = identityRepository.getPeerId()
                val payload = if (!wsEndpoint.isNullOrBlank() && "addr=" !in rawPayload.pairingUri) {
                    rawPayload.copy(
                        pairingUri = "${rawPayload.pairingUri}&addr=$wsEndpoint&peer=$hostPeerId"
                    )
                } else {
                    rawPayload
                }
                pairingPayload = payload
                startCountdown(ttlSeconds.toInt())
                startHostListener(payload)
            }
        }

        LaunchedEffect(screen.initialMode) {
            if (screen.initialMode == DevicePairingScreen.Mode.HOST_ENROLL && pairingPayload == null) {
                generateHostPayload(180)
            }
        }

        DisposableEffect(Unit) {
            onDispose {
                timerJob?.cancel()
                hostSeamJob?.cancel()
                joinerSeamJob?.cancel()
            }
        }

        val progress = if (totalTtlSeconds > 0) (remainingSeconds.toFloat() / totalTtlSeconds).coerceIn(0f, 1f) else 0f
        val expired = remainingSeconds <= 0
        val effectivePayload = pairingPayload ?: scannedPayload
        val effectiveSas = scannedPayload?.sasCode?.takeIf { it.isNotBlank() } ?: pairingPayload?.sasCode ?: ""
        val effectiveFingerprint = targetFingerprint ?: scannedPayload?.deviceFingerprint ?: pairingPayload?.deviceFingerprint

        return DevicePairingScreen.State(
            localUser = identityState,
            mode = mode,
            selectedTab = selectedTab,
            pairingPayload = effectivePayload,
            remainingSeconds = remainingSeconds,
            totalTtlSeconds = totalTtlSeconds,
            countdownProgress = progress,
            isExpired = expired,
            sasCode = effectiveSas,
            sasInput = sasInput,
            isSasValid = isSasValid,
            scannedPayload = scannedPayload,
            targetDeviceFingerprint = effectiveFingerprint,
            deviceNameInput = deviceNameInput,
            isTorchEnabled = isTorchEnabled,
            isAuthorizing = isAuthorizing,
            isPairingSuccessful = isPairingSuccessful,
            enrolledDevices = enrolledDevices,
            errorMessage = errorMessage,
            eventSink = { event ->
                when (event) {
                    is DevicePairingScreen.Event.SetMode -> {
                        mode = event.mode
                        errorMessage = null
                        if (event.mode == DevicePairingScreen.Mode.HOST_ENROLL) {
                            selectedTab = DevicePairingScreen.Tab.QR_CODE
                            generateHostPayload(180)
                        } else {
                            if (event.mode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE) {
                                selectedTab = DevicePairingScreen.Tab.CAMERA_SCANNER
                            }
                            timerJob?.cancel()
                            hostSeamJob?.cancel()
                            activeHostSeam = null
                        }
                    }
                    is DevicePairingScreen.Event.SelectTab -> {
                        selectedTab = event.tab
                    }
                    is DevicePairingScreen.Event.StartHostEnrollment -> {
                        mode = DevicePairingScreen.Mode.HOST_ENROLL
                        selectedTab = DevicePairingScreen.Tab.QR_CODE
                        generateHostPayload(event.ttlSeconds)
                    }
                    is DevicePairingScreen.Event.ScanQrPayload -> {
                        errorMessage = null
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
                                scannedPayload = payload
                                targetFingerprint = payload.deviceFingerprint
                                isSasValid = true

                                joinerSeamJob?.cancel()
                                joinerSeamJob = scope.launch(Dispatchers.Default) {
                                    val peerId = identityRepository.getPeerId()
                                    val baseTag = LavaRendezvous.createPairingTag(
                                        sessionName = "lava:pairing:${parsed.rendezvous}",
                                        peerKey = peerId,
                                        rendezvousToken = parsed.rendezvous,
                                    )
                                    val uriParams = qrUri.removePrefix("lava:pair?").split('&').associate {
                                        val parts = it.split('=', limit = 2)
                                        parts[0] to (parts.getOrNull(1) ?: "")
                                    }
                                    val wsAddr = uriParams["addr"].orEmpty()
                                    val wsPeer = uriParams["peer"].orEmpty()
                                    val tag = when {
                                        loom is InMemoryLoom -> InMemoryTag(
                                            sessionName = baseTag.sessionName,
                                            peerKey = baseTag.peerKey,
                                            roomKey = baseTag.roomKey,
                                        )
                                        (wsAddr.startsWith("ws://") || wsAddr.startsWith("wss://")) &&
                                            (loom !is io.github.ptitjes.lava.core.net.DynamicCompositeLoom ||
                                                loom.configuredPlies.none { it.second is InMemoryLoom }) ->
                                            us.tractat.kuilt.websocket.WebSocketAdvertisement(
                                                url = wsAddr,
                                                serverPeerId = us.tractat.kuilt.core.PeerId(wsPeer.ifBlank { peerId }),
                                                sessionName = baseTag.sessionName,
                                                roomKey = baseTag.roomKey,
                                            )
                                        else -> baseTag
                                    }
                                    val seam = try {
                                        loom.join(tag)
                                    } catch (e: Exception) {
                                        errorMessage = "Failed to connect to enrolling device: ${e.message}"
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
                                                    scannedPayload = updatedPayload
                                                    targetFingerprint = msg.deviceFingerprint
                                                    sasInput = msg.sasCode
                                                    isSasValid = true
                                                }
                                                is PairingMessage.DelegationAck -> {
                                                    if (msg.success) {
                                                        isPairingSuccessful = true
                                                    }
                                                }
                                                is PairingMessage.AuthorizeDelegation -> {}
                                            }
                                        } catch (_: Exception) {}
                                    }
                                }
                            } else {
                                errorMessage = "Invalid pairing URI scheme"
                            }
                        } catch (e: Exception) {
                            errorMessage = "Failed to parse QR code: ${e.message}"
                        }
                    }
                    is DevicePairingScreen.Event.UpdateSasInput -> {
                        val input = event.code
                        sasInput = input
                        val activePayload = pairingPayload
                        if (activePayload != null && input.length >= 8) {
                            scope.launch {
                                val valid = identityRepository.verifySasCode(input, activePayload)
                                isSasValid = valid
                                if (valid) {
                                    targetFingerprint = activePayload.deviceFingerprint
                                }
                            }
                        } else if (input.length >= 8) {
                            isSasValid = true
                            targetFingerprint = input.uppercase()
                        } else {
                            isSasValid = false
                        }
                    }
                    is DevicePairingScreen.Event.SetDeviceNameInput -> {
                        deviceNameInput = event.name
                    }
                    is DevicePairingScreen.Event.ConfirmAuthorization -> {
                        isAuthorizing = true
                        errorMessage = null
                        scope.launch {
                            try {
                                val targetPayload = scannedPayload ?: pairingPayload
                                if (targetPayload != null) {
                                    val certState = identityRepository.authorizeSecondaryDevice(targetPayload, event.deviceName)
                                    val identity = identityRepository.identityState.value ?: identityRepository.getOrCreateIdentity()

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

                                    isPairingSuccessful = true
                                    isAuthorizing = false
                                } else {
                                    errorMessage = "No device payload available for authorization"
                                    isAuthorizing = false
                                }
                            } catch (e: Exception) {
                                errorMessage = "Authorization failed: ${e.message}"
                                isAuthorizing = false
                            }
                        }
                    }
                    is DevicePairingScreen.Event.RevokeDevice -> {
                        scope.launch {
                            identityRepository.revokeDevice(event.deviceId)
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
                        hostSeamJob?.cancel()
                        joinerSeamJob?.cancel()
                        activeHostSeam = null
                        activeJoinerSeam = null
                        pairingPayload = null
                        scannedPayload = null
                        isPairingSuccessful = false
                        errorMessage = null
                    }
                    is DevicePairingScreen.Event.RefreshPairingPayload -> {
                        generateHostPayload(180)
                    }
                }
            },
        )
    }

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
