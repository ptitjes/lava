package io.github.ptitjes.lava.core.repository

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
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
import kotlin.time.Duration.Companion.seconds

public class DevicePairingJoiner(
    private val loom: Loom,
    private val identityRepository: IdentityRepository,
    private val onEnsurePersonalSyncRoomActive: (suspend () -> Unit)? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    parentScope: CoroutineScope? = null,
) : DevicePairingSession {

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

    private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
    override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

    private val parentJob = parentScope?.coroutineContext?.get(Job)
    private var joiningJob: Job? = null
    private var activeSeam: Seam? = null
    private var pendingConfirmationDeferred: CompletableDeferred<String?>? = null

    @OptIn(ExperimentalStdlibApi::class)
    public fun startJoining(pairingUri: String): DevicePairingSession {
        val payload = LavaRendezvous.parsePairingUri(pairingUri)
        if (payload == null) {
            _sessionState.value = DevicePairingState.Failed("Invalid pairing URI format")
            return this
        }
        return startJoining(payload)
    }

    @OptIn(ExperimentalStdlibApi::class)
    public fun startJoining(payload: PairingPayloadState): DevicePairingSession {
        close()
        val token = payload.rendezvousToken
        _sessionState.value = DevicePairingState.Connecting(token)

        val job = SupervisorJob(parentJob)
        joiningJob = job
        val confirmationDeferred = CompletableDeferred<String?>()
        pendingConfirmationDeferred = confirmationDeferred

        val joinScope = CoroutineScope(Dispatchers.Unconfined + job)

        joinScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val pattern = LavaRendezvous.createPairingPattern(
                sessionName = "lava:pairing:$token",
                rendezvousToken = token,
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

            if (!isActive || _sessionState.value is DevicePairingState.Cancelled) {
                return@launch
            }

            _sessionState.value = DevicePairingState.WaitingForEnrollingDevice(token)

            try {
                var helloHandled = false
                seam.incoming.takeWhile {
                    _sessionState.value !is DevicePairingState.Completed &&
                        _sessionState.value !is DevicePairingState.Failed &&
                        _sessionState.value !is DevicePairingState.Cancelled
                }.collect { swatch ->
                    val text = swatch.decodeToString()
                    val msg = runCatching { json.decodeFromString(PairingMessage.serializer(), text) }.getOrNull()
                        ?: return@collect

                    when (msg) {
                        is PairingMessage.EnrollingHello -> {
                            if (helloHandled) return@collect
                            helloHandled = true
                            val targetDeviceName = msg.deviceName.ifBlank { "Secondary Device" }
                            _sessionState.value = DevicePairingState.WaitingForConfirmation(
                                rendezvousToken = token,
                                sasCode = msg.sasCode,
                                deviceFingerprint = msg.deviceFingerprint,
                                deviceName = targetDeviceName,
                                deviceSigningPubKeyHex = msg.deviceSigningPublicKeyHex,
                                deviceEncryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                            )

                            launch(start = CoroutineStart.UNDISPATCHED) {
                                // Wait for user or test confirmation
                                val customName = confirmationDeferred.await()
                                val finalDeviceName = customName?.takeIf { it.isNotBlank() } ?: targetDeviceName

                                _sessionState.value = DevicePairingState.Delegating(token)

                                val certState = identityRepository.createDeviceCertificate(
                                    deviceSigningPubKeyHex = msg.deviceSigningPublicKeyHex,
                                    deviceEncryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                                    deviceName = finalDeviceName,
                                )
                                identityRepository.enrollDevice(
                                    deviceName = finalDeviceName,
                                    signingPubKeyHex = msg.deviceSigningPublicKeyHex,
                                    encryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                                    signatureHex = certState.signatureHex,
                                )
                                val identity = identityRepository.getOrCreateIdentity()
                                val personalSecret = identityRepository.getPersonalSyncSecret()
                                val deviceCert = identityRepository.issueCertificateForDevice(
                                    signingPubKeyHex = msg.deviceSigningPublicKeyHex,
                                    encryptionPubKeyHex = msg.deviceEncryptionPublicKeyHex,
                                )
                                val delegationMsg = PairingMessage.AuthorizeDelegation(
                                    userId = identity.userId,
                                    masterPublicKeyHex = identity.masterPublicKeyHex,
                                    deviceCertificate = deviceCert,
                                    deviceName = finalDeviceName,
                                    personalSyncSecretHex = personalSecret.toHexString(),
                                    enrolledDevices = identityRepository.enrolledDevices.value,
                                )
                                val delegationBytes = json.encodeToString(PairingMessage.serializer(), delegationMsg).encodeToByteArray()

                                try {
                                    seam.broadcast(delegationBytes)
                                } catch (_: Exception) {
                                }
                            }
                        }
                        is PairingMessage.DelegationAck -> {
                            if (msg.success) {
                                onEnsurePersonalSyncRoomActive?.invoke()
                                _sessionState.value = DevicePairingState.Completed
                            } else {
                                _sessionState.value = DevicePairingState.Failed("Delegation rejected by enrolling device: ${msg.message}")
                            }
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
                _sessionState.value = DevicePairingState.Failed(e.message ?: "Pairing join error")
            } finally {
                withContext(NonCancellable) {
                    runSuspendCatching { seam.close(CloseReason.Normal) }
                }
                activeSeam = null
            }
        }

        return this
    }

    override suspend fun confirmDelegation(customDeviceName: String?) {
        pendingConfirmationDeferred?.complete(customDeviceName)
    }

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun executeJoin(
        pairingUri: String,
        deviceName: String = "",
        timeout: Duration = 30.seconds,
    ): Boolean = withContext(dispatcher) {
        val payload = LavaRendezvous.parsePairingUri(pairingUri)
        if (payload == null) {
            _sessionState.value = DevicePairingState.Failed("Invalid pairing URI format")
            return@withContext false
        }
        executeJoin(payload, deviceName, timeout)
    }

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun executeJoin(
        payload: PairingPayloadState,
        deviceName: String = "",
        timeout: Duration = 30.seconds,
    ): Boolean = withContext(dispatcher) {
        startJoining(payload)

        val confirmationJob = launch {
            state.first { it is DevicePairingState.WaitingForConfirmation }
            confirmDelegation(deviceName.takeIf { it.isNotBlank() })
        }

        val result = awaitCompletion(timeout)
        confirmationJob.cancel()
        result.isSuccess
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
                        is DevicePairingState.Cancelled -> throw IllegalStateException("Pairing joiner session cancelled")
                        else -> Unit
                    }
                }
            } catch (t: TimeoutCancellationException) {
                throw IllegalStateException("Pairing joiner session timed out", t)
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
        pendingConfirmationDeferred?.cancel()
        pendingConfirmationDeferred = null
        joiningJob?.cancel()
        joiningJob = null
        activeSeam = null
    }
}
