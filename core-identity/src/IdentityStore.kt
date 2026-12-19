@file:Suppress("TooManyFunctions", "LongMethod", "LargeClass")

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.GrantAuthority
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaDeviceKey
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaMerge
import us.tractat.kuilt.identity.PersonaScopedStatement
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.identity.RevocationOutcome
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.identity.asStatementSigner
import us.tractat.kuilt.identity.endorseAsRecovery
import us.tractat.kuilt.identity.endorsementsNotBy
import us.tractat.kuilt.identity.merge
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

/**
 * Domain Store responsible for managing local cryptographic identity credentials, [Persona] device
 * keys, [DeviceSealAnnouncement]s, and the personal sync secret.
 *
 * This store is purely local and has zero awareness of networking or pairing protocols.
 */
public interface IdentityStore : AutoCloseable {
    override fun close() {}

    /** Reactive stream of the active local user identity state. */
    public val identityState: StateFlow<UserIdentityState?>

    /** Reactive stream of active (unacknowledged) Persona security anomalies. */
    public val personaAnomalies: StateFlow<List<PersonaAnomalyRecord>>
        get() = EmptyPersonaAnomaliesFlow

    /** Reactive stream of the active [PersonaGraph], updated on local writes and remote merges. */
    public val personaGraph: StateFlow<PersonaGraph?>
        get() = EmptyPersonaGraphFlow

    /**
     * Returns whether a local user identity is already persisted, without bootstrapping a new one.
     */
    public suspend fun hasPersistedIdentity(): Boolean = identityState.value != null

    /** Retrieve or bootstrap the local user identity state. */
    public suspend fun getOrCreateIdentity(): UserIdentityState

    /** Retrieve the local [DeviceIdentity]. */
    public suspend fun getDeviceIdentity(): DeviceIdentity

    /** Retrieve the transport device DidKey without bootstrapping an identity. */
    public suspend fun getTransportDeviceDidKey(): String = getDeviceIdentity().didKey.value

    /** Retrieve the local device's Seal private key. */
    public suspend fun getDeviceSealPrivateKey(): SealPrivateKey

    /** Retrieve the local device's Seal public key. */
    public suspend fun getDeviceSealPublicKey(): SealPublicKey

    /** Retrieve the local peer identifier. */
    public suspend fun getPeerId(): String

    /** Retrieve the local device's cryptographic keypair. */
    public suspend fun getLocalDeviceKeyPair(): DeviceKeyPair

    /** Retrieve the 32-byte personal sync secret for the local user. */
    public suspend fun getPersonalSyncSecret(): ByteArray

    /** Update or set the 32-byte personal sync secret for the local user. */
    public suspend fun setPersonalSyncSecret(secret: ByteArray)

    /**
     * Restore a [Persona] from a 24-word recovery phrase, endorse a fresh Device Key, and persist
     * the restored state to the store.
     *
     * @throws RecoveryPhraseException if the recovery phrase is invalid.
     */
    public suspend fun restoreFromRecoveryPhrase(phrase: String): UserIdentityState

    /**
     * Restore identity using a 24-word [phrase] and an optional [InceptionBundle] or bundle text.
     */
    public suspend fun restoreFromRecoveryPhrase(
        phrase: String,
        bundleText: String?,
    ): UserIdentityState = restoreFromRecoveryPhrase(phrase)

    /**
     * Restore identity using a 24-word [phrase], an optional [InceptionBundle] or bundle text, and
     * any [accompanyingStatementWiresHex] returned alongside the [Inception] (e.g. from a Hub or
     * collaborator export).
     */
    public suspend fun restoreFromRecoveryPhrase(
        phrase: String,
        bundleText: String?,
        accompanyingStatementWiresHex: List<String>,
    ): UserIdentityState = restoreFromRecoveryPhrase(phrase, bundleText)

    /** Retrieve the underlying Kuilt [PersonaStore]. */
    public suspend fun getPersonaStore(): PersonaStore

    /** Retrieve the underlying Kuilt [PersonaCache]. */
    public suspend fun getPersonaCache(): PersonaCache

    /** Retrieve the active [StoredPersona] if initialized (bootstrapping if absent). */
    public suspend fun getActivePersona(): StoredPersona?

    /**
     * Retrieve the active [StoredPersona] if already persisted, without bootstrapping a new
     * identity when absent.
     */
    public suspend fun getActivePersonaOrNull(): StoredPersona? =
        if (hasPersistedIdentity()) getActivePersona() else null

    /** Retrieve the non-secret public [InceptionBundle] for the active Persona. */
    public suspend fun getInceptionBundle(): InceptionBundle?

    /** Retrieve the local [DeviceSealAnnouncement] for this device. */
    public suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement?

    /** Retrieve all known [DeviceSealAnnouncement]s for the active Persona keyed by DidKey. */
    public suspend fun getDeviceSealAnnouncements(): Map<String, DeviceSealAnnouncement> =
        emptyMap()

    /** Verify and persist a [DeviceSealAnnouncement] for the active Persona. */
    public suspend fun recordDeviceSealAnnouncement(announcement: DeviceSealAnnouncement): Boolean =
        false

    /** Re-sign and persist the local device's [DeviceSealAnnouncement] with [friendlyName]. */
    public suspend fun updateDeviceSealAnnouncement(friendlyName: String) {}

    /** Mint a new Kuilt Persona with a commitment derived from [recoveryPhrase]. */
    public suspend fun mintPersona(
        recoveryPhrase: RecoveryPhrase,
        deviceName: String? = null,
    ): Pair<StoredPersona, InceptionBundle>

    /**
     * Revoke a device key in the active [PersonaGraph] via [PersonaStore]. Returns `false` if there
     * is no active persona, [deviceDidKey] is invalid, or [deviceDidKey] is the current device.
     */
    public suspend fun revokeDevice(deviceDidKey: String): Boolean

    /**
     * Revoke a device key in the active [PersonaGraph] via [PersonaStore], returning the full
     * outcome including `hostsToTell`.
     */
    public suspend fun revokeDeviceWithOutcome(deviceDidKey: String): DeviceRevocationResult {
        val revoked = revokeDevice(deviceDidKey)
        return if (revoked) {
            DeviceRevocationResult.Revoked(deviceDidKey = deviceDidKey, hostsToTell = emptyList())
        } else {
            DeviceRevocationResult.Refused("Device revocation failed or was refused")
        }
    }

    /**
     * Restore an existing Kuilt Persona on this replacement device using [recoveryPhrase] and
     * [inceptionBundle].
     */
    public suspend fun restorePersona(
        recoveryPhrase: RecoveryPhrase,
        inceptionBundle: InceptionBundle,
        deviceName: String? = null,
    ): StoredPersona

    /**
     * Restore an existing Kuilt Persona on this replacement device using [recoveryPhrase],
     * [inceptionBundle], and accompanying [PersonaStatement] wire hex records.
     */
    public suspend fun restorePersona(
        recoveryPhrase: RecoveryPhrase,
        inceptionBundle: InceptionBundle,
        deviceName: String?,
        accompanyingStatementWiresHex: List<String>,
    ): StoredPersona = restorePersona(recoveryPhrase, inceptionBundle, deviceName)

    /** Get or create a [PersonaDeviceKey] for an in-progress device pairing session. */
    public suspend fun getOrCreatePairingDeviceKey(): PersonaDeviceKey

    /** Discard an uncommitted pairing [PersonaDeviceKey] when pairing is aborted. */
    public suspend fun discardPendingPairingDeviceKey(personaKey: PersonaDeviceKey) {}

    /** Adopt a Persona from serialized [PersonaStatement] wire hex strings. */
    public suspend fun adoptPersonaStatements(statementsWireHex: List<String>): Boolean

    /** Export all judged [PersonaStatement.wire] blobs for the active Persona. */
    public suspend fun exportLocalPersonaStatements(): List<ByteArray> = emptyList()

    /**
     * Decode and merge incoming [PersonaStatement] wire blobs into the active [PersonaGraph],
     * persisting any newly detected forks or unexpected endorsements.
     */
    public suspend fun mergePersonaStatements(incomingWireBlobs: List<ByteArray>): PersonaMerge? =
        null

    /** Acknowledge a detected [PersonaAnomalyRecord] so it no longer triggers active alerts. */
    public suspend fun acknowledgePersonaAnomaly(anomalyId: String) {}

    /** Refresh [personaGraph] from the underlying [PersonaStore] for the active Persona. */
    public suspend fun refreshPersonaGraph(): PersonaGraph? = null

    /**
     * Atomically verify, adopt via [PersonaStore.adopt], and persist a paired Persona along with
     * its [personalSyncSecret], [sealPrivateKey], local [DeviceSealAnnouncement], and peer
     * announcements.
     */
    public suspend fun adoptPairedPersona(
        personaKey: PersonaDeviceKey,
        statementsWireHex: List<String>,
        sealPrivateKey: SealPrivateKey,
        friendlyName: String,
        personalSyncSecret: ByteArray,
        peerAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    ): Boolean = adoptPersonaStatements(statementsWireHex)

    public companion object {
        public object SelfIdentityKey :
            TypedStoreKey<StoredProfileIdentity>(
                "identity/self.json",
                StoredProfileIdentity.serializer(),
            )

        public suspend fun hasPersistedIdentity(store: DurableStore): Boolean =
            store.read(SelfIdentityKey) != null

        public suspend fun getPersistedPeerId(store: DurableStore): String? =
            store.read(SelfIdentityKey)?.peerId?.value

        public suspend fun bootstrap(
            store: DurableStore,
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrap(store, deviceKeyStore, dispatcher)

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher,
        ): StoredProfileIdentity =
            LavaIdentityStore.bootstrap(store, InMemoryDeviceKeyStore(), dispatcher)
    }
}

public fun IdentityStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): IdentityStore = LavaIdentityStore(store, deviceKeyStore, dispatcher)

public fun IdentityStore(
    store: DurableStore,
    dispatcher: CoroutineDispatcher,
): IdentityStore = LavaIdentityStore(store, InMemoryDeviceKeyStore(), dispatcher)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<IdentityStore>())
public class LavaIdentityStore(
    private val store: DurableStore,
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
    private val providedPersonaStore: PersonaStore? = null,
    private val providedPersonaCache: PersonaCache? = null,
) : IdentityStore, AutoCloseable {

    @Inject
    public constructor(
        store: DurableStore,
        deviceKeyStore: DeviceKeyStore,
        personaStore: PersonaStore,
        personaCache: PersonaCache,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle = CoreLifecycle(),
    ) : this(
        store = store,
        deviceKeyStore = deviceKeyStore,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        providedPersonaStore = personaStore,
        providedPersonaCache = personaCache,
    )

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(store, InMemoryDeviceKeyStore(), dispatcher)

    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMutex = Mutex()
    private var cachedPersonaStore: PersonaStore? = providedPersonaStore
    private var cachedPersonaCache: PersonaCache? = providedPersonaCache

    private val _identityState = MutableStateFlow<UserIdentityState?>(null)
    override val identityState: StateFlow<UserIdentityState?> = _identityState.asStateFlow()

    private val _personaAnomalies = MutableStateFlow<List<PersonaAnomalyRecord>>(emptyList())
    override val personaAnomalies: StateFlow<List<PersonaAnomalyRecord>> =
        _personaAnomalies.asStateFlow()

    private val _personaGraph = MutableStateFlow<PersonaGraph?>(null)
    override val personaGraph: StateFlow<PersonaGraph?> = _personaGraph.asStateFlow()

    private var localDeviceKeyPair: DeviceKeyPair? = null
    private var localPeerId: String? = null
    private var activePersona: StoredPersona? = null
    private var activeInceptionBundle: InceptionBundle? = null
    private var activeAnnouncement: DeviceSealAnnouncement? = null
    private var pendingPairingDeviceKey: us.tractat.kuilt.identity.PersonaDeviceKey? = null

    init {
        lifecycle.registerCloseable { closeSuspending() }
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                if (store.read(SelfIdentityKey) != null) {
                    ensureLoaded()
                }
            }
        }
    }

    private suspend fun getPersonaStoreLocked(): PersonaStore =
        cachedPersonaStore
            ?: (providedPersonaStore
                    ?: PersonaStore.open(personaBackingStore(store), deviceKeyStore))
                .also { cachedPersonaStore = it }

    private suspend fun getPersonaCacheLocked(): PersonaCache =
        cachedPersonaCache
            ?: (providedPersonaCache
                    ?: PersonaCache.open(
                        personaBackingStore(store),
                        bound = 1024,
                        keys = deviceKeyStore,
                    ))
                .also { cachedPersonaCache = it }

    override suspend fun getPersonaStore(): PersonaStore = identityMutex.withLock {
        getPersonaStoreLocked()
    }

    override suspend fun getPersonaCache(): PersonaCache = identityMutex.withLock {
        getPersonaCacheLocked()
    }

    override suspend fun getActivePersona(): StoredPersona? {
        getOrCreateIdentity()
        return activePersona
    }

    override suspend fun getActivePersonaOrNull(): StoredPersona? =
        withContext(dispatcher) {
            identityMutex.withLock {
                if (activePersona != null) return@withLock activePersona
                val existing =
                    runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull()
                        ?: return@withLock null
                val pStore = getPersonaStoreLocked()
                applyStoredIdentityLocked(existing, pStore)
                activePersona
            }
        }

    override suspend fun getInceptionBundle(): InceptionBundle? {
        getOrCreateIdentity()
        return activeInceptionBundle
    }

    override suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement? {
        getOrCreateIdentity()
        return activeAnnouncement
    }

    override suspend fun getDeviceSealAnnouncements(): Map<String, DeviceSealAnnouncement> =
        withContext(dispatcher) {
            identityMutex.withLock {
                readDeviceSealAnnouncementsLocked()
            }
        }

    override suspend fun recordDeviceSealAnnouncement(
        announcement: DeviceSealAnnouncement,
    ): Boolean =
        withContext(dispatcher) {
            identityMutex.withLock {
                val persona = activePersona
                val pStore = getPersonaStoreLocked()
                val graph = persona?.let { pStore.graph(it.id) }
                val pCache = getPersonaCacheLocked()
                if (graph != null) {
                    _personaGraph.value = graph
                    pCache.merge(
                        persona = persona.id,
                        statements = graph.statements,
                        presenterAdmitted = true,
                        now = Clock.System.now().toEpochMilliseconds(),
                    )
                    if (!announcement.verify(graph = graph, cache = pCache)) {
                        return@withLock false
                    }
                }
                val current = readDeviceSealAnnouncementsLocked()
                val updated = current + (announcement.payload.deviceDidKey to announcement)
                store.write(DeviceSealAnnouncementsKey, updated)
                true
            }
        }

    override suspend fun updateDeviceSealAnnouncement(friendlyName: String): Unit =
        withContext(dispatcher) {
            identityMutex.withLock {
                val persona = activePersona ?: return@withLock
                val existing = store.read(SelfIdentityKey) ?: return@withLock
                val sealPub =
                    localDeviceKeyPair?.sealPublicKey
                        ?: SealPublicKey.decode(
                            existing.deviceEncryptionPublicKeyHex.hexToByteArray(),
                        )
                val effectiveName = friendlyName.ifBlank { "Lava Device" }
                val updatedAnnouncement =
                    DeviceSealAnnouncement.create(
                        deviceKey = persona.key,
                        personaId = persona.id,
                        sealPublicKey = sealPub,
                        friendlyName = effectiveName,
                    )
                activeAnnouncement = updatedAnnouncement
                store.write(
                    SelfIdentityKey,
                    existing.copy(
                        deviceSealAnnouncementJson =
                            json.encodeToString(
                                DeviceSealAnnouncement.serializer(),
                                updatedAnnouncement,
                            ),
                    ),
                )
                val current = readDeviceSealAnnouncementsLocked()
                store.write(
                    DeviceSealAnnouncementsKey,
                    current + (persona.key.id.value to updatedAnnouncement),
                )
            }
        }

    private suspend fun readDeviceSealAnnouncementsLocked(): Map<String, DeviceSealAnnouncement> {
        val stored = runSuspendCatching {
            store.read(DeviceSealAnnouncementsKey)
        }
            .getOrNull()
            .orEmpty()
        val own = activeAnnouncement
        return if (own != null && own.payload.deviceDidKey !in stored) {
            stored + (own.payload.deviceDidKey to own)
        } else {
            stored
        }
    }

    override suspend fun hasPersistedIdentity(): Boolean = identityMutex.withLock {
        localDeviceKeyPair != null ||
            runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull() != null
    }

    override suspend fun getPeerId(): String {
        getOrCreateIdentity()
        return localPeerId ?: "peer-default"
    }

    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair = ensureLoaded()

    override suspend fun getTransportDeviceDidKey(): String = deviceKeyStore.deviceKey().id.value

    override suspend fun getDeviceIdentity(): DeviceIdentity = ensureLoaded().deviceIdentity

    override suspend fun getDeviceSealPrivateKey(): SealPrivateKey = ensureLoaded().sealPrivateKey

    override suspend fun getDeviceSealPublicKey(): SealPublicKey = ensureLoaded().sealPublicKey

    @OptIn(IdentityInternalApi::class)
    override suspend fun mintPersona(
        recoveryPhrase: RecoveryPhrase,
        deviceName: String?,
    ): Pair<StoredPersona, InceptionBundle> =
        withContext(dispatcher) {
            identityMutex.withLock {
                val pStore = getPersonaStoreLocked()
                val result =
                    mintPersonaInStore(
                        store = store,
                        deviceKeyStore = deviceKeyStore,
                        personaStore = pStore,
                        recoveryPhrase = recoveryPhrase,
                        deviceName = deviceName,
                        existingAnnouncements = readDeviceSealAnnouncementsLocked(),
                    )
                applyAdoptedResultLocked(result, pStore)
                result.persona to result.bundle
            }
        }

    override suspend fun restorePersona(
        recoveryPhrase: RecoveryPhrase,
        inceptionBundle: InceptionBundle,
        deviceName: String?,
    ): StoredPersona =
        restorePersona(
            recoveryPhrase = recoveryPhrase,
            inceptionBundle = inceptionBundle,
            deviceName = deviceName,
            accompanyingStatementWiresHex = emptyList(),
        )

    @OptIn(IdentityInternalApi::class)
    override suspend fun restorePersona(
        recoveryPhrase: RecoveryPhrase,
        inceptionBundle: InceptionBundle,
        deviceName: String?,
        accompanyingStatementWiresHex: List<String>,
    ): StoredPersona =
        withContext(dispatcher) {
            identityMutex.withLock {
                val pStore = getPersonaStoreLocked()
                val result =
                    restorePersonaInStore(
                        store = store,
                        deviceKeyStore = deviceKeyStore,
                        personaStore = pStore,
                        recoveryPhrase = recoveryPhrase,
                        inceptionBundle = inceptionBundle,
                        deviceName = deviceName,
                        accompanyingStatementWiresHex = accompanyingStatementWiresHex,
                        existingAnnouncements = readDeviceSealAnnouncementsLocked(),
                    )
                applyAdoptedResultLocked(result, pStore)
                result.persona
            }
        }

    override suspend fun getOrCreatePairingDeviceKey(): PersonaDeviceKey =
        withContext(dispatcher) {
            identityMutex.withLock {
                pendingPairingDeviceKey
                    ?: deviceKeyStore.newPersonaKey().also { pendingPairingDeviceKey = it }
            }
        }

    override suspend fun discardPendingPairingDeviceKey(personaKey: PersonaDeviceKey): Unit =
        withContext(dispatcher) {
            identityMutex.withLock {
                if (pendingPairingDeviceKey?.handle == personaKey.handle) {
                    pendingPairingDeviceKey = null
                }
                val pStore = getPersonaStoreLocked()
                val isBound = pStore.personas().any { it.key.handle == personaKey.handle }
                if (!isBound) {
                    runSuspendCatching { pStore.reclaimPending(personaKey.handle) }
                        .onFailure {
                            runSuspendCatching {
                                deviceKeyStore.forgetPersonaKey(personaKey.handle)
                            }
                        }
                }
            }
        }

    @OptIn(IdentityInternalApi::class)
    override suspend fun adoptPairedPersona(
        personaKey: PersonaDeviceKey,
        statementsWireHex: List<String>,
        sealPrivateKey: SealPrivateKey,
        friendlyName: String,
        personalSyncSecret: ByteArray,
        peerAnnouncements: List<DeviceSealAnnouncement>,
    ): Boolean =
        withContext(dispatcher) {
            identityMutex.withLock {
                val pStore = getPersonaStoreLocked()
                val result =
                    adoptPairedPersonaInStore(
                        store = store,
                        deviceKeyStore = deviceKeyStore,
                        personaStore = pStore,
                        personaCache = getPersonaCacheLocked(),
                        json = json,
                        personaKey = personaKey,
                        statementsWireHex = statementsWireHex,
                        sealPrivateKey = sealPrivateKey,
                        friendlyName = friendlyName,
                        personalSyncSecret = personalSyncSecret,
                        peerAnnouncements = peerAnnouncements,
                        existingAnnouncements = readDeviceSealAnnouncementsLocked(),
                    ) ?: return@withLock false
                applyAdoptedResultLocked(result, pStore)
                pendingPairingDeviceKey = null
                true
            }
        }

    @OptIn(IdentityInternalApi::class)
    override suspend fun adoptPersonaStatements(statementsWireHex: List<String>): Boolean =
        withContext(dispatcher) {
            identityMutex.withLock {
                val deviceKey =
                    pendingPairingDeviceKey
                        ?: deviceKeyStore.newPersonaKey().also { pendingPairingDeviceKey = it }
                val pStore = getPersonaStoreLocked()
                val result =
                    adoptStatementsInStore(
                        store = store,
                        deviceKeyStore = deviceKeyStore,
                        personaStore = pStore,
                        deviceKey = deviceKey,
                        statementsWireHex = statementsWireHex,
                        existingLocalKeyPair = localDeviceKeyPair,
                        existingAnnouncements = readDeviceSealAnnouncementsLocked(),
                    ) ?: return@withLock false
                applyAdoptedResultLocked(result, pStore)
                pendingPairingDeviceKey = null
                true
            }
        }

    override suspend fun exportLocalPersonaStatements(): List<ByteArray> =
        withContext(dispatcher) {
            identityMutex.withLock {
                ensureActivePersonaLoadedLocked()
                val persona = activePersona ?: return@withLock emptyList()
                val graph = getPersonaStoreLocked().graph(persona.id) ?: return@withLock emptyList()
                _personaGraph.value = graph
                graph.statements.map { it.wire }
            }
        }

    override suspend fun mergePersonaStatements(incomingWireBlobs: List<ByteArray>): PersonaMerge? =
        withContext(dispatcher) {
            identityMutex.withLock {
                if (incomingWireBlobs.isEmpty()) return@withLock null
                ensureActivePersonaLoadedLocked()
                val persona = activePersona ?: return@withLock null
                val pStore = getPersonaStoreLocked()
                val outcome =
                    mergePersonaStatementsInStore(
                        store = store,
                        persona = persona,
                        personaStore = pStore,
                        incomingWireBlobs = incomingWireBlobs,
                        existingAnomalies = readPersistedAnomaliesLocked(),
                    ) ?: return@withLock null
                _personaGraph.value = outcome.merge.graph
                if (outcome.anomaliesChanged) {
                    _personaAnomalies.value =
                        outcome.anomalies.filter {
                            !it.acknowledged && it.personaId == persona.id.value
                        }
                }
                if (outcome.merge.added.isNotEmpty()) {
                    refreshIdentityAfterMergeLocked(persona, pStore)
                }
                outcome.merge
            }
        }

    private suspend fun refreshIdentityAfterMergeLocked(
        persona: StoredPersona,
        pStore: PersonaStore,
    ) {
        activePersona = pStore.personas().firstOrNull { it.id == persona.id } ?: persona
        val stored = runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull() ?: return
        val refreshedAnnouncement =
            stored.deviceSealAnnouncementJson?.let { rawJson ->
                runCatching { json.decodeFromString(DeviceSealAnnouncement.serializer(), rawJson) }
                    .getOrNull()
            }
        if (refreshedAnnouncement != null) {
            activeAnnouncement = refreshedAnnouncement
        }
        val keyPair = localDeviceKeyPair ?: return
        _identityState.value =
            UserIdentityState(
                userId = persona.id.value,
                masterPublicKeyHex = persona.id.value,
                deviceDidKey = keyPair.deviceIdentity.didKey.value,
                deviceSigningPublicKeyHex = keyPair.deviceIdentity.didKey.value,
                deviceEncryptionPublicKeyHex = keyPair.sealPublicKey.encoded().toHexString(),
            )
    }

    override suspend fun acknowledgePersonaAnomaly(anomalyId: String) {
        scope
            .async {
                identityMutex.withLock {
                    val updated =
                        acknowledgeAnomalyInStore(
                            store = store,
                            existing = readPersistedAnomaliesLocked(),
                            anomalyId = anomalyId,
                        )
                    if (updated != null) {
                        val activeId = activePersona?.id?.value
                        _personaAnomalies.value = updated.filter {
                            !it.acknowledged && (activeId == null || it.personaId == activeId)
                        }
                    }
                }
            }
            .await()
    }

    override suspend fun refreshPersonaGraph(): PersonaGraph? =
        withContext(dispatcher) {
            identityMutex.withLock {
                ensureActivePersonaLoadedLocked()
                val persona = activePersona ?: return@withLock null
                val graph = getPersonaStoreLocked().graph(persona.id)
                _personaGraph.value = graph
                graph
            }
        }

    override suspend fun revokeDevice(deviceDidKey: String): Boolean =
        revokeDeviceWithOutcome(deviceDidKey) is DeviceRevocationResult.Revoked

    override suspend fun revokeDeviceWithOutcome(deviceDidKey: String): DeviceRevocationResult =
        scope
            .async {
                identityMutex.withLock {
                    ensureActivePersonaLoadedLocked()
                    val persona = activePersona
                    val pStore = getPersonaStoreLocked()
                    val result =
                        revokePersonaKeyInStore(
                            store = store,
                            persona = persona,
                            personaStore = pStore,
                            localDeviceDidKey = localDeviceKeyPair?.deviceIdentity?.didKey?.value,
                            deviceDidKey = deviceDidKey,
                        )
                    if (result is DeviceRevocationResult.Revoked && persona != null) {
                        _personaGraph.value = pStore.graph(persona.id)
                        val updated =
                            resolveAnomaliesForDeviceInStore(
                                store = store,
                                existing = readPersistedAnomaliesLocked(),
                                personaId = persona.id.value,
                                revokedDidKey = result.deviceDidKey,
                            )
                        if (updated != null) {
                            _personaAnomalies.value = updated.filter {
                                !it.acknowledged && it.personaId == persona.id.value
                            }
                        }
                    }
                    result
                }
            }
            .await()

    private suspend fun ensureActivePersonaLoadedLocked() {
        if (activePersona != null) return
        val existing = runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull() ?: return
        applyStoredIdentityLocked(existing, getPersonaStoreLocked())
    }

    private suspend fun readPersistedAnomaliesLocked(): List<PersonaAnomalyRecord> =
        runSuspendCatching {
            store.read(PersonaAnomaliesKey)
        }
        .getOrNull()
        .orEmpty()

    private suspend fun refreshAnomaliesLocked(activePersonaId: String?) {
        val anomalies = readPersistedAnomaliesLocked()
        _personaAnomalies.value = anomalies.filter {
            !it.acknowledged && (activePersonaId == null || it.personaId == activePersonaId)
        }
    }

    private suspend fun applyAdoptedResultLocked(
        result: AdoptedPersonaResult,
        pStore: PersonaStore,
    ) {
        localDeviceKeyPair = result.deviceKeyPair
        localPeerId = result.peerId
        activePersona = result.persona
        activeInceptionBundle = result.bundle
        activeAnnouncement = result.announcement
        _personaGraph.value = pStore.graph(result.persona.id)
        refreshAnomaliesLocked(result.persona.id.value)
        _identityState.value =
            UserIdentityState(
                userId = result.persona.id.value,
                masterPublicKeyHex = result.persona.id.value,
                deviceDidKey = result.deviceKeyPair.deviceIdentity.didKey.value,
                deviceSigningPublicKeyHex = result.deviceKeyPair.deviceIdentity.didKey.value,
                deviceEncryptionPublicKeyHex =
                    result.deviceKeyPair.sealPublicKey.encoded().toHexString(),
            )
    }

    override suspend fun restoreFromRecoveryPhrase(
        phrase: String,
        bundleText: String?,
    ): UserIdentityState =
        restoreFromRecoveryPhrase(
            phrase = phrase,
            bundleText = bundleText,
            accompanyingStatementWiresHex = emptyList(),
        )

    override suspend fun restoreFromRecoveryPhrase(
        phrase: String,
        bundleText: String?,
        accompanyingStatementWiresHex: List<String>,
    ): UserIdentityState {
        val bundle = bundleText?.takeIf { it.isNotBlank() }?.let { InceptionBundle.parse(it) }
        return if (bundle != null) {
            val parsedPhrase = RecoveryPhrase.parse(phrase)
            restorePersona(
                recoveryPhrase = parsedPhrase,
                inceptionBundle = bundle,
                deviceName = null,
                accompanyingStatementWiresHex = accompanyingStatementWiresHex,
            )
            getOrCreateIdentity()
        } else {
            restoreFromRecoveryPhrase(phrase)
        }
    }

    private suspend fun ensureLoaded(): DeviceKeyPair = identityMutex.withLock {
        val currentDevice = localDeviceKeyPair
        if (currentDevice != null) {
            return@withLock currentDevice
        }

        val pStore = getPersonaStoreLocked()
        val existing = runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull()
        if (existing != null) {
            try {
                return@withLock applyStoredIdentityLocked(existing, pStore)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                // Fall through to bootstrap below
            }
        }

        val bootstrapped = bootstrap(store, deviceKeyStore, dispatcher, pStore)
        applyStoredIdentityLocked(bootstrapped, pStore)
    }

    private suspend fun applyStoredIdentityLocked(
        stored: StoredProfileIdentity,
        pStore: PersonaStore,
    ): DeviceKeyPair {
        val pId = stored.personaId?.let { PersonaId.parse(it) }
        if (pId != null && stored.inceptionWireHex != null) {
            activePersona = pStore.personas().firstOrNull { it.id == pId }
            activeInceptionBundle = InceptionBundle(stored.personaId, stored.inceptionWireHex)
            activeAnnouncement =
                stored.deviceSealAnnouncementJson?.let { rawJson ->
                    runCatching {
                        json.decodeFromString(DeviceSealAnnouncement.serializer(), rawJson)
                    }
                        .getOrNull()
                }
            _personaGraph.value = pStore.graph(pId)
        } else {
            activePersona = null
            activeInceptionBundle = null
            activeAnnouncement = null
            _personaGraph.value = null
        }
        refreshAnomaliesLocked(pId?.value)

        val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
        val sealPriv =
            SealPrivateKey.decodePkcs8(stored.deviceEncryptionPrivateKeyHex.hexToByteArray())
        val sealPub = SealPublicKey.decode(stored.deviceEncryptionPublicKeyHex.hexToByteArray())
        val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)

        localDeviceKeyPair = deviceKeyPair
        localPeerId = stored.peerId.value

        val userId = stored.personaId ?: stored.masterPublicKeyHex
        _identityState.value =
            UserIdentityState(
                userId = userId,
                masterPublicKeyHex = userId,
                deviceDidKey = deviceIdentity.didKey.value,
                deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                deviceEncryptionPublicKeyHex = stored.deviceEncryptionPublicKeyHex,
            )

        return deviceKeyPair
    }

    override suspend fun getOrCreateIdentity(): UserIdentityState {
        ensureLoaded()
        return checkNotNull(_identityState.value)
    }

    override suspend fun restoreFromRecoveryPhrase(phrase: String): UserIdentityState {
        val recoveryPhrase = RecoveryPhrase.parse(phrase)
        mintPersona(recoveryPhrase)
        return getOrCreateIdentity()
    }

    override suspend fun getPersonalSyncSecret(): ByteArray = identityMutex.withLock {
        val existing = store.read(PersonalSyncSecretKey)
        if (existing != null && existing.isNotEmpty()) return@withLock existing
        val fromSelf = store.read(SelfIdentityKey)?.personalSyncSecretHex?.hexToByteArray()
        if (fromSelf != null && fromSelf.isNotEmpty()) {
            store.write(PersonalSyncSecretKey, fromSelf)
            return@withLock fromSelf
        }
        val newSecret = kotlin.random.Random.nextBytes(32)
        store.write(PersonalSyncSecretKey, newSecret)
        newSecret
    }

    override suspend fun setPersonalSyncSecret(secret: ByteArray): Unit = identityMutex.withLock {
        store.write(PersonalSyncSecretKey, secret)
        val existing = store.read(SelfIdentityKey)
        if (existing != null) {
            store.write(
                SelfIdentityKey,
                existing.copy(personalSyncSecretHex = secret.toHexString()),
            )
        }
    }

    public suspend fun closeSuspending() {
        withContext(NonCancellable) {
            withTimeoutOrNull(1.seconds) {
                scopeJob.cancelAndJoin()
            }
        }
        scope.cancel()
    }

    override fun close() {
        scope.cancel()
    }

    public companion object {
        public object SelfIdentityKey :
            TypedStoreKey<StoredProfileIdentity>(
                "identity/self.json",
                StoredProfileIdentity.serializer(),
            )

        public object DeviceSealAnnouncementsKey :
            TypedStoreKey<Map<String, DeviceSealAnnouncement>>(
                "identity/device_seal_announcements.json",
                MapSerializer(String.serializer(), DeviceSealAnnouncement.serializer()),
            )

        public object PersonaAnomaliesKey :
            TypedStoreKey<List<PersonaAnomalyRecord>>(
                "identity/persona_anomalies.json",
                ListSerializer(PersonaAnomalyRecord.serializer()),
            )

        public val PersonalSyncSecretKey: StoreKey = StoreKey("identity/personal_sync_secret")

        public suspend fun bootstrap(
            store: DurableStore,
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            personaStore: PersonaStore? = null,
        ): StoredProfileIdentity =
            bootstrapIdentityInStore(store, deviceKeyStore, dispatcher, personaStore)
    }
}

private fun personaBackingStore(store: DurableStore): DurableStore =
    if (store is PrefixedDurableStore) store else PrefixedDurableStore(store)

private data class AdoptedPersonaResult(
    val persona: StoredPersona,
    val bundle: InceptionBundle,
    val deviceKeyPair: DeviceKeyPair,
    val peerId: String,
    val announcement: DeviceSealAnnouncement,
)

@OptIn(IdentityInternalApi::class)
private suspend fun mintPersonaInStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore,
    personaStore: PersonaStore,
    recoveryPhrase: RecoveryPhrase,
    deviceName: String?,
    existingAnnouncements: Map<String, DeviceSealAnnouncement>,
): AdoptedPersonaResult {
    val recoverySource = RecoveryKeySource { salt -> recoveryPhrase.deriveRecordedRecovery(salt) }
    val persona =
        personaStore.mint(
            random = kotlin.random.Random.Default,
            recovery = listOf(recoverySource),
        )
    val graph = checkNotNull(personaStore.graph(persona.id))
    val inceptionStatement = graph.statements.filterIsInstance<Inception>().first()
    val bundle = InceptionBundle.of(inceptionStatement)

    val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
    val sealPriv = SealPrivateKey.generate()
    val sealPub = sealPriv.publicKey
    val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)
    val announcement =
        DeviceSealAnnouncement.create(
            deviceKey = persona.key,
            personaId = persona.id,
            sealPublicKey = sealPub,
            friendlyName = deviceName ?: "Lava Device",
        )
    val peerId = "peer-${persona.id.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"
    val stored =
        StoredProfileIdentity(
            peerId = ReplicaId(peerId),
            masterPrivateKeyHex = null,
            masterPublicKeyHex = persona.id.value,
            deviceDidKey = deviceIdentity.didKey.value,
            deviceEncryptionPrivateKeyHex = sealPriv.encodePkcs8().toHexString(),
            deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
            personaId = persona.id.value,
            inceptionWireHex = bundle.wireHex,
            deviceSealAnnouncementJson =
                Json.encodeToString(DeviceSealAnnouncement.serializer(), announcement),
        )
    store.write(LavaIdentityStore.Companion.SelfIdentityKey, stored)
    store.write(
        LavaIdentityStore.Companion.DeviceSealAnnouncementsKey,
        existingAnnouncements + (persona.key.id.value to announcement),
    )
    return AdoptedPersonaResult(persona, bundle, deviceKeyPair, peerId, announcement)
}

@OptIn(IdentityInternalApi::class)
private suspend fun decodeValidatedInceptionForRecovery(
    inceptionBundle: InceptionBundle,
    keyScheme: KeyScheme,
): Pair<Inception, PersonaGraph> {
    val inception = inceptionBundle.toInception()
    val personaId = inception.persona
    if (personaId.value != inceptionBundle.personaId) {
        throw RecoveryKeyMismatchException(
            "Inception bundle personaId (${inceptionBundle.personaId}) does not " +
                "match Inception (${personaId.value})",
        )
    }
    val baseGraph =
        PersonaGraph.of(inception, keyScheme)
            ?: throw IllegalArgumentException("Inception statement has an invalid signature")
    return inception to baseGraph
}

@OptIn(IdentityInternalApi::class)
private suspend fun restorePersonaInStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore,
    personaStore: PersonaStore,
    recoveryPhrase: RecoveryPhrase,
    inceptionBundle: InceptionBundle,
    deviceName: String?,
    accompanyingStatementWiresHex: List<String>,
    existingAnnouncements: Map<String, DeviceSealAnnouncement>,
): AdoptedPersonaResult {
    val keyScheme = deviceKeyStore.keyScheme
    val (inception, baseGraph) = decodeValidatedInceptionForRecovery(inceptionBundle, keyScheme)
    val personaId = inception.persona
    if (!HubInceptionVerifier.verifyRecoveryCommitment(recoveryPhrase, inception)) {
        throw RecoveryKeyMismatchException(
            "Recovery phrase does not match the Persona Inception commitment",
        )
    }
    val bundleStatements = inceptionBundle.toStatements().filter { it != inception }
    val hubStatements = accompanyingStatementWiresHex.mapNotNull { hex ->
        runCatching { PersonaStatement.decode(hex.hexToByteArray()) }
            .getOrNull()
            ?.takeIf { it != inception }
    }
    val extraStatements = (bundleStatements + hubStatements).distinct()
    val currentGraph =
        if (extraStatements.isEmpty()) baseGraph
        else baseGraph.merge(extraStatements, keyScheme).graph
    check(!currentGraph.isRetired) {
        "Persona ${personaId.value} has been retired and cannot be recovered"
    }

    val recoveryKey = recoveryPhrase.deriveP256DeviceKey(inceptionBundle.salt)
    val replacementDeviceKey = deviceKeyStore.newPersonaKey()
    val endorsementWrite =
        currentGraph.endorseAsRecovery(
            by = recoveryKey.asStatementSigner(),
            key = replacementDeviceKey.id,
            sealingKey = replacementDeviceKey.sealingKey,
            rank = DeviceRank.Trusted,
            recoveryIndex = emptyList(),
        )
    if (endorsementWrite !is PersonaWrite.Written<*>) {
        val reason = (endorsementWrite as? PersonaWrite.Refused)?.reason ?: "Endorsement refused"
        error("Failed to endorse recovery device: $reason")
    }
    val endorsedGraph = currentGraph.merge(listOf(endorsementWrite.statement), keyScheme).graph
    check(endorsedGraph.isValid(replacementDeviceKey.id)) {
        "Recovery endorsement did not grant valid device key authority"
    }
    val storedPersona = checkNotNull(personaStore.adopt(replacementDeviceKey, endorsedGraph))
    val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
    val sealPriv = SealPrivateKey.generate()
    val sealPub = sealPriv.publicKey
    val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)
    val announcement =
        DeviceSealAnnouncement.create(
            deviceKey = storedPersona.key,
            personaId = personaId,
            sealPublicKey = sealPub,
            friendlyName = deviceName ?: "Replacement Device",
        )
    val peerId = "peer-${personaId.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"
    val stored =
        StoredProfileIdentity(
            peerId = ReplicaId(peerId),
            masterPrivateKeyHex = null,
            masterPublicKeyHex = personaId.value,
            deviceDidKey = deviceIdentity.didKey.value,
            deviceEncryptionPrivateKeyHex = sealPriv.encodePkcs8().toHexString(),
            deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
            personaId = personaId.value,
            inceptionWireHex = inceptionBundle.wireHex,
            deviceSealAnnouncementJson =
                Json.encodeToString(DeviceSealAnnouncement.serializer(), announcement),
        )
    store.write(LavaIdentityStore.Companion.SelfIdentityKey, stored)
    store.write(
        LavaIdentityStore.Companion.DeviceSealAnnouncementsKey,
        existingAnnouncements + (storedPersona.key.id.value to announcement),
    )
    return AdoptedPersonaResult(storedPersona, inceptionBundle, deviceKeyPair, peerId, announcement)
}

@OptIn(IdentityInternalApi::class)
private suspend fun adoptPairedPersonaInStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore,
    personaStore: PersonaStore,
    personaCache: PersonaCache,
    json: Json,
    personaKey: PersonaDeviceKey,
    statementsWireHex: List<String>,
    sealPrivateKey: SealPrivateKey,
    friendlyName: String,
    personalSyncSecret: ByteArray,
    peerAnnouncements: List<DeviceSealAnnouncement>,
    existingAnnouncements: Map<String, DeviceSealAnnouncement>,
): AdoptedPersonaResult? = runSuspendCatching {
    val statements = statementsWireHex.mapNotNull { hex ->
        runCatching { PersonaStatement.decode(hex.hexToByteArray()) }.getOrNull()
    }
    val inception =
        statements.filterIsInstance<Inception>().firstOrNull() ?: return@runSuspendCatching null
    val keyScheme = deviceKeyStore.keyScheme
    val baseGraph = PersonaGraph.of(inception, keyScheme) ?: return@runSuspendCatching null
    val rest = statements.filter { it != inception }
    val graph = if (rest.isEmpty()) baseGraph else baseGraph.merge(rest, keyScheme).graph
    if (graph.isRetired || !graph.isValid(personaKey.id)) {
        return@runSuspendCatching null
    }
    val adopted = personaStore.adopt(personaKey, graph) ?: return@runSuspendCatching null
    val bundle = InceptionBundle.of(inception)
    val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
    val sealPub = sealPrivateKey.publicKey
    val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPrivateKey, sealPub)
    val ownAnnouncement =
        DeviceSealAnnouncement.create(
            deviceKey = adopted.key,
            personaId = inception.persona,
            sealPublicKey = sealPub,
            friendlyName = friendlyName.ifBlank { "Lava Device" },
        )
    val existingSelf = store.read(LavaIdentityStore.Companion.SelfIdentityKey)
    val peerId =
        existingSelf?.peerId?.value
            ?: "peer-${inception.persona.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"
    val stored =
        StoredProfileIdentity(
            peerId = ReplicaId(peerId),
            masterPrivateKeyHex = null,
            masterPublicKeyHex = inception.persona.value,
            deviceDidKey = deviceIdentity.didKey.value,
            deviceEncryptionPrivateKeyHex = sealPrivateKey.encodePkcs8().toHexString(),
            deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
            personalSyncSecretHex = personalSyncSecret.toHexString(),
            personaId = inception.persona.value,
            inceptionWireHex = bundle.wireHex,
            deviceSealAnnouncementJson =
                json.encodeToString(DeviceSealAnnouncement.serializer(), ownAnnouncement),
        )
    store.write(LavaIdentityStore.PersonalSyncSecretKey, personalSyncSecret)
    store.write(LavaIdentityStore.Companion.SelfIdentityKey, stored)

    val announcementsMap = existingAnnouncements.toMutableMap()
    val adoptedGraph = personaStore.graph(inception.persona) ?: graph
    for (peerAnn in peerAnnouncements) {
        if (peerAnn.verify(graph = adoptedGraph, cache = personaCache)) {
            announcementsMap[peerAnn.payload.deviceDidKey] = peerAnn
        }
    }
    announcementsMap[adopted.key.id.value] = ownAnnouncement
    store.write(LavaIdentityStore.Companion.DeviceSealAnnouncementsKey, announcementsMap)
    AdoptedPersonaResult(adopted, bundle, deviceKeyPair, peerId, ownAnnouncement)
}
    .getOrNull()

@OptIn(IdentityInternalApi::class)
private suspend fun adoptStatementsInStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore,
    personaStore: PersonaStore,
    deviceKey: PersonaDeviceKey,
    statementsWireHex: List<String>,
    existingLocalKeyPair: DeviceKeyPair?,
    existingAnnouncements: Map<String, DeviceSealAnnouncement>,
): AdoptedPersonaResult? = runSuspendCatching {
    val statements = statementsWireHex.mapNotNull { hex ->
        PersonaStatement.decode(hex.hexToByteArray())
    }
    val inception = statements.filterIsInstance<Inception>().first()
    val keyScheme = deviceKeyStore.keyScheme
    val baseGraph = checkNotNull(PersonaGraph.of(inception, keyScheme))
    val rest = statements.filter { it != inception }
    val graph = if (rest.isEmpty()) baseGraph else baseGraph.merge(rest, keyScheme).graph
    val adopted = personaStore.adopt(deviceKey, graph) ?: return@runSuspendCatching null
    val bundle = InceptionBundle.of(inception)
    val existing = store.read(LavaIdentityStore.Companion.SelfIdentityKey)
    val deviceIdentity =
        existingLocalKeyPair?.deviceIdentity ?: DeviceIdentity(deviceKeyStore.deviceKey())
    val sealPriv =
        existingLocalKeyPair?.sealPrivateKey
            ?: existing
                ?.deviceEncryptionPrivateKeyHex
                ?.takeIf { it.isNotBlank() }
                ?.let { SealPrivateKey.decodePkcs8(it.hexToByteArray()) }
            ?: SealPrivateKey.generate()
    val sealPub = sealPriv.publicKey
    val newAnnouncement =
        DeviceSealAnnouncement.create(
            deviceKey = adopted.key,
            personaId = inception.persona,
            sealPublicKey = sealPub,
            friendlyName = "Paired Device",
        )
    val peerId =
        existing?.peerId?.value
            ?: "peer-${inception.persona.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"
    val updatedStored =
        (existing
                ?: StoredProfileIdentity(
                    peerId = ReplicaId(peerId),
                    masterPublicKeyHex = inception.persona.value,
                    deviceDidKey = deviceIdentity.didKey.value,
                    deviceEncryptionPrivateKeyHex = sealPriv.encodePkcs8().toHexString(),
                    deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
                ))
            .copy(
                masterPublicKeyHex = inception.persona.value,
                personaId = inception.persona.value,
                inceptionWireHex = bundle.wireHex,
                deviceSealAnnouncementJson =
                    Json.encodeToString(DeviceSealAnnouncement.serializer(), newAnnouncement),
            )
    store.write(LavaIdentityStore.Companion.SelfIdentityKey, updatedStored)
    store.write(
        LavaIdentityStore.Companion.DeviceSealAnnouncementsKey,
        existingAnnouncements + (adopted.key.id.value to newAnnouncement),
    )
    AdoptedPersonaResult(
        adopted,
        bundle,
        DeviceKeyPair(deviceIdentity, sealPriv, sealPub),
        peerId,
        newAnnouncement,
    )
}
    .getOrNull()

private suspend fun revokePersonaKeyInStore(
    store: DurableStore,
    persona: StoredPersona?,
    personaStore: PersonaStore,
    localDeviceDidKey: String?,
    deviceDidKey: String,
): DeviceRevocationResult {
    if (persona == null) return DeviceRevocationResult.Refused("No active Persona")
    val targetKey =
        runCatching { DidKey.parse(deviceDidKey) }.getOrNull()
            ?: return DeviceRevocationResult.Refused("Invalid device key: $deviceDidKey")
    val currentDeviceDidKey =
        localDeviceDidKey
            ?: runSuspendCatching {
                store.read(LavaIdentityStore.Companion.SelfIdentityKey)?.deviceDidKey
            }
                .getOrNull()
    if (deviceDidKey == currentDeviceDidKey || deviceDidKey == persona.key.id.value) {
        return DeviceRevocationResult.Refused("Cannot revoke the current device")
    }
    val outcome =
        try {
            personaStore.revoke(
                persona = persona.id,
                by = persona.key,
                key = targetKey,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: IllegalArgumentException) {
            return DeviceRevocationResult.Refused(
                e.message ?: "Failed to revoke device $deviceDidKey",
            )
        } catch (e: IllegalStateException) {
            return DeviceRevocationResult.Refused(
                e.message ?: "Failed to revoke device $deviceDidKey",
            )
        }
    return mapRevocationOutcome(deviceDidKey, outcome)
}

private fun mapRevocationOutcome(
    deviceDidKey: String,
    outcome: RevocationOutcome,
): DeviceRevocationResult =
    when (outcome) {
        is RevocationOutcome.Revoked -> {
            val hosts =
                outcome.hostsToTell.map { authority ->
                    when (authority) {
                        is GrantAuthority.Key -> authority.signer.value
                        is GrantAuthority.Persona ->
                            "${authority.persona.value} (${authority.signer.value})"
                    }
                }
            DeviceRevocationResult.Revoked(deviceDidKey = deviceDidKey, hostsToTell = hosts)
        }
        is RevocationOutcome.Refused -> DeviceRevocationResult.Refused(outcome.reason)
    }

@OptIn(IdentityInternalApi::class)
private suspend fun bootstrapIdentityInStore(
    store: DurableStore,
    deviceKeyStore: DeviceKeyStore,
    dispatcher: CoroutineDispatcher,
    personaStore: PersonaStore?,
): StoredProfileIdentity =
    withContext(dispatcher) {
        val existing = runSuspendCatching {
            store.read(LavaIdentityStore.Companion.SelfIdentityKey)
        }
            .getOrNull()
        if (existing != null) return@withContext existing

        val recoveryPhrase = RecoveryPhrase.generate()
        val activePersonaStore =
            personaStore ?: PersonaStore.open(personaBackingStore(store), deviceKeyStore)
        val recoverySource = RecoveryKeySource { salt ->
            recoveryPhrase.deriveRecordedRecovery(salt)
        }
        val persona =
            activePersonaStore.mint(
                random = kotlin.random.Random.Default,
                recovery = listOf(recoverySource),
            )
        val graph = checkNotNull(activePersonaStore.graph(persona.id))
        val inceptionStatement = graph.statements.filterIsInstance<Inception>().first()
        val bundle = InceptionBundle.of(inceptionStatement)

        val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
        val sealPrivateKey = SealPrivateKey.generate()
        val sealPublicKey = sealPrivateKey.publicKey

        val announcement =
            DeviceSealAnnouncement.create(
                deviceKey = persona.key,
                personaId = persona.id,
                sealPublicKey = sealPublicKey,
                friendlyName = "Lava Device",
            )

        val peerId = "peer-${persona.id.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

        val stored =
            StoredProfileIdentity(
                peerId = ReplicaId(peerId),
                masterPrivateKeyHex = null,
                masterPublicKeyHex = persona.id.value,
                deviceDidKey = deviceIdentity.didKey.value,
                deviceEncryptionPrivateKeyHex = sealPrivateKey.encodePkcs8().toHexString(),
                deviceEncryptionPublicKeyHex = sealPublicKey.encoded().toHexString(),
                personaId = persona.id.value,
                inceptionWireHex = bundle.wireHex,
                deviceSealAnnouncementJson =
                    Json.encodeToString(DeviceSealAnnouncement.serializer(), announcement),
            )
        store.write(LavaIdentityStore.Companion.SelfIdentityKey, stored)
        store.write(
            LavaIdentityStore.Companion.DeviceSealAnnouncementsKey,
            mapOf(persona.key.id.value to announcement),
        )
        stored
    }

private data class PersonaMergeOutcome(
    val merge: PersonaMerge,
    val anomalies: List<PersonaAnomalyRecord>,
    val anomaliesChanged: Boolean,
)

private suspend fun mergePersonaStatementsInStore(
    store: DurableStore,
    persona: StoredPersona,
    personaStore: PersonaStore,
    incomingWireBlobs: List<ByteArray>,
    existingAnomalies: List<PersonaAnomalyRecord>,
): PersonaMergeOutcome? {
    val statements = incomingWireBlobs.mapNotNull { wire ->
        runCatching { PersonaStatement.decode(wire) }
            .getOrNull()
            ?.takeIf { stmt -> stmt is PersonaScopedStatement && stmt.persona == persona.id }
    }
    if (statements.isEmpty()) return null

    val mergeResult = personaStore.merge(persona.id, statements)
    val now = Clock.System.now().toEpochMilliseconds()
    val updated = existingAnomalies.toMutableList()
    val seenIds = updated.map { it.id }.toMutableSet()
    val newRecords = buildAnomalyRecords(persona, mergeResult, now, seenIds)
    if (newRecords.isNotEmpty()) {
        updated.addAll(newRecords)
        store.write(LavaIdentityStore.Companion.PersonaAnomaliesKey, updated)
    }
    return PersonaMergeOutcome(
        merge = mergeResult,
        anomalies = updated,
        anomaliesChanged = newRecords.isNotEmpty(),
    )
}

private fun buildAnomalyRecords(
    persona: StoredPersona,
    mergeResult: PersonaMerge,
    detectedAtMillis: Long,
    seenIds: MutableSet<String>,
): List<PersonaAnomalyRecord> {
    val added = mutableListOf<PersonaAnomalyRecord>()
    for (fork in mergeResult.newForks) {
        val firstHex = fork.first.hash.bytes.toHexString()
        val secondHex = fork.second.hash.bytes.toHexString()
        val id = "fork:${persona.id.value}:${fork.key.value}:$firstHex:$secondHex"
        if (seenIds.add(id)) {
            added.add(
                PersonaAnomalyRecord(
                    id = id,
                    personaId = persona.id.value,
                    kind = PersonaAnomalyKind.FORK,
                    deviceDidKey = fork.key.value,
                    proposerDidKey = fork.key.value,
                    statementHashHex = firstHex,
                    secondStatementHashHex = secondHex,
                    detectedAtMillis = detectedAtMillis,
                    acknowledged = false,
                ),
            )
        }
    }
    for (endorsement in mergeResult.endorsementsNotBy(setOf(persona.key.id))) {
        val hashHex = endorsement.hash.bytes.toHexString()
        val id = "endorsement:${persona.id.value}:$hashHex"
        if (seenIds.add(id)) {
            added.add(
                PersonaAnomalyRecord(
                    id = id,
                    personaId = persona.id.value,
                    kind = PersonaAnomalyKind.UNEXPECTED_ENDORSEMENT,
                    deviceDidKey = endorsement.key.value,
                    proposerDidKey = endorsement.proposer.value,
                    statementHashHex = hashHex,
                    secondStatementHashHex = null,
                    detectedAtMillis = detectedAtMillis,
                    acknowledged = false,
                ),
            )
        }
    }
    return added
}

private suspend fun acknowledgeAnomalyInStore(
    store: DurableStore,
    existing: List<PersonaAnomalyRecord>,
    anomalyId: String,
): List<PersonaAnomalyRecord>? {
    var changed = false
    val updated = existing.map { record ->
        if (record.id == anomalyId && !record.acknowledged) {
            changed = true
            record.copy(acknowledged = true)
        } else {
            record
        }
    }
    if (!changed) return null
    store.write(LavaIdentityStore.Companion.PersonaAnomaliesKey, updated)
    return updated
}

private suspend fun resolveAnomaliesForDeviceInStore(
    store: DurableStore,
    existing: List<PersonaAnomalyRecord>,
    personaId: String,
    revokedDidKey: String,
): List<PersonaAnomalyRecord>? {
    var changed = false
    val updated = existing.map { record ->
        val matchesDevice =
            record.deviceDidKey == revokedDidKey || record.proposerDidKey == revokedDidKey
        if (!record.acknowledged && record.personaId == personaId && matchesDevice) {
            changed = true
            record.copy(acknowledged = true)
        } else {
            record
        }
    }
    if (!changed) return null
    store.write(LavaIdentityStore.Companion.PersonaAnomaliesKey, updated)
    return updated
}

private val EmptyPersonaAnomaliesFlow: StateFlow<List<PersonaAnomalyRecord>> =
    MutableStateFlow<List<PersonaAnomalyRecord>>(emptyList()).asStateFlow()

private val EmptyPersonaGraphFlow: StateFlow<PersonaGraph?> =
    MutableStateFlow<PersonaGraph?>(null).asStateFlow()
