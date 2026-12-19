@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.PairingMessage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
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
import kotlinx.coroutines.cancel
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam

@OptIn(ExperimentalStdlibApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<DevicePairingCoordinator>())
@Inject
public class LavaDevicePairingCoordinator(
    private val loom: Loom,
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : DevicePairingCoordinator, AutoCloseable {

    init {
        lifecycle.registerCloseable { close() }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override suspend fun generatePairingPayload(ttlSeconds: Long): PairingPayloadState =
        withContext(dispatcher) {
            val identity = identityStore.getOrCreateIdentity()
            val deviceIdentity = identityStore.getDeviceIdentity()
            val sealPubKey = identityStore.getDeviceSealPublicKey()
            val qr =
                PairingQRCode.generate(
                    rendezvousHint = identity.userId,
                    ttlMillis = ttlSeconds * 1000L,
                )
            val rawEphemeralPubKey = qr.parsed.decodePublicKeyBytes()
            val sas = ShortAuthenticationCode.from(rawEphemeralPubKey).display
            val fingerprint =
                rawEphemeralPubKey.toHexString().take(16).chunked(4).joinToString("-").uppercase()

            val uri =
                LavaRendezvous.formatPairingUri(
                    rendezvousToken = qr.parsed.rendezvous,
                    publicKeyHex = identity.masterPublicKeyHex,
                    expiresAt = qr.parsed.expiresAtMillis,
                    deviceFingerprint = fingerprint,
                    sasCode = sas,
                )

            PairingPayloadState(
                rendezvousToken = qr.parsed.rendezvous,
                masterPublicKeyHex = identity.masterPublicKeyHex,
                sasCode = sas,
                expiresAt = qr.parsed.expiresAtMillis,
                pairingUri = uri,
                ephemeralPublicKeyHex = qr.parsed.ephemeralPublicKeyBase32,
                deviceFingerprint = fingerprint,
                deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                deviceEncryptionPublicKeyHex = sealPubKey.encoded().toHexString(),
            )
        }

    override suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession {
        val session =
            CoordinatorPairingHoster(
                loom = loom,
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                dispatcher = dispatcher,
                json = json,
                parentScope = scope,
            )
        return session.startHosting(payload)
    }

    override suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession {
        val session =
            CoordinatorPairingJoiner(
                loom = loom,
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                dispatcher = dispatcher,
                json = json,
                parentScope = scope,
            )
        return session.startJoining(payload)
    }

    override suspend fun createPairingJoinerSession(
        pairingUri: String,
        deviceName: String,
    ): DevicePairingSession {
        val payload = LavaRendezvous.parsePairingUri(pairingUri)
        if (payload == null) {
            val failedSession =
                object : DevicePairingSession {
                    private val _state =
                        MutableStateFlow<DevicePairingState>(
                            DevicePairingState.Failed("Invalid pairing URI format"),
                        )
                    override val state: StateFlow<DevicePairingState> = _state.asStateFlow()

                    override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
                        Result.failure(IllegalArgumentException("Invalid pairing URI format"))

                    override fun close() {
                        // No-op for failed session with no allocated resources.
                    }
                }
            return failedSession
        }
        return createPairingJoinerSession(payload)
    }

    override suspend fun executeHost(
        payload: PairingPayloadState,
        onPairingCompleted: (suspend () -> Unit)?,
    ): AutoCloseable {
        val session = startPairingHostSession(payload)
        val completionJob = scope.launch {
            session.state.first { it is DevicePairingState.Completed }
            onPairingCompleted?.invoke()
        }
        return AutoCloseable {
            completionJob.cancel()
            session.close()
        }
    }

    override suspend fun executeJoin(pairingUri: String, deviceName: String): Boolean =
        withContext(dispatcher) {
            val session = createPairingJoinerSession(pairingUri)
            try {
                val completed =
                    withTimeoutOrNull(15.seconds) {
                        val st =
                            session.state.first {
                                it is DevicePairingState.WaitingForConfirmation ||
                                    it is DevicePairingState.Completed ||
                                    it is DevicePairingState.Failed ||
                                    it is DevicePairingState.Cancelled
                            }
                        if (st is DevicePairingState.WaitingForConfirmation) {
                            session.confirmDelegation(deviceName)
                            val nextSt =
                                session.state.first {
                                    it is DevicePairingState.Completed ||
                                        it is DevicePairingState.Failed ||
                                        it is DevicePairingState.Cancelled
                                }
                            nextSt is DevicePairingState.Completed
                        } else {
                            st is DevicePairingState.Completed
                        }
                    } ?: false
                completed
            } finally {
                session.close()
            }
        }

    override fun close() {
        scope.cancel()
    }

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private class CoordinatorPairingHoster(
        private val loom: Loom,
        private val identityStore: IdentityStore,
        private val deviceRegistryStore: DeviceRegistryStore,
        private val dispatcher: CoroutineDispatcher,
        private val json: Json,
        parentScope: CoroutineScope,
    ) : DevicePairingSession {

        private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
        override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

        private val parentJob = parentScope.coroutineContext[Job]
        private var hostingJob: Job? = null
        private var activeSeam: Seam? = null

        fun startHosting(payload: PairingPayloadState): DevicePairingSession {
            close()
            _sessionState.value = DevicePairingState.Advertising(payload)

            val job = SupervisorJob(parentJob)
            hostingJob = job
            val hostScope = CoroutineScope(dispatcher + job)

            hostScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val pattern =
                    LavaRendezvous.createPairingPattern(
                        sessionName = "lava:pairing:${payload.rendezvousToken}",
                        rendezvousToken = payload.rendezvousToken,
                    )
                val seam =
                    try {
                        loom.weave(Rendezvous.New(pattern)).also {
                            activeSeam = it
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        _sessionState.value =
                            DevicePairingState.Failed(e.message ?: "Failed to weave pairing seam")
                        return@launch
                    }

                withContext(dispatcher) {
                    try {
                        val localIdentity = identityStore.getOrCreateIdentity()
                        val deviceIdentity = identityStore.getDeviceIdentity()
                        val sealPubKey = identityStore.getDeviceSealPublicKey()
                        val pairingDeviceKey = identityStore.getOrCreatePairingDeviceKey()
                        val currentDeviceName = deviceRegistryStore.getCurrentDeviceName()
                        val hello =
                            PairingMessage.EnrollingHello(
                                deviceSigningPublicKeyHex = pairingDeviceKey.id.value,
                                deviceEncryptionPublicKeyHex = sealPubKey.encoded().toHexString(),
                                ephemeralPublicKeyHex = payload.ephemeralPublicKeyHex,
                                deviceFingerprint = payload.deviceFingerprint,
                                sasCode = payload.sasCode,
                                deviceName = currentDeviceName,
                                transportDeviceDidKey = deviceIdentity.didKey.value,
                            )
                        val helloBytes =
                            json
                                .encodeToString(PairingMessage.serializer(), hello)
                                .encodeToByteArray()

                        var announcementJob: Job? = null

                        announcementJob =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                launch(start = CoroutineStart.UNDISPATCHED) {
                                    seam.peers.collect { peers ->
                                        if (
                                            peers.size > 1 &&
                                                _sessionState.value is
                                                    DevicePairingState.Advertising
                                        ) {
                                            runSuspendCatching { seam.broadcast(helloBytes) }
                                        }
                                    }
                                }
                                while (
                                    isActive &&
                                        _sessionState.value is DevicePairingState.Advertising
                                ) {
                                    runSuspendCatching { seam.broadcast(helloBytes) }
                                    delay(50.milliseconds)
                                }
                            }

                        seam.incoming
                            .takeWhile {
                                _sessionState.value !is DevicePairingState.Completed &&
                                    _sessionState.value !is DevicePairingState.Failed &&
                                    _sessionState.value !is DevicePairingState.Cancelled
                            }
                            .collect { swatch ->
                                val rawText = swatch.decodeToString()
                                val msg =
                                    runCatching {
                                        json.decodeFromString(PairingMessage.serializer(), rawText)
                                    }
                                        .getOrNull() ?: return@collect

                                when (msg) {
                                    is PairingMessage.AuthorizeDelegation -> {
                                        _sessionState.value =
                                            DevicePairingState.Delegating(payload.rendezvousToken)
                                        if (!msg.personalSyncSecretHex.isNullOrBlank()) {
                                            val secretBytes =
                                                msg.personalSyncSecretHex
                                                    .chunked(2)
                                                    .map { it.toInt(16).toByte() }
                                                    .toByteArray()
                                            identityStore.setPersonalSyncSecret(secretBytes)
                                        }

                                        val adopted =
                                            identityStore.adoptPersonaStatements(
                                                msg.personaStatementsWireHex,
                                            )

                                        if (adopted) {
                                            val didKey =
                                                identityStore.getDeviceIdentity().didKey.value
                                            val sealPubHex =
                                                identityStore
                                                    .getDeviceSealPublicKey()
                                                    .encoded()
                                                    .toHexString()
                                            if (msg.deviceName.isNotBlank()) {
                                                deviceRegistryStore.enrollDevice(
                                                    deviceName = msg.deviceName,
                                                    signingPubKeyHex = didKey,
                                                    encryptionPubKeyHex = sealPubHex,
                                                )
                                            }
                                            for (dev in msg.enrolledDevices) {
                                                deviceRegistryStore.enrollDevice(
                                                    EnrolledDevice(
                                                        deviceId = dev.deviceId,
                                                        deviceName = dev.deviceName,
                                                        deviceDidKey = dev.deviceDidKey,
                                                        deviceSigningPublicKeyHex =
                                                            dev.deviceSigningPublicKeyHex,
                                                        deviceEncryptionPublicKeyHex =
                                                            dev.deviceEncryptionPublicKeyHex,
                                                        enrolledAt = dev.enrolledAt,
                                                        isRevoked = dev.isRevoked,
                                                        signatureHex = dev.signatureHex,
                                                    ),
                                                )
                                            }
                                            _sessionState.value = DevicePairingState.Completed
                                        } else {
                                            _sessionState.value =
                                                DevicePairingState.Failed(
                                                    "Failed to import delegated identity",
                                                )
                                        }

                                        val ack = PairingMessage.DelegationAck(success = adopted)
                                        val ackBytes =
                                            json
                                                .encodeToString(PairingMessage.serializer(), ack)
                                                .encodeToByteArray()

                                        repeat(3) {
                                            runSuspendCatching { seam.broadcast(ackBytes) }
                                            delay(100.milliseconds)
                                        }

                                        delay(300.milliseconds)
                                        announcementJob.cancel()
                                    }
                                    else -> {}
                                }
                            }
                    } catch (c: CancellationException) {
                        if (_sessionState.value !is DevicePairingState.Completed) {
                            _sessionState.value = DevicePairingState.Cancelled
                        }
                        throw c
                    } catch (e: Exception) {
                        _sessionState.value =
                            DevicePairingState.Failed(e.message ?: "Pairing host error")
                    } finally {
                        withContext(NonCancellable) {
                            runSuspendCatching { seam.close(CloseReason.Normal) }
                        }
                        activeSeam = null
                    }
                }
            }

            return this
        }

        override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
            withContext(dispatcher) {
                try {
                    withTimeout(timeout) {
                        val terminal = state.first {
                            it is DevicePairingState.Completed ||
                                it is DevicePairingState.Failed ||
                                it is DevicePairingState.Cancelled
                        }
                        when (terminal) {
                            is DevicePairingState.Completed -> Result.success(Unit)
                            is DevicePairingState.Failed ->
                                Result.failure(IllegalStateException(terminal.message))
                            is DevicePairingState.Cancelled ->
                                Result.failure(CancellationException("Pairing session cancelled"))
                            else ->
                                Result.failure(IllegalStateException("Unexpected state $terminal"))
                        }
                    }
                } catch (t: TimeoutCancellationException) {
                    Result.failure(t)
                }
            }

        override fun close() {
            hostingJob?.cancel()
            hostingJob = null
            activeSeam = null
            if (
                _sessionState.value !is DevicePairingState.Completed &&
                    _sessionState.value !is DevicePairingState.Failed
            ) {
                _sessionState.value = DevicePairingState.Cancelled
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private class CoordinatorPairingJoiner(
        private val loom: Loom,
        private val identityStore: IdentityStore,
        private val deviceRegistryStore: DeviceRegistryStore,
        private val dispatcher: CoroutineDispatcher,
        private val json: Json,
        parentScope: CoroutineScope,
    ) : DevicePairingSession {

        private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
        override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

        private val parentJob = parentScope.coroutineContext[Job]
        private var joiningJob: Job? = null
        private var activeSeam: Seam? = null
        private var pendingConfirmationDeferred: CompletableDeferred<String?>? = null

        fun startJoining(payload: PairingPayloadState): DevicePairingSession {
            close()
            val token = payload.rendezvousToken
            _sessionState.value = DevicePairingState.Connecting(token)

            val job = SupervisorJob(parentJob)
            joiningJob = job
            val confirmationDeferred = CompletableDeferred<String?>()
            pendingConfirmationDeferred = confirmationDeferred

            val joinScope = CoroutineScope(dispatcher + job)

            joinScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val pattern =
                    LavaRendezvous.createPairingPattern(
                        sessionName = "lava:pairing:$token",
                        rendezvousToken = token,
                    )
                val seam =
                    try {
                        loom.weave(Rendezvous.New(pattern)).also {
                            activeSeam = it
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        _sessionState.value =
                            DevicePairingState.Failed(e.message ?: "Failed to weave pairing seam")
                        return@launch
                    }

                if (!isActive || _sessionState.value is DevicePairingState.Cancelled) {
                    return@launch
                }

                _sessionState.value = DevicePairingState.WaitingForEnrollingDevice(token)

                withContext(dispatcher) {
                    val discoveredHelloDeferred =
                        CompletableDeferred<PairingMessage.EnrollingHello>()
                    var delegationJob: Job? = null
                    try {
                        delegationJob = launch {
                            val chosenDeviceName = confirmationDeferred.await()
                            val hello = discoveredHelloDeferred.await()
                            val effectiveDeviceName =
                                if (chosenDeviceName.isNullOrBlank()) hello.deviceName
                                else chosenDeviceName

                            _sessionState.value = DevicePairingState.Delegating(token)

                            val identity = identityStore.getOrCreateIdentity()
                            val personalSecret = identityStore.getPersonalSyncSecret()
                            val persona = identityStore.getActivePersona()
                            val personaStore = identityStore.getPersonaStore()
                            val statementsWireHex =
                                if (persona != null) {
                                    val targetDidKey =
                                        us.tractat.kuilt.identity.DidKey.parse(
                                            hello.deviceSigningPublicKeyHex,
                                        )
                                    val sealingKey =
                                        us.tractat.kuilt.identity.PersonaSealingKey(
                                            targetDidKey.compressedPoint(),
                                        )
                                    personaStore.endorse(
                                        persona = persona.id,
                                        by = persona.key,
                                        key = targetDidKey,
                                        sealingKey = sealingKey,
                                        rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
                                    )
                                    val graph = checkNotNull(personaStore.graph(persona.id))
                                    graph.statements.map { it.wire.toHexString() }
                                } else {
                                    emptyList<String>()
                                }

                            deviceRegistryStore.enrollDevice(
                                deviceName = effectiveDeviceName,
                                signingPubKeyHex =
                                    hello.transportDeviceDidKey ?: hello.deviceSigningPublicKeyHex,
                                encryptionPubKeyHex = hello.deviceEncryptionPublicKeyHex,
                            )

                            val enrolledList = deviceRegistryStore.enrolledDevices.value

                            val authMsg =
                                PairingMessage.AuthorizeDelegation(
                                    userId = identity.userId,
                                    personaStatementsWireHex = statementsWireHex,
                                    deviceName = effectiveDeviceName,
                                    personalSyncSecretHex = personalSecret.toHexString(),
                                    enrolledDevices = enrolledList,
                                )

                            val authBytes =
                                json
                                    .encodeToString(PairingMessage.serializer(), authMsg)
                                    .encodeToByteArray()

                            launch(start = CoroutineStart.UNDISPATCHED) {
                                seam.peers.collect { peers ->
                                    if (
                                        peers.size > 1 &&
                                            _sessionState.value is DevicePairingState.Delegating
                                    ) {
                                        runSuspendCatching { seam.broadcast(authBytes) }
                                    }
                                }
                            }
                            while (
                                isActive && _sessionState.value is DevicePairingState.Delegating
                            ) {
                                runSuspendCatching { seam.broadcast(authBytes) }
                                delay(50.milliseconds)
                            }
                        }

                        seam.incoming
                            .takeWhile {
                                _sessionState.value !is DevicePairingState.Completed &&
                                    _sessionState.value !is DevicePairingState.Failed &&
                                    _sessionState.value !is DevicePairingState.Cancelled
                            }
                            .collect { swatch ->
                                val rawText = swatch.decodeToString()
                                val msg =
                                    runCatching {
                                        json.decodeFromString(PairingMessage.serializer(), rawText)
                                    }
                                        .getOrNull() ?: return@collect

                                when (msg) {
                                    is PairingMessage.EnrollingHello -> {
                                        if (discoveredHelloDeferred.isCompleted) {
                                            return@collect
                                        }

                                        val expectedSas = payload.sasCode
                                        val expectedFingerprint = payload.deviceFingerprint

                                        if (
                                            msg.sasCode != expectedSas ||
                                                msg.deviceFingerprint != expectedFingerprint
                                        ) {
                                            _sessionState.value =
                                                DevicePairingState.Failed(
                                                    "SAS code or device fingerprint mismatch",
                                                )
                                            discoveredHelloDeferred.cancel()
                                            return@collect
                                        }

                                        if (
                                            _sessionState.value is
                                                DevicePairingState.WaitingForEnrollingDevice ||
                                                _sessionState.value is DevicePairingState.Connecting
                                        ) {
                                            _sessionState.value =
                                                DevicePairingState.WaitingForConfirmation(
                                                    rendezvousToken = token,
                                                    sasCode = msg.sasCode,
                                                    deviceFingerprint = msg.deviceFingerprint,
                                                    deviceName = msg.deviceName,
                                                    deviceSigningPubKeyHex =
                                                        msg.deviceSigningPublicKeyHex,
                                                    deviceEncryptionPubKeyHex =
                                                        msg.deviceEncryptionPublicKeyHex,
                                                )
                                        }
                                        discoveredHelloDeferred.complete(msg)
                                    }

                                    is PairingMessage.DelegationAck -> {
                                        if (msg.success) {
                                            _sessionState.value = DevicePairingState.Completed
                                        } else {
                                            _sessionState.value =
                                                DevicePairingState.Failed(
                                                    "Host rejected delegation",
                                                )
                                        }
                                        delegationJob.cancel()
                                    }
                                    is PairingMessage.AuthorizeDelegation -> {}
                                }
                            }
                    } catch (c: CancellationException) {
                        if (_sessionState.value !is DevicePairingState.Completed) {
                            _sessionState.value = DevicePairingState.Cancelled
                        }
                        throw c
                    } catch (e: Exception) {
                        _sessionState.value =
                            DevicePairingState.Failed(e.message ?: "Pairing joiner error")
                    } finally {
                        delegationJob?.cancel()
                        discoveredHelloDeferred.cancel()
                        withContext(NonCancellable) {
                            runSuspendCatching { seam.close(CloseReason.Normal) }
                        }
                        activeSeam = null
                    }
                }
            }

            return this
        }

        override suspend fun confirmDelegation(customDeviceName: String?) {
            pendingConfirmationDeferred?.complete(customDeviceName)
        }

        override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
            withContext(dispatcher) {
                try {
                    withTimeout(timeout) {
                        val terminal = state.first {
                            it is DevicePairingState.Completed ||
                                it is DevicePairingState.Failed ||
                                it is DevicePairingState.Cancelled
                        }
                        when (terminal) {
                            is DevicePairingState.Completed -> Result.success(Unit)
                            is DevicePairingState.Failed ->
                                Result.failure(IllegalStateException(terminal.message))
                            is DevicePairingState.Cancelled ->
                                Result.failure(CancellationException("Pairing session cancelled"))
                            else ->
                                Result.failure(IllegalStateException("Unexpected state $terminal"))
                        }
                    }
                } catch (t: TimeoutCancellationException) {
                    Result.failure(t)
                }
            }

        override fun close() {
            joiningJob?.cancel()
            joiningJob = null
            activeSeam = null
            pendingConfirmationDeferred?.cancel()
            pendingConfirmationDeferred = null
            if (
                _sessionState.value !is DevicePairingState.Completed &&
                    _sessionState.value !is DevicePairingState.Failed
            ) {
                _sessionState.value = DevicePairingState.Cancelled
            }
        }
    }
}
