package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

public class DevicePairingHoster(
    private val loom: Loom,
    private val identityRepository: IdentityRepository,
    private val onEnsurePersonalSyncRoomActive: (suspend () -> Unit)? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    parentScope: CoroutineScope? = null,
) : DevicePairingSession {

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

    private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
    override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

    private val parentJob = parentScope?.coroutineContext?.get(Job)
    private var hostingJob: Job? = null
    private var activeSeam: Seam? = null

    @OptIn(ExperimentalStdlibApi::class)
    public fun startHosting(payload: PairingPayloadState): DevicePairingSession {
        close()
        _sessionState.value = DevicePairingState.Advertising(payload)

        val job = SupervisorJob(parentJob)
        hostingJob = job
        val hostScope = CoroutineScope(Dispatchers.Unconfined + job)

        hostScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val pattern = LavaRendezvous.createPairingPattern(
                sessionName = "lava:pairing:${payload.rendezvousToken}",
                rendezvousToken = payload.rendezvousToken,
            )
            val seam = try {
                loom.weave(Rendezvous.New(pattern)).also {
                    activeSeam = it
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _sessionState.value = DevicePairingState.Failed(e.message ?: "Failed to weave pairing seam")
                return@launch
            }

            try {
                val localDevice = identityRepository.getLocalDeviceKeyPair()
                val currentDeviceName = identityRepository.getCurrentDeviceName()
                val hello = PairingMessage.EnrollingHello(
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                    ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                    deviceFingerprint = payload.deviceFingerprint,
                    sasCode = payload.sasCode,
                    deviceName = currentDeviceName,
                )
                val helloBytes = json.encodeToString(PairingMessage.serializer(), hello).encodeToByteArray()

                var announcementJob: Job? = null
                var keepaliveJob: Job? = null

                // Unified announcement: broadcast on peer changes and with 1s keepalive
                announcementJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    seam.peers.collect { peers ->
                        if (peers.any { it != seam.selfId }) {
                            try {
                                seam.broadcast(helloBytes)
                            } catch (_: Exception) {
                            }
                        }
                    }
                }

                keepaliveJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    while (isActive) {
                        delay(1.seconds)
                        if (seam.peers.value.any { it != seam.selfId }) {
                            try {
                                seam.broadcast(helloBytes)
                            } catch (_: Exception) {
                            }
                        }
                    }
                }

                seam.incoming.takeWhile {
                    _sessionState.value !is DevicePairingState.Completed &&
                        _sessionState.value !is DevicePairingState.Failed &&
                        _sessionState.value !is DevicePairingState.Cancelled
                }.collect { swatch ->
                    val rawText = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), rawText) }.getOrNull()
                        ?: return@collect

                    when (msg) {
                        is PairingMessage.AuthorizeDelegation -> {
                            _sessionState.value = DevicePairingState.Delegating(payload.rendezvousToken)
                            if (!msg.personalSyncSecretHex.isNullOrBlank()) {
                                identityRepository.setPersonalSyncSecret(
                                    msg.personalSyncSecretHex.hexToByteArray()
                                )
                            }
                            val imported = identityRepository.importDelegatedIdentity(
                                masterPublicKeyHex = msg.masterPublicKeyHex,
                                deviceCertificate = msg.deviceCertificate,
                                deviceName = msg.deviceName,
                                enrolledDevices = msg.enrolledDevices,
                            )
                            if (imported) {
                                onEnsurePersonalSyncRoomActive?.invoke()
                                _sessionState.value = DevicePairingState.Completed
                            } else {
                                _sessionState.value = DevicePairingState.Failed("Failed to import delegated identity")
                            }

                            val ack = PairingMessage.DelegationAck(success = imported)
                            val ackBytes = json.encodeToString(PairingMessage.serializer(), ack).encodeToByteArray()

                            // Broadcast 3x ACK at 100ms intervals
                            repeat(3) {
                                try {
                                    seam.broadcast(ackBytes)
                                } catch (_: Exception) {
                                }
                                delay(100.milliseconds)
                            }

                            // Graceful seam drain delay prior to closing seam
                            delay(300.milliseconds)

                            announcementJob.cancel()
                            keepaliveJob.cancel()
                        }
                        else -> {
                        }
                    }
                }
            } catch (c: CancellationException) {
                if (_sessionState.value !is DevicePairingState.Completed) {
                    _sessionState.value = DevicePairingState.Cancelled
                }
                throw c
            } catch (e: Exception) {
                _sessionState.value = DevicePairingState.Failed(e.message ?: "Pairing host error")
            } finally {
                withContext(NonCancellable) {
                    runSuspendCatching { seam.close(CloseReason.Normal) }
                }
                activeSeam = null
            }
        }

        return this
    }

    public suspend fun start(
        payload: PairingPayloadState,
        onEnrollingDeviceDiscovered: (suspend (deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String) -> Unit)? = null,
        onPairingCompleted: (suspend () -> Unit)? = null,
    ): AutoCloseable {
        startHosting(payload)
        val completionScope = CoroutineScope(dispatcher + SupervisorJob(hostingJob ?: parentJob))
        val completionJob = completionScope.launch(start = CoroutineStart.UNDISPATCHED) {
            state.first { it is DevicePairingState.Completed }
            onPairingCompleted?.invoke()
        }
        return AutoCloseable {
            completionJob.cancel()
            close()
        }
    }

    override suspend fun awaitCompletion(timeout: Duration): Result<Unit> = withContext(dispatcher) {
        runSuspendCatching {
            try {
                withTimeout(timeout) {
                    val terminal = state.first {
                        it is DevicePairingState.Completed || it is DevicePairingState.Failed || it is DevicePairingState.Cancelled
                    }
                    when (terminal) {
                        is DevicePairingState.Completed -> Unit
                        is DevicePairingState.Failed -> throw IllegalStateException(terminal.message)
                        is DevicePairingState.Cancelled -> throw IllegalStateException("Pairing host session cancelled")
                        else -> Unit
                    }
                }
            } catch (t: TimeoutCancellationException) {
                throw IllegalStateException("Pairing host session timed out", t)
            }
        }
    }

    override fun close() {
        if (_sessionState.value !is DevicePairingState.Completed &&
            _sessionState.value !is DevicePairingState.Failed &&
            _sessionState.value !is DevicePairingState.Idle
        ) {
            _sessionState.value = DevicePairingState.Cancelled
        }
        hostingJob?.cancel()
        hostingJob = null
        activeSeam = null
    }
}
