package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

public class DevicePairingJoiner(
    private val loom: Loom,
    private val identityRepository: IdentityRepository,
    private val onEnsurePersonalSyncRoomActive: (suspend () -> Unit)? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : AutoCloseable {

    public sealed interface State {
        public data object Idle : State
        public data class Connecting(val rendezvousToken: String) : State
        public data class WaitingForEnrollingDevice(val rendezvousToken: String) : State
        public data class EnrollingDeviceDiscovered(
            val rendezvousToken: String,
            val deviceSigningPubKeyHex: String,
            val deviceEncryptionPubKeyHex: String,
            val deviceFingerprint: String,
            val sasCode: String,
            val deviceName: String,
        ) : State
        public data class Authorizing(val rendezvousToken: String) : State
        public data class WaitingForAck(val rendezvousToken: String) : State
        public data object Completed : State
        public data class Failed(val message: String) : State
        public data object Cancelled : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    public val state: StateFlow<State> = _state.asStateFlow()

    private var joiningJob: Job? = null
    private var activeSeam: Seam? = null

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun executeJoin(
        pairingUri: String,
        deviceName: String,
        timeout: Duration = 30.seconds,
    ): Boolean = withContext(dispatcher) {
        val payload = LavaRendezvous.parsePairingUri(pairingUri)
        if (payload == null) {
            _state.value = State.Failed("Invalid pairing URI format")
            return@withContext false
        }
        executeJoin(payload, deviceName, timeout)
    }

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun executeJoin(
        payload: PairingPayloadState,
        deviceName: String,
        timeout: Duration = 30.seconds,
    ): Boolean = withContext(dispatcher) {
        close()
        val token = payload.rendezvousToken
        _state.value = State.Connecting(token)

        val pattern = LavaRendezvous.createPairingPattern(
            sessionName = "lava:pairing:$token",
            rendezvousToken = token,
        )
        val seam = try {
            loom.weave(Rendezvous.New(pattern)).also {
                activeSeam = it
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _state.value = State.Failed(e.message ?: "Failed to weave pairing seam")
            return@withContext false
        }

        var isSuccess = false
        _state.value = State.WaitingForEnrollingDevice(token)

        try {
            suspend fun buildDelegation(signingPubKeyHex: String, encryptionPubKeyHex: String): ByteArray {
                val certState = identityRepository.createDeviceCertificate(
                    deviceSigningPubKeyHex = signingPubKeyHex,
                    deviceEncryptionPubKeyHex = encryptionPubKeyHex,
                    deviceName = deviceName,
                )
                identityRepository.enrollDevice(
                    deviceName = deviceName,
                    signingPubKeyHex = signingPubKeyHex,
                    encryptionPubKeyHex = encryptionPubKeyHex,
                    signatureHex = certState.signatureHex,
                )
                val identity = identityRepository.getOrCreateIdentity()
                val personalSecret = identityRepository.getPersonalSyncSecret()
                val deviceCert = identityRepository.issueCertificateForDevice(
                    signingPubKeyHex = signingPubKeyHex,
                    encryptionPubKeyHex = encryptionPubKeyHex,
                )
                val delegationMsg = PairingMessage.AuthorizeDelegation(
                    userId = identity.userId,
                    masterPublicKeyHex = identity.masterPublicKeyHex,
                    deviceCertificate = deviceCert,
                    deviceName = deviceName,
                    personalSyncSecretHex = personalSecret.toHexString(),
                    enrolledDevices = identityRepository.enrolledDevices.value,
                )
                return json.encodeToString(PairingMessage.serializer(), delegationMsg).encodeToByteArray()
            }

            withTimeout(timeout) {
                seam.incoming.takeWhile { !isSuccess && _state.value !is State.Failed }.collect { swatch ->
                    val text = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), text) }.getOrNull()
                    if (msg == null) {
                        return@collect
                    }
                    when (msg) {
                        is PairingMessage.EnrollingHello -> {
                            _state.value = State.EnrollingDeviceDiscovered(
                                rendezvousToken = token,
                                deviceSigningPubKeyHex = msg.deviceSigningPublicKeyHex,
                                deviceEncryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                                deviceFingerprint = msg.deviceFingerprint,
                                sasCode = msg.sasCode,
                                deviceName = msg.deviceName,
                            )
                            _state.value = State.Authorizing(token)
                            val delegationBytes = buildDelegation(
                                signingPubKeyHex = msg.deviceSigningPublicKeyHex,
                                encryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                            )
                            _state.value = State.WaitingForAck(token)
                            try {
                                seam.broadcast(delegationBytes)
                            } catch (e: Exception) {
                            }
                        }
                        is PairingMessage.DelegationAck -> {
                            if (msg.success) {
                                isSuccess = true
                                onEnsurePersonalSyncRoomActive?.invoke()
                                _state.value = State.Completed
                            } else {
                                _state.value = State.Failed("Delegation rejected by enrolling device: ${msg.message}")
                            }
                        }
                        else -> {
                        }
                    }
                }
            }
            isSuccess
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException && isSuccess) {
                isSuccess
            } else if (e is kotlinx.coroutines.TimeoutCancellationException) {
                _state.value = State.Failed("Pairing timed out after $timeout")
                false
            } else if (e is kotlinx.coroutines.CancellationException) {
                if (_state.value !is State.Completed) {
                    _state.value = State.Cancelled
                }
                false
            } else {
                _state.value = State.Failed(e.message ?: "Pairing join error")
                false
            }
        } finally {
            seam.close(CloseReason.Normal)
            activeSeam = null
        }
    }

    override fun close() {
        if (_state.value !is State.Completed && _state.value !is State.Failed && _state.value !is State.Idle) {
            _state.value = State.Cancelled
        }
        joiningJob?.cancel()
        joiningJob = null
        activeSeam = null
    }
}
