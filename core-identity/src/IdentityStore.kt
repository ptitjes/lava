@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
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
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStatement
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.identity.asStatementSigner
import us.tractat.kuilt.identity.endorseAsRecovery
import us.tractat.kuilt.identity.merge
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

/**
 * Domain Store responsible for managing local cryptographic identity credentials, Device Key pair,
 * Device Certificate, and the personal sync secret.
 *
 * This store is purely local and has zero awareness of networking or pairing protocols.
 */
public interface IdentityStore : AutoCloseable {
    override fun close() {}

    /** Reactive stream of the active local user identity state. */
    public val identityState: StateFlow<UserIdentityState?>

    /**
     * Returns whether a local user identity is already persisted, without bootstrapping a new one.
     */
    public suspend fun hasPersistedIdentity(): Boolean = identityState.value != null

    /** Retrieve or bootstrap the local user identity state. */
    public suspend fun getOrCreateIdentity(): UserIdentityState

    /** Retrieve the local [DeviceIdentity]. */
    public suspend fun getDeviceIdentity(): DeviceIdentity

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
     * Restore a User Master Identity from a 24-word recovery phrase, issue a fresh Device Key, and
     * persist the restored state to the store.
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

    /** Retrieve the active [StoredPersona] if initialized. */
    public suspend fun getActivePersona(): StoredPersona?

    /** Retrieve the non-secret public [InceptionBundle] for the active Persona. */
    public suspend fun getInceptionBundle(): InceptionBundle?

    /** Retrieve the local [DeviceSealAnnouncement] for this device. */
    public suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement?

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
    public suspend fun getOrCreatePairingDeviceKey(): us.tractat.kuilt.identity.PersonaDeviceKey

    /** Adopt a Persona from serialized [PersonaStatement] wire hex strings. */
    public suspend fun adoptPersonaStatements(statementsWireHex: List<String>): Boolean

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
            ?: (providedPersonaStore ?: PersonaStore.open(store, deviceKeyStore)).also {
                cachedPersonaStore = it
            }

    private suspend fun getPersonaCacheLocked(): PersonaCache =
        cachedPersonaCache
            ?: (providedPersonaCache
                    ?: PersonaCache.open(store, bound = 1024, keys = deviceKeyStore))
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

    override suspend fun getInceptionBundle(): InceptionBundle? {
        getOrCreateIdentity()
        return activeInceptionBundle
    }

    override suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement? {
        getOrCreateIdentity()
        return activeAnnouncement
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
                val recoverySource = RecoveryKeySource { salt ->
                    recoveryPhrase.deriveRecordedRecovery(salt)
                }
                val personaStore = getPersonaStoreLocked()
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

                val friendlyName = deviceName ?: "Lava Device"
                val announcement =
                    DeviceSealAnnouncement.create(
                        deviceKey = persona.key,
                        personaId = persona.id,
                        sealPublicKey = sealPub,
                        friendlyName = friendlyName,
                    )

                val peerId =
                    "peer-${persona.id.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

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
                store.write(SelfIdentityKey, stored)

                localDeviceKeyPair = deviceKeyPair
                localPeerId = peerId
                activePersona = persona
                activeInceptionBundle = bundle
                activeAnnouncement = announcement

                _identityState.value =
                    UserIdentityState(
                        userId = persona.id.value,
                        masterPublicKeyHex = persona.id.value,
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                        deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
                    )

                persona to bundle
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
                val inception = inceptionBundle.toInception()
                val personaId = inception.persona
                if (personaId.value != inceptionBundle.personaId) {
                    throw RecoveryKeyMismatchException(
                        "Inception bundle personaId (${inceptionBundle.personaId}) does not " +
                            "match Inception (${personaId.value})",
                    )
                }
                val baseGraph =
                    PersonaGraph.of(inception, KeyScheme.P256)
                        ?: throw IllegalArgumentException(
                            "Inception statement has an invalid signature",
                        )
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
                    else baseGraph.merge(extraStatements, KeyScheme.P256).graph
                check(!currentGraph.isRetired) {
                    "Persona ${personaId.value} has been retired and cannot be recovered"
                }

                val recoveryKey = recoveryPhrase.deriveP256DeviceKey(inceptionBundle.salt)
                val recoverySigner = recoveryKey.asStatementSigner()

                val replacementDeviceKey = deviceKeyStore.newPersonaKey()
                val replacementSealingKey =
                    PersonaSealingKey(deviceKeyStore.deviceKey().id.compressedPoint())

                val endorsementWrite =
                    currentGraph.endorseAsRecovery(
                        by = recoverySigner,
                        key = replacementDeviceKey.id,
                        sealingKey = replacementSealingKey,
                        rank = DeviceRank.Trusted,
                        recoveryIndex = emptyList(),
                    )
                if (endorsementWrite !is PersonaWrite.Written<*>) {
                    val reason =
                        (endorsementWrite as? PersonaWrite.Refused)?.reason ?: "Endorsement refused"
                    error("Failed to endorse recovery device: $reason")
                }
                val endorsedGraph =
                    currentGraph
                        .merge(
                            listOf(endorsementWrite.statement),
                            KeyScheme.P256,
                        )
                        .graph
                check(endorsedGraph.isValid(replacementDeviceKey.id)) {
                    "Recovery endorsement did not grant valid device key authority"
                }
                val personaStore = getPersonaStoreLocked()
                val storedPersona =
                    checkNotNull(personaStore.adopt(replacementDeviceKey, endorsedGraph))

                val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
                val sealPriv = SealPrivateKey.generate()
                val sealPub = sealPriv.publicKey
                val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)

                val friendlyName = deviceName ?: "Replacement Device"
                val announcement =
                    DeviceSealAnnouncement.create(
                        deviceKey = storedPersona.key,
                        personaId = personaId,
                        sealPublicKey = sealPub,
                        friendlyName = friendlyName,
                    )

                val peerId =
                    "peer-${personaId.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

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
                store.write(SelfIdentityKey, stored)

                localDeviceKeyPair = deviceKeyPair
                localPeerId = peerId
                activePersona = storedPersona
                activeInceptionBundle = inceptionBundle
                activeAnnouncement = announcement

                _identityState.value =
                    UserIdentityState(
                        userId = personaId.value,
                        masterPublicKeyHex = personaId.value,
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                        deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
                    )

                storedPersona
            }
        }

    override suspend fun getOrCreatePairingDeviceKey(): us.tractat.kuilt.identity.PersonaDeviceKey =
        withContext(dispatcher) {
            identityMutex.withLock {
                pendingPairingDeviceKey
                    ?: deviceKeyStore.newPersonaKey().also { pendingPairingDeviceKey = it }
            }
        }

    @OptIn(IdentityInternalApi::class)
    override suspend fun adoptPersonaStatements(statementsWireHex: List<String>): Boolean =
        withContext(dispatcher) {
            identityMutex.withLock {
                runCatching {
                        val statements = statementsWireHex.mapNotNull { hex ->
                            us.tractat.kuilt.identity.PersonaStatement.decode(hex.hexToByteArray())
                        }
                        val inception = statements.filterIsInstance<Inception>().first()
                        val baseGraph = checkNotNull(PersonaGraph.of(inception, KeyScheme.P256))
                        val rest = statements.filter { it != inception }
                        val graph =
                            if (rest.isEmpty()) baseGraph
                            else baseGraph.merge(rest, KeyScheme.P256).graph
                        val personaStore = getPersonaStoreLocked()
                        val deviceKey =
                            pendingPairingDeviceKey
                                ?: deviceKeyStore.newPersonaKey().also {
                                    pendingPairingDeviceKey = it
                                }
                        val adopted = personaStore.adopt(deviceKey, graph)
                        if (adopted != null) {
                            val bundle = InceptionBundle.of(inception)
                            activePersona = adopted
                            activeInceptionBundle = bundle
                            pendingPairingDeviceKey = null
                            val existing = store.read(SelfIdentityKey)
                            val sealPub =
                                localDeviceKeyPair?.sealPublicKey
                                    ?: existing
                                        ?.deviceEncryptionPublicKeyHex
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let {
                                            runCatching {
                                                SealPublicKey.decode(it.hexToByteArray())
                                            }
                                                .getOrNull()
                                        }
                            val newAnnouncement = sealPub?.let { pub ->
                                DeviceSealAnnouncement.create(
                                    deviceKey = adopted.key,
                                    personaId = inception.persona,
                                    sealPublicKey = pub,
                                    friendlyName = "Paired Device",
                                )
                            }
                            if (newAnnouncement != null) {
                                activeAnnouncement = newAnnouncement
                            }
                            if (existing != null) {
                                store.write(
                                    SelfIdentityKey,
                                    existing.copy(
                                        masterPublicKeyHex = inception.persona.value,
                                        personaId = inception.persona.value,
                                        inceptionWireHex = bundle.wireHex,
                                        deviceSealAnnouncementJson =
                                            newAnnouncement?.let {
                                                Json.encodeToString(
                                                    DeviceSealAnnouncement.serializer(),
                                                    it,
                                                )
                                            } ?: existing.deviceSealAnnouncementJson,
                                    ),
                                )
                            }
                            _identityState.value =
                                _identityState.value?.copy(
                                    userId = inception.persona.value,
                                    masterPublicKeyHex = inception.persona.value,
                                )
                            true
                        } else {
                            false
                        }
                    }
                    .getOrDefault(false)
            }
        }

    override suspend fun revokeDevice(deviceDidKey: String): Boolean =
        withContext(dispatcher) {
            identityMutex.withLock {
                val persona = activePersona ?: return@withLock false
                val targetKey =
                    runCatching { DidKey.parse(deviceDidKey) }.getOrNull() ?: return@withLock false
                val currentDeviceDidKey =
                    localDeviceKeyPair?.deviceIdentity?.didKey?.value
                        ?: runCatching { store.read(SelfIdentityKey)?.deviceDidKey }.getOrNull()
                if (deviceDidKey == currentDeviceDidKey) return@withLock false

                val personaStore = getPersonaStoreLocked()
                personaStore.revoke(
                    persona = persona.id,
                    by = persona.key,
                    key = targetKey,
                )
                true
            }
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

        val existing = runCatching { store.read(SelfIdentityKey) }.getOrNull()
        if (existing != null) {
            try {
                val pId = existing.personaId?.let { PersonaId.parse(it) }
                if (pId != null && existing.inceptionWireHex != null) {
                    val pStore = getPersonaStoreLocked()
                    activePersona = pStore.personas().firstOrNull { it.id == pId }
                    activeInceptionBundle =
                        InceptionBundle(existing.personaId, existing.inceptionWireHex)
                    if (existing.deviceSealAnnouncementJson != null) {
                        activeAnnouncement =
                            runCatching {
                                Json.decodeFromString(
                                    DeviceSealAnnouncement.serializer(),
                                    existing.deviceSealAnnouncementJson,
                                )
                            }
                                .getOrNull()
                    }
                } else {
                    activePersona = null
                    activeInceptionBundle = null
                    activeAnnouncement = null
                }

                val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
                val sealPriv =
                    SealPrivateKey.decodePkcs8(
                        existing.deviceEncryptionPrivateKeyHex.hexToByteArray(),
                    )
                val sealPub =
                    SealPublicKey.decode(
                        existing.deviceEncryptionPublicKeyHex.hexToByteArray(),
                    )
                val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)

                localDeviceKeyPair = deviceKeyPair
                localPeerId = existing.peerId.value

                val userId = existing.personaId ?: existing.masterPublicKeyHex
                _identityState.value =
                    UserIdentityState(
                        userId = userId,
                        masterPublicKeyHex = userId,
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                        deviceEncryptionPublicKeyHex = existing.deviceEncryptionPublicKeyHex,
                    )

                return@withLock deviceKeyPair
            } catch (_: Exception) {
                // Fall through to bootstrap below
            }
        }

        val pStore = getPersonaStoreLocked()
        val bootstrapped = bootstrap(store, deviceKeyStore, dispatcher, pStore)
        val pId = bootstrapped.personaId?.let { PersonaId.parse(it) }
        if (pId != null && bootstrapped.inceptionWireHex != null) {
            activePersona = pStore.personas().firstOrNull { it.id == pId }
            activeInceptionBundle =
                InceptionBundle(bootstrapped.personaId, bootstrapped.inceptionWireHex)
            if (bootstrapped.deviceSealAnnouncementJson != null) {
                activeAnnouncement =
                    runCatching {
                        Json.decodeFromString(
                            DeviceSealAnnouncement.serializer(),
                            bootstrapped.deviceSealAnnouncementJson,
                        )
                    }
                        .getOrNull()
            }
        } else {
            activePersona = null
            activeInceptionBundle = null
            activeAnnouncement = null
        }

        val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
        val sealPriv =
            SealPrivateKey.decodePkcs8(
                bootstrapped.deviceEncryptionPrivateKeyHex.hexToByteArray(),
            )
        val sealPub =
            SealPublicKey.decode(
                bootstrapped.deviceEncryptionPublicKeyHex.hexToByteArray(),
            )
        val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPriv, sealPub)

        localDeviceKeyPair = deviceKeyPair
        localPeerId = bootstrapped.peerId.value

        val userId = bootstrapped.personaId ?: bootstrapped.masterPublicKeyHex
        _identityState.value =
            UserIdentityState(
                userId = userId,
                masterPublicKeyHex = userId,
                deviceDidKey = deviceIdentity.didKey.value,
                deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                deviceEncryptionPublicKeyHex = bootstrapped.deviceEncryptionPublicKeyHex,
            )

        deviceKeyPair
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

        public val PersonalSyncSecretKey: StoreKey = StoreKey("identity/personal_sync_secret")

        @OptIn(IdentityInternalApi::class)
        public suspend fun bootstrap(
            store: DurableStore,
            deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            personaStore: PersonaStore? = null,
        ): StoredProfileIdentity =
            withContext(dispatcher) {
                val existing = runCatching { store.read(SelfIdentityKey) }.getOrNull()
                if (existing != null) return@withContext existing

                val recoveryPhrase = RecoveryPhrase.generate()
                val activePersonaStore = personaStore ?: PersonaStore.open(store, deviceKeyStore)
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

                val peerId =
                    "peer-${persona.id.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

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
                store.write(SelfIdentityKey, stored)
                stored
            }
    }
}
