@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
    "ReturnCount",
)

package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.SHA256
import dev.whyoleg.cryptography.random.CryptographyRandom
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.net.AuthorizeDelegationBody
import io.github.ptitjes.lava.core.net.AuthorizerHelloBody
import io.github.ptitjes.lava.core.net.EnrollingHelloBody
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.net.PairingMessage
import io.github.ptitjes.lava.core.net.TransferredRootKey
import io.github.ptitjes.lava.core.settings.DeviceProfileSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.PersonaDeviceKey
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.seal.SealPrivateKey

@OptIn(ExperimentalStdlibApi::class, ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<DevicePairingCoordinator>())
public class LavaDevicePairingCoordinator
private constructor(
    private val networkRoomManager: NetworkRoomManager,
    private val identityStore: IdentityStore,
    private val deviceRegistryStore: DeviceRegistryStore,
    private val keyManagementService: KeyManagementService?,
    private val accessPolicyStore: AccessPolicyStore?,
    private val treeStore: TreeStore?,
    private val settingsStore: SettingsStore?,
    private val dispatcher: CoroutineDispatcher,
    lifecycle: CoreLifecycle,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : DevicePairingCoordinator, AutoCloseable {

    @Inject
    public constructor(
        networkRoomManager: NetworkRoomManager,
        identityStore: IdentityStore,
        deviceRegistryStore: DeviceRegistryStore,
        keyManagementService: KeyManagementService,
        accessPolicyStore: AccessPolicyStore,
        treeStore: TreeStore,
        settingsStore: SettingsStore,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle,
    ) : this(
        networkRoomManager = networkRoomManager,
        identityStore = identityStore,
        deviceRegistryStore = deviceRegistryStore,
        keyManagementService = keyManagementService,
        accessPolicyStore = accessPolicyStore,
        treeStore = treeStore,
        settingsStore = settingsStore,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        marker = Unit,
    )

    public constructor(
        networkRoomManager: NetworkRoomManager,
        identityStore: IdentityStore,
        deviceRegistryStore: DeviceRegistryStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        networkRoomManager = networkRoomManager,
        identityStore = identityStore,
        deviceRegistryStore = deviceRegistryStore,
        keyManagementService = null,
        accessPolicyStore = null,
        treeStore = null,
        settingsStore = null,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        marker = Unit,
    )

    init {
        lifecycle.registerCloseable { close() }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val pendingEphemeralKeyPairs = AtomicReference<Map<String, ECDH.KeyPair>>(emptyMap())

    override suspend fun generatePairingPayload(ttlSeconds: Long): PairingPayloadState =
        withContext(dispatcher) {
            val token = CryptographyRandom.nextBytes(16).toHexString()
            val ecdh = CryptographyProvider.Default.get(ECDH)
            val ephemeralKeyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()
            val rawEphemeralPubKey =
                ephemeralKeyPair.publicKey.encodeToByteArray(EC.PublicKey.Format.RAW)
            val ephemeralPubHex = rawEphemeralPubKey.toHexString()

            val digest = CryptographyProvider.Default.get(SHA256).hasher().hash(rawEphemeralPubKey)
            val sas = ShortAuthenticationCode.from(digest).display
            val fingerprint =
                digest.copyOfRange(0, 8).toHexString().chunked(4).joinToString("-").uppercase()
            val expiresAt = Clock.System.now().toEpochMilliseconds() + ttlSeconds * 1000L

            val uri =
                LavaRendezvous.formatPairingUri(
                    rendezvousToken = token,
                    publicKeyHex = ephemeralPubHex,
                    expiresAt = expiresAt,
                    deviceFingerprint = fingerprint,
                    sasCode = sas,
                )

            pendingEphemeralKeyPairs.update { it + (token to ephemeralKeyPair) }

            PairingPayloadState(
                rendezvousToken = token,
                sasCode = sas,
                expiresAt = expiresAt,
                pairingUri = uri,
                ephemeralPublicKeyHex = ephemeralPubHex,
                deviceFingerprint = fingerprint,
            )
        }

    override suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession = startPairingHostSession(payload, deviceName = null)

    override suspend fun startPairingHostSession(
        payload: PairingPayloadState,
        deviceName: String?,
    ): DevicePairingSession {
        val ephKeyPair =
            checkNotNull(pendingEphemeralKeyPairs.load()[payload.rendezvousToken]) {
                "No pending ephemeral ECDH keypair for pairing token ${payload.rendezvousToken}; " +
                    "call generatePairingPayload first"
            }
        val session =
            CoordinatorPairingHoster(
                networkRoomManager = networkRoomManager,
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                keyManagementService = keyManagementService,
                treeStore = treeStore,
                settingsStore = settingsStore,
                dispatcher = dispatcher,
                json = json,
                parentScope = scope,
                hostEphemeralKeyPair = ephKeyPair,
                onSessionFinished = { token ->
                    pendingEphemeralKeyPairs.update { it - token }
                },
            )
        return session.startHosting(payload, deviceName)
    }

    override suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession {
        val session =
            CoordinatorPairingJoiner(
                networkRoomManager = networkRoomManager,
                identityStore = identityStore,
                deviceRegistryStore = deviceRegistryStore,
                keyManagementService = keyManagementService,
                accessPolicyStore = accessPolicyStore,
                treeStore = treeStore,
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
            return object : DevicePairingSession {
                private val _state =
                    MutableStateFlow<DevicePairingState>(
                        DevicePairingState.Failed("Invalid pairing URI format"),
                    )
                override val state: StateFlow<DevicePairingState> = _state.asStateFlow()

                override suspend fun awaitCompletion(timeout: Duration): Result<Unit> =
                    Result.failure(IllegalArgumentException("Invalid pairing URI format"))

                override fun close() {
                    // Nothing to release for an invalid-URI failed session.
                }
            }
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

    /**
     * Enrolling device (new device joining an existing Persona).
     *
     * Opens an Ephemeral Room (`ActAs.Ephemeral`), completes QR-pinned P-256 ECDH with the
     * authorizing device, allocates a fresh [PersonaDeviceKey] and [SealPrivateKey] in memory,
     * sends its signed [DeviceSealAnnouncement] encrypted under the ECDH shared secret, and adopts
     * the endorsed Persona only upon receiving [PairingMessage.AuthorizeDelegation]. Aborting at
     * any stage before adoption discards the pending key and leaves zero durable persona records.
     */
    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private class CoordinatorPairingHoster(
        private val networkRoomManager: NetworkRoomManager,
        private val identityStore: IdentityStore,
        private val deviceRegistryStore: DeviceRegistryStore,
        private val keyManagementService: KeyManagementService?,
        private val treeStore: TreeStore?,
        private val settingsStore: SettingsStore?,
        private val dispatcher: CoroutineDispatcher,
        private val json: Json,
        parentScope: CoroutineScope,
        private val hostEphemeralKeyPair: ECDH.KeyPair,
        private val onSessionFinished: (String) -> Unit,
    ) : DevicePairingSession {

        private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
        override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

        private val parentJob = parentScope.coroutineContext[Job]
        private var hostingJob: Job? = null
        private val localDeviceNameRef = AtomicReference("Lava Device")

        override fun updateLocalDeviceName(name: String) {
            if (name.isNotBlank()) {
                localDeviceNameRef.store(name)
            }
        }

        fun startHosting(
            payload: PairingPayloadState,
            initialDeviceName: String?,
        ): DevicePairingSession {
            close()
            if (!initialDeviceName.isNullOrBlank()) {
                localDeviceNameRef.store(initialDeviceName)
            }
            _sessionState.value = DevicePairingState.Advertising(payload)

            val token = payload.rendezvousToken
            val channelId = "lava:pairing:$token"
            val job = SupervisorJob(parentJob)
            hostingJob = job
            val hostScope = CoroutineScope(dispatcher + job)

            hostScope.launch(start = CoroutineStart.UNDISPATCHED) {
                var allocatedPersonaKey: PersonaDeviceKey? = null
                var roomOpened = false
                try {
                    val resolvedInitialName =
                        initialDeviceName?.takeIf { it.isNotBlank() }
                            ?: if (identityStore.hasPersistedIdentity()) {
                                deviceRegistryStore.getCurrentDeviceName()
                            } else {
                                settingsStore
                                    ?.slice(
                                        DeviceProfileSettings.Key,
                                        SettingsScope.CurrentDevice,
                                    )
                                    ?.state
                                    ?.value
                                    ?.deviceName
                                    ?.takeIf { it.isNotBlank() } ?: "Lava Device"
                            }
                    localDeviceNameRef.store(resolvedInitialName)

                    roomOpened = true
                    val roomHandle =
                        networkRoomManager.openEphemeralRoom(
                            channelId = channelId,
                            roomKey = token,
                        )
                    val pairingSeam = roomHandle.muxSeam.channel(0x00.toByte())

                    var sharedSecret: ByteArray? = null
                    var sealPrivateKey: SealPrivateKey? = null
                    var helloBroadcastJob: Job? = null
                    var incomingJob: Job? = null

                    incomingJob = launch {
                        pairingSeam.incoming.collect { swatch ->
                            val rawText = swatch.toByteArray().decodeToString()
                            val msg =
                                runCatching {
                                    json.decodeFromString(PairingMessage.serializer(), rawText)
                                }
                                    .getOrNull() ?: return@collect

                            when (msg) {
                                is PairingMessage.AuthorizerHello -> {
                                    if (sharedSecret != null) return@collect

                                    val secret =
                                        runSuspendCatching {
                                            deriveEcdhSharedSecret(
                                                hostEphemeralKeyPair.privateKey,
                                                msg.ephemeralPublicKeyHex.hexToByteArray(),
                                            )
                                        }
                                            .getOrNull() ?: return@collect

                                    val authorizerBody =
                                        runSuspendCatching {
                                            val plain =
                                                PairingProtocol.decryptPayload(
                                                    secret,
                                                    msg.encryptedBodyHex.hexToByteArray(),
                                                )
                                            json.decodeFromString(
                                                AuthorizerHelloBody.serializer(),
                                                plain.decodeToString(),
                                            )
                                        }
                                            .getOrNull() ?: return@collect

                                    val targetPersonaId =
                                        PersonaId.parse(authorizerBody.personaId) ?: return@collect

                                    val ecdhSas = PairingProtocol.deriveSas(secret).display
                                    val personaKey = identityStore.getOrCreatePairingDeviceKey()
                                    allocatedPersonaKey = personaKey
                                    val sealPriv = SealPrivateKey.generate()
                                    sealPrivateKey = sealPriv
                                    val sealPub = sealPriv.publicKey
                                    val friendlyName =
                                        localDeviceNameRef.load().ifBlank { "Lava Device" }
                                    val transportDidKey = identityStore.getTransportDeviceDidKey()
                                    val announcement =
                                        DeviceSealAnnouncement.create(
                                            deviceKey = personaKey,
                                            personaId = targetPersonaId,
                                            sealPublicKey = sealPub,
                                            friendlyName = friendlyName,
                                        )

                                    val helloBody =
                                        EnrollingHelloBody(
                                            didKey = personaKey.id.value,
                                            personaSealingKeyHex =
                                                personaKey.sealingKey
                                                    .compressedPoint()
                                                    .toHexString(),
                                            sealPublicKeyHex = sealPub.encoded().toHexString(),
                                            deviceSealAnnouncement = announcement,
                                            deviceFingerprint = payload.deviceFingerprint,
                                            sasCode = ecdhSas,
                                            deviceName = friendlyName,
                                            transportDeviceDidKey = transportDidKey,
                                        )
                                    val encryptedHello =
                                        PairingProtocol.encryptPayload(
                                            secret,
                                            json
                                                .encodeToString(
                                                    EnrollingHelloBody.serializer(),
                                                    helloBody,
                                                )
                                                .encodeToByteArray(),
                                        )
                                    val helloFrame =
                                        json
                                            .encodeToString(
                                                PairingMessage.serializer(),
                                                PairingMessage.EnrollingHello(
                                                    encryptedBodyHex = encryptedHello.toHexString(),
                                                ),
                                            )
                                            .encodeToByteArray()

                                    sharedSecret = secret
                                    _sessionState.value =
                                        DevicePairingState.WaitingForConfirmation(
                                            rendezvousToken = token,
                                            sasCode = ecdhSas,
                                            deviceFingerprint = payload.deviceFingerprint,
                                            deviceName = friendlyName,
                                            deviceSigningPubKeyHex = personaKey.id.value,
                                            deviceEncryptionPubKeyHex =
                                                sealPub.encoded().toHexString(),
                                        )

                                    helloBroadcastJob =
                                        hostScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            while (
                                                isActive &&
                                                    (_sessionState.value is
                                                        DevicePairingState.Advertising ||
                                                        _sessionState.value is
                                                            DevicePairingState.WaitingForConfirmation)
                                            ) {
                                                runSuspendCatching {
                                                    pairingSeam.broadcast(helloFrame)
                                                }
                                                delay(100.milliseconds)
                                            }
                                        }
                                }

                                is PairingMessage.AuthorizeDelegation -> {
                                    val secret = sharedSecret ?: return@collect
                                    val personaKey = allocatedPersonaKey ?: return@collect
                                    val sealPriv = sealPrivateKey ?: return@collect

                                    val body =
                                        runSuspendCatching {
                                            val plain =
                                                PairingProtocol.decryptPayload(
                                                    secret,
                                                    msg.encryptedBodyHex.hexToByteArray(),
                                                )
                                            json.decodeFromString(
                                                AuthorizeDelegationBody.serializer(),
                                                plain.decodeToString(),
                                            )
                                        }
                                            .getOrNull()
                                            ?: run {
                                                _sessionState.value =
                                                    DevicePairingState.Failed(
                                                        "Failed to decrypt delegation payload",
                                                    )
                                                incomingJob?.cancel()
                                                return@collect
                                            }

                                    helloBroadcastJob?.cancel()
                                    _sessionState.value = DevicePairingState.Delegating(token)

                                    val effectiveName =
                                        body.deviceName.ifBlank { localDeviceNameRef.load() }
                                    val adopted =
                                        identityStore.adoptPairedPersona(
                                            personaKey = personaKey,
                                            statementsWireHex = body.personaStatementsWireHex,
                                            sealPrivateKey = sealPriv,
                                            friendlyName = effectiveName,
                                            personalSyncSecret =
                                                body.personalSyncSecretHex.hexToByteArray(),
                                            peerAnnouncements = body.deviceSealAnnouncements,
                                        )

                                    if (adopted) {
                                        for (rk in body.rootContentKeys) {
                                            val rId = RootId(rk.rootId)
                                            keyManagementService?.storeRootContentKey(
                                                rootId = rId,
                                                epoch = rk.epoch,
                                                key = rk.keyHex.hexToByteArray(),
                                            )
                                            if (
                                                treeStore != null &&
                                                    !rk.rootName.isNullOrBlank() &&
                                                    treeStore.roots.value.none {
                                                        it.rootId == rId
                                                    }
                                            ) {
                                                treeStore.createRoot(rk.rootName, rId)
                                                if (rk.isShared) {
                                                    treeStore.setRootShared(rId, true)
                                                }
                                            }
                                        }

                                        val transportDid = identityStore.getTransportDeviceDidKey()
                                        val ownAnnouncement =
                                            identityStore.getDeviceSealAnnouncement()
                                        val sealPubHex = sealPriv.publicKey.encoded().toHexString()
                                        if (effectiveName.isNotBlank()) {
                                            deviceRegistryStore.enrollDevice(
                                                EnrolledDevice(
                                                    deviceId = transportDid,
                                                    deviceName = effectiveName,
                                                    deviceDidKey = personaKey.id.value,
                                                    deviceSigningPublicKeyHex = personaKey.id.value,
                                                    deviceEncryptionPublicKeyHex = sealPubHex,
                                                    enrolledAt =
                                                        Clock.System.now().toEpochMilliseconds(),
                                                    isRevoked = false,
                                                    sealAnnouncement = ownAnnouncement,
                                                ),
                                            )
                                        }
                                        for (dev in body.enrolledDevices) {
                                            if (dev.deviceId != transportDid) {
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
                                                        sealAnnouncement = dev.sealAnnouncement,
                                                    ),
                                                )
                                            }
                                        }
                                        _sessionState.value = DevicePairingState.Completed
                                    } else {
                                        _sessionState.value =
                                            DevicePairingState.Failed(
                                                "Failed to verify or adopt PersonaGraph",
                                            )
                                    }

                                    val ack = PairingMessage.DelegationAck(success = adopted)
                                    val ackBytes =
                                        json
                                            .encodeToString(PairingMessage.serializer(), ack)
                                            .encodeToByteArray()

                                    repeat(3) {
                                        runSuspendCatching { pairingSeam.broadcast(ackBytes) }
                                        delay(100.milliseconds)
                                    }
                                    delay(300.milliseconds)
                                    incomingJob?.cancel()
                                }

                                is PairingMessage.PairingRejected -> {
                                    helloBroadcastJob?.cancel()
                                    _sessionState.value = DevicePairingState.Failed(msg.reason)
                                    incomingJob?.cancel()
                                }

                                else -> {}
                            }
                        }
                    }
                    incomingJob.join()
                    helloBroadcastJob?.cancel()
                } catch (c: CancellationException) {
                    if (_sessionState.value !is DevicePairingState.Completed) {
                        _sessionState.value = DevicePairingState.Cancelled
                    }
                    throw c
                } catch (e: Exception) {
                    _sessionState.value =
                        DevicePairingState.Failed(e.message ?: "Pairing host error")
                } finally {
                    if (_sessionState.value !is DevicePairingState.Completed) {
                        allocatedPersonaKey?.let { key ->
                            withContext(NonCancellable) {
                                runSuspendCatching {
                                    identityStore.discardPendingPairingDeviceKey(key)
                                }
                            }
                        }
                    }
                    if (roomOpened) {
                        withContext(NonCancellable) {
                            runSuspendCatching { networkRoomManager.closeRoom(channelId) }
                        }
                    }
                    onSessionFinished(token)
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
            if (
                _sessionState.value !is DevicePairingState.Completed &&
                    _sessionState.value !is DevicePairingState.Failed
            ) {
                _sessionState.value = DevicePairingState.Cancelled
            }
        }
    }

    /**
     * Authorizing device (existing trusted device endorsing a new device into the Persona).
     *
     * Pins the enrolling device's ephemeral P-256 ECDH public key from the scanned QR code, opens
     * the Ephemeral Room (`ActAs.Ephemeral`), computes the ECDH shared secret and visual SAS,
     * verifies the enrolling device's [DeviceSealAnnouncement], awaits SAS confirmation, calls
     * `PersonaStore.endorse(..., DeviceRank.Trusted)`, and transfers `PersonaGraph.statements`,
     * `PersonalSyncSecret`, active `Root Content Key`s, and `DeviceSealAnnouncement`s encrypted
     * under the ECDH shared secret.
     */
    @Suppress("TooGenericExceptionCaught", "LongMethod")
    private class CoordinatorPairingJoiner(
        private val networkRoomManager: NetworkRoomManager,
        private val identityStore: IdentityStore,
        private val deviceRegistryStore: DeviceRegistryStore,
        private val keyManagementService: KeyManagementService?,
        private val accessPolicyStore: AccessPolicyStore?,
        private val treeStore: TreeStore?,
        private val dispatcher: CoroutineDispatcher,
        private val json: Json,
        parentScope: CoroutineScope,
    ) : DevicePairingSession {

        private val _sessionState = MutableStateFlow<DevicePairingState>(DevicePairingState.Idle)
        override val state: StateFlow<DevicePairingState> = _sessionState.asStateFlow()

        private val parentJob = parentScope.coroutineContext[Job]
        private var joiningJob: Job? = null
        private var pendingConfirmationDeferred: CompletableDeferred<Pair<String?, String?>>? = null
        private var activeRejectionReason: String? = null

        fun startJoining(payload: PairingPayloadState): DevicePairingSession {
            close()
            val token = payload.rendezvousToken
            _sessionState.value = DevicePairingState.Connecting(token)

            val job = SupervisorJob(parentJob)
            joiningJob = job
            val confirmationDeferred = CompletableDeferred<Pair<String?, String?>>()
            pendingConfirmationDeferred = confirmationDeferred

            val joinScope = CoroutineScope(dispatcher + job)
            val channelId = "lava:pairing:$token"

            joinScope.launch(start = CoroutineStart.UNDISPATCHED) {
                var roomOpened = false
                val discoveredHelloDeferred = CompletableDeferred<EnrollingHelloBody>()
                var handshakeJob: Job? = null
                var delegationJob: Job? = null
                try {
                    val peerEphHex = payload.ephemeralPublicKeyHex
                    val peerEphBytes =
                        runCatching { peerEphHex.hexToByteArray() }.getOrNull() ?: ByteArray(0)
                    val ecdh = CryptographyProvider.Default.get(ECDH)
                    val authEphemeralKeyPair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()
                    val sharedSecret = runSuspendCatching {
                        deriveEcdhSharedSecret(authEphemeralKeyPair.privateKey, peerEphBytes)
                    }
                        .getOrElse {
                            _sessionState.value =
                                DevicePairingState.Failed(
                                    "Invalid QR ephemeral public key",
                                )
                            return@launch
                        }
                    val ecdhSas = PairingProtocol.deriveSas(sharedSecret).display

                    identityStore.getOrCreateIdentity()
                    val persona =
                        identityStore.getActivePersonaOrNull()
                            ?: run {
                                _sessionState.value =
                                    DevicePairingState.Failed("No active Persona on device")
                                return@launch
                            }

                    roomOpened = true
                    val roomHandle =
                        networkRoomManager.openEphemeralRoom(
                            channelId = channelId,
                            roomKey = token,
                        )
                    val pairingSeam = roomHandle.muxSeam.channel(0x00.toByte())

                    if (!isActive || _sessionState.value is DevicePairingState.Cancelled) {
                        return@launch
                    }

                    _sessionState.value = DevicePairingState.WaitingForEnrollingDevice(token)

                    val authEphPubHex =
                        authEphemeralKeyPair.publicKey
                            .encodeToByteArray(EC.PublicKey.Format.RAW)
                            .toHexString()
                    val encryptedAuthBody =
                        PairingProtocol.encryptPayload(
                            sharedSecret,
                            json
                                .encodeToString(
                                    AuthorizerHelloBody.serializer(),
                                    AuthorizerHelloBody(personaId = persona.id.value),
                                )
                                .encodeToByteArray(),
                        )
                    val authHelloFrame =
                        json
                            .encodeToString(
                                PairingMessage.serializer(),
                                PairingMessage.AuthorizerHello(
                                    ephemeralPublicKeyHex = authEphPubHex,
                                    encryptedBodyHex = encryptedAuthBody.toHexString(),
                                ),
                            )
                            .encodeToByteArray()

                    handshakeJob = launch {
                        while (
                            isActive &&
                                !discoveredHelloDeferred.isCompleted &&
                                _sessionState.value !is DevicePairingState.Failed &&
                                _sessionState.value !is DevicePairingState.Cancelled
                        ) {
                            runSuspendCatching { pairingSeam.broadcast(authHelloFrame) }
                            delay(100.milliseconds)
                        }
                    }

                    var incomingJob: Job? = null
                    delegationJob = launch {
                        val (chosenDeviceName, verifiedSasCode) = confirmationDeferred.await()
                        val rejection = activeRejectionReason
                        if (rejection != null) {
                            val rejectBytes =
                                json
                                    .encodeToString(
                                        PairingMessage.serializer(),
                                        PairingMessage.PairingRejected(rejection),
                                    )
                                    .encodeToByteArray()
                            repeat(3) {
                                runSuspendCatching { pairingSeam.broadcast(rejectBytes) }
                                delay(50.milliseconds)
                            }
                            _sessionState.value = DevicePairingState.Failed(rejection)
                            incomingJob?.cancel()
                            return@launch
                        }

                        if (
                            verifiedSasCode != null &&
                                !verifiedSasCode.trim().equals(ecdhSas.trim(), ignoreCase = true)
                        ) {
                            val mismatchMsg = "SAS code mismatch"
                            val rejectBytes =
                                json
                                    .encodeToString(
                                        PairingMessage.serializer(),
                                        PairingMessage.PairingRejected(mismatchMsg),
                                    )
                                    .encodeToByteArray()
                            repeat(3) {
                                runSuspendCatching { pairingSeam.broadcast(rejectBytes) }
                                delay(50.milliseconds)
                            }
                            _sessionState.value = DevicePairingState.Failed(mismatchMsg)
                            incomingJob?.cancel()
                            return@launch
                        }

                        try {
                            val hello = discoveredHelloDeferred.await()
                            val effectiveDeviceName =
                                if (chosenDeviceName.isNullOrBlank()) hello.deviceName
                                else chosenDeviceName

                            _sessionState.value = DevicePairingState.Delegating(token)

                            val personaStore = identityStore.getPersonaStore()
                            val targetDidKey = DidKey.parse(hello.didKey)
                            val targetSealingKey =
                                PersonaSealingKey(hello.personaSealingKeyHex.hexToByteArray())
                            val writeResult =
                                personaStore.endorse(
                                    persona = persona.id,
                                    by = persona.key,
                                    key = targetDidKey,
                                    sealingKey = targetSealingKey,
                                    rank = DeviceRank.Trusted,
                                )
                            if (writeResult !is PersonaWrite.Written<*>) {
                                val reason =
                                    (writeResult as? PersonaWrite.Refused)?.reason
                                        ?: "Persona endorsement refused"
                                val rejectBytes =
                                    json
                                        .encodeToString(
                                            PairingMessage.serializer(),
                                            PairingMessage.PairingRejected(reason),
                                        )
                                        .encodeToByteArray()
                                repeat(3) {
                                    runSuspendCatching { pairingSeam.broadcast(rejectBytes) }
                                    delay(50.milliseconds)
                                }
                                _sessionState.value = DevicePairingState.Failed(reason)
                                incomingJob?.cancel()
                                return@launch
                            }

                            val graph = checkNotNull(personaStore.graph(persona.id))
                            identityStore.refreshPersonaGraph()
                            val statementsWireHex = graph.statements.map { it.wire.toHexString() }
                            val personalSecret = identityStore.getPersonalSyncSecret()

                            identityStore
                                .getPersonaCache()
                                .merge(
                                    persona = persona.id,
                                    statements = graph.statements,
                                    presenterAdmitted = true,
                                    now = Clock.System.now().toEpochMilliseconds(),
                                )
                            check(
                                identityStore.recordDeviceSealAnnouncement(
                                    hello.deviceSealAnnouncement,
                                ),
                            ) {
                                "Failed to verify enrolling DeviceSealAnnouncement against PersonaGraph"
                            }
                            deviceRegistryStore.loadDevices()
                            deviceRegistryStore.enrollDevice(
                                EnrolledDevice(
                                    deviceId = hello.transportDeviceDidKey,
                                    deviceName = effectiveDeviceName,
                                    deviceDidKey = hello.didKey,
                                    deviceSigningPublicKeyHex = hello.didKey,
                                    deviceEncryptionPublicKeyHex = hello.sealPublicKeyHex,
                                    enrolledAt = Clock.System.now().toEpochMilliseconds(),
                                    isRevoked = false,
                                    sealAnnouncement = hello.deviceSealAnnouncement,
                                ),
                            )

                            val rootContentKeys =
                                collectActiveRootContentKeys(hello.deviceSealAnnouncement)
                            val allAnnouncements =
                                identityStore.getDeviceSealAnnouncements().values.toList()
                            val enrolledList = deviceRegistryStore.enrolledDevices.value

                            val authBody =
                                AuthorizeDelegationBody(
                                    personaId = persona.id.value,
                                    personaStatementsWireHex = statementsWireHex,
                                    deviceName = effectiveDeviceName,
                                    personalSyncSecretHex = personalSecret.toHexString(),
                                    rootContentKeys = rootContentKeys,
                                    deviceSealAnnouncements = allAnnouncements,
                                    enrolledDevices = enrolledList,
                                )
                            val encryptedAuth =
                                PairingProtocol.encryptPayload(
                                    sharedSecret,
                                    json
                                        .encodeToString(
                                            AuthorizeDelegationBody.serializer(),
                                            authBody,
                                        )
                                        .encodeToByteArray(),
                                )
                            val authBytes =
                                json
                                    .encodeToString(
                                        PairingMessage.serializer(),
                                        PairingMessage.AuthorizeDelegation(
                                            encryptedBodyHex = encryptedAuth.toHexString(),
                                        ),
                                    )
                                    .encodeToByteArray()

                            while (
                                isActive && _sessionState.value is DevicePairingState.Delegating
                            ) {
                                runSuspendCatching { pairingSeam.broadcast(authBytes) }
                                delay(100.milliseconds)
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            _sessionState.value =
                                DevicePairingState.Failed(
                                    e.message ?: "Pairing delegation error",
                                )
                            incomingJob?.cancel()
                        }
                    }

                    incomingJob = launch {
                        pairingSeam.incoming.collect { swatch ->
                            val rawText = swatch.toByteArray().decodeToString()
                            val msg =
                                runCatching {
                                    json.decodeFromString(PairingMessage.serializer(), rawText)
                                }
                                    .getOrNull() ?: return@collect

                            when (msg) {
                                is PairingMessage.EnrollingHello -> {
                                    if (discoveredHelloDeferred.isCompleted) return@collect

                                    val body =
                                        runSuspendCatching {
                                            val plain =
                                                PairingProtocol.decryptPayload(
                                                    sharedSecret,
                                                    msg.encryptedBodyHex.hexToByteArray(),
                                                )
                                            json.decodeFromString(
                                                EnrollingHelloBody.serializer(),
                                                plain.decodeToString(),
                                            )
                                        }
                                            .getOrNull() ?: return@collect

                                    if (
                                        body.sasCode != ecdhSas ||
                                            body.deviceFingerprint != payload.deviceFingerprint
                                    ) {
                                        val mismatch = "SAS code or device fingerprint mismatch"
                                        val rejectBytes =
                                            json
                                                .encodeToString(
                                                    PairingMessage.serializer(),
                                                    PairingMessage.PairingRejected(mismatch),
                                                )
                                                .encodeToByteArray()
                                        runSuspendCatching {
                                            pairingSeam.broadcast(rejectBytes)
                                        }
                                        _sessionState.value = DevicePairingState.Failed(mismatch)
                                        discoveredHelloDeferred.cancel()
                                        incomingJob?.cancel()
                                        return@collect
                                    }

                                    val announcementValid =
                                        verifyPendingAnnouncement(
                                            personaId = persona.id,
                                            body = body,
                                        )
                                    if (!announcementValid) {
                                        val invalidMsg = "Invalid DeviceSealAnnouncement signature"
                                        val rejectBytes =
                                            json
                                                .encodeToString(
                                                    PairingMessage.serializer(),
                                                    PairingMessage.PairingRejected(invalidMsg),
                                                )
                                                .encodeToByteArray()
                                        runSuspendCatching {
                                            pairingSeam.broadcast(rejectBytes)
                                        }
                                        _sessionState.value = DevicePairingState.Failed(invalidMsg)
                                        discoveredHelloDeferred.cancel()
                                        incomingJob?.cancel()
                                        return@collect
                                    }

                                    handshakeJob.cancel()
                                    if (
                                        _sessionState.value is
                                            DevicePairingState.WaitingForEnrollingDevice ||
                                            _sessionState.value is DevicePairingState.Connecting
                                    ) {
                                        _sessionState.value =
                                            DevicePairingState.WaitingForConfirmation(
                                                rendezvousToken = token,
                                                sasCode = ecdhSas,
                                                deviceFingerprint = body.deviceFingerprint,
                                                deviceName = body.deviceName,
                                                deviceSigningPubKeyHex = body.didKey,
                                                deviceEncryptionPubKeyHex = body.sealPublicKeyHex,
                                            )
                                    }
                                    discoveredHelloDeferred.complete(body)
                                }

                                is PairingMessage.DelegationAck -> {
                                    if (msg.success) {
                                        _sessionState.value = DevicePairingState.Completed
                                    } else {
                                        _sessionState.value =
                                            DevicePairingState.Failed(
                                                msg.message ?: "Enrolling device rejected adoption",
                                            )
                                    }
                                    delegationJob.cancel()
                                    incomingJob?.cancel()
                                }

                                is PairingMessage.PairingRejected -> {
                                    _sessionState.value = DevicePairingState.Failed(msg.reason)
                                    delegationJob.cancel()
                                    incomingJob?.cancel()
                                }

                                else -> {}
                            }
                        }
                    }
                    incomingJob.join()
                } catch (c: CancellationException) {
                    if (_sessionState.value !is DevicePairingState.Completed) {
                        _sessionState.value = DevicePairingState.Cancelled
                    }
                    throw c
                } catch (e: Exception) {
                    _sessionState.value =
                        DevicePairingState.Failed(e.message ?: "Pairing joiner error")
                } finally {
                    handshakeJob?.cancel()
                    delegationJob?.cancel()
                    discoveredHelloDeferred.cancel()
                    if (roomOpened) {
                        withContext(NonCancellable) {
                            runSuspendCatching { networkRoomManager.closeRoom(channelId) }
                        }
                    }
                }
            }

            return this
        }

        private suspend fun verifyPendingAnnouncement(
            personaId: PersonaId,
            body: EnrollingHelloBody,
        ): Boolean {
            val ann = body.deviceSealAnnouncement
            if (ann.payload.personaId != personaId.value) return false
            if (ann.payload.deviceDidKey != body.didKey) return false
            if (ann.payload.sealPublicKeyHex != body.sealPublicKeyHex) return false
            val didKey = runCatching { DidKey.parse(body.didKey) }.getOrNull() ?: return false
            return didKey.verifyApp(
                DeviceSealAnnouncement.CONTEXT_SEAL_KEY_V1,
                ann.payload.toSignedBytes(),
                ann.signature,
            )
        }

        private suspend fun collectActiveRootContentKeys(
            newDeviceAnnouncement: DeviceSealAnnouncement,
        ): List<TransferredRootKey> {
            val kms = keyManagementService ?: return emptyList()
            val tStore = treeStore ?: return emptyList()
            val rootIds =
                (tStore.roots.value.map { it.rootId } +
                        tStore.getRootCatalog().entries.values.map { it.rootId })
                    .distinct()
            val rootMetaById = tStore.roots.value.associateBy { it.rootId }
            val result = mutableListOf<TransferredRootKey>()
            for (rId in rootIds) {
                val policy = accessPolicyStore?.getAccessPolicy(rId)
                val epoch = policy?.activeEpoch ?: 1L
                val key = kms.getRootContentKey(rId, epoch)
                if (key != null) {
                    val meta = rootMetaById[rId]
                    result.add(
                        TransferredRootKey(
                            rootId = rId.value,
                            epoch = epoch,
                            keyHex = key.toHexString(),
                            rootName = meta?.name,
                            isShared = meta?.isShared == true || policy != null,
                        ),
                    )
                }
                if (policy != null) {
                    runSuspendCatching {
                        accessPolicyStore.selfPublishDeviceSealAnnouncement(
                            rId,
                            newDeviceAnnouncement,
                        )
                    }
                }
            }
            return result
        }

        override suspend fun confirmDelegation(customDeviceName: String?) {
            pendingConfirmationDeferred?.complete(customDeviceName to null)
        }

        override suspend fun confirmDelegation(
            customDeviceName: String?,
            verifiedSasCode: String?,
        ) {
            pendingConfirmationDeferred?.complete(customDeviceName to verifiedSasCode)
        }

        override suspend fun rejectSasMismatch(reason: String) {
            activeRejectionReason = reason
            pendingConfirmationDeferred?.complete(null to null)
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

private suspend fun deriveEcdhSharedSecret(
    privateKey: ECDH.PrivateKey,
    peerPublicKeyBytes: ByteArray,
): ByteArray {
    val ecdh = CryptographyProvider.Default.get(ECDH)
    val peerPubKey =
        ecdh
            .publicKeyDecoder(EC.Curve.P256)
            .decodeFromByteArray(EC.PublicKey.Format.RAW, peerPublicKeyBytes)
    val rawShared =
        privateKey.sharedSecretGenerator().generateSharedSecret(peerPubKey).toByteArray()
    return PairingProtocol.deriveKey(rawShared, PairingProtocol.PAIRING_INFO)
}
