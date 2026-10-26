package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import kotlin.time.Duration.Companion.milliseconds

public class DevicePairingHoster(
    private val loom: Loom,
    private val identityRepository: IdentityRepository,
    private val onEnsurePersonalSyncRoomActive: (suspend () -> Unit)? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) : AutoCloseable {

    public sealed interface State {
        public data object Idle : State
        public data class Advertising(val payload: PairingPayloadState) : State
        public data class DeviceDiscovered(
            val payload: PairingPayloadState,
            val deviceName: String,
            val signingPubKeyHex: String,
            val encryptionPubKeyHex: String,
        ) : State
        public data class Authorizing(val payload: PairingPayloadState) : State
        public data object Completed : State
        public data class Failed(val message: String) : State
        public data object Cancelled : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    public val state: StateFlow<State> = _state.asStateFlow()

    private var hostingJob: Job? = null
    private var activeSeam: Seam? = null

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun start(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: (suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit)? = null,
        onPairingCompleted: (suspend () -> Unit)? = null,
    ): AutoCloseable = withContext(dispatcher) {
        close()
        _state.value = State.Advertising(payload)

        val job = Job()
        hostingJob = job
        val hostScope = CoroutineScope(coroutineContext + SupervisorJob(job))

        hostScope.launch {
            val pattern = LavaRendezvous.createPairingPattern(
                sessionName = "lava:pairing:${payload.rendezvousToken}",
                rendezvousToken = payload.rendezvousToken,
            )
            val seam = try {
                loom.weave(Rendezvous.New(pattern)).also {
                    activeSeam = it
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.value = State.Failed(e.message ?: "Failed to weave pairing seam")
                return@launch
            }

            try {
                val localDevice = identityRepository.getLocalDeviceKeyPair()
                val hello = PairingMessage.EnrollingHello(
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                    ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                    deviceFingerprint = payload.deviceFingerprint,
                    sasCode = payload.sasCode,
                    deviceName = "Secondary Device",
                )
                val helloBytes = json.encodeToString(PairingMessage.serializer(), hello).encodeToByteArray()

                launch {
                    while (isActive) {
                        if (seam.peers.value.any { it != seam.selfId }) {
                            try {
                                seam.broadcast(helloBytes)
                            } catch (e: Exception) {
                            }
                        }
                        delay(500.milliseconds)
                    }
                }

                launch {
                    seam.peers.collect { peers ->
                        if (peers.any { it != seam.selfId }) {
                            try {
                                seam.broadcast(helloBytes)
                            } catch (e: Exception) {
                            }
                        }
                    }
                }

                seam.incoming.takeWhile { _state.value !is State.Completed && _state.value !is State.Failed }.collect { swatch ->
                    val rawText = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), rawText) }.getOrNull()
                    if (msg == null) {
                        return@collect
                    }
                    when (msg) {
                        is PairingMessage.EnrollingHello -> {
                            _state.value = State.DeviceDiscovered(
                                payload = payload,
                                deviceName = msg.deviceName,
                                signingPubKeyHex = msg.deviceSigningPublicKeyHex,
                                encryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                            )
                            onEnrollingDeviceDiscovered?.invoke(
                                msg.deviceName,
                                msg.deviceSigningPublicKeyHex,
                                msg.deviceEncryptionPublicKeyHex,
                            )
                        }
                        is PairingMessage.AuthorizeDelegation -> {
                            _state.value = State.Authorizing(payload)
                            val imported = identityRepository.importDelegatedIdentity(
                                masterPublicKeyHex = msg.masterPublicKeyHex,
                                deviceCertificate = msg.deviceCertificate,
                                deviceName = msg.deviceName,
                                enrolledDevices = msg.enrolledDevices,
                            )
                            if (!msg.personalSyncSecretHex.isNullOrBlank()) {
                                identityRepository.setPersonalSyncSecret(
                                    msg.personalSyncSecretHex.hexToByteArray()
                                )
                            }
                            val ack = PairingMessage.DelegationAck(success = imported)
                            val ackBytes = json.encodeToString(PairingMessage.serializer(), ack).encodeToByteArray()
                            repeat(3) {
                                try {
                                    seam.broadcast(ackBytes)
                                } catch (e: Exception) {
                                }
                                delay(50)
                            }
                            if (imported) {
                                onPairingCompleted?.invoke()
                                onEnsurePersonalSyncRoomActive?.invoke()
                                _state.value = State.Completed
                            } else {
                                _state.value = State.Failed("Failed to import delegated identity")
                            }
                        }
                        else -> {
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    if (_state.value !is State.Completed) {
                        _state.value = State.Cancelled
                    }
                    throw e
                }
                _state.value = State.Failed(e.message ?: "Pairing host error")
            } finally {
                seam.close(CloseReason.Normal)
                activeSeam = null
            }
        }

        AutoCloseable {
            close()
        }
    }

    override fun close() {
        if (_state.value !is State.Completed && _state.value !is State.Failed && _state.value !is State.Idle) {
            _state.value = State.Cancelled
        }
        hostingJob?.cancel()
        hostingJob = null
        activeSeam = null
    }
}
