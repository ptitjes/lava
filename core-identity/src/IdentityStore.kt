@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.TypedStoreKey
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaSealingKey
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

    /** Retrieve or load the local [UserIdentity] and [DeviceKeyPair]. */
    public suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair>

    /** Retrieve the local [DeviceIdentity]. */
    public suspend fun getDeviceIdentity(): DeviceIdentity

    /** Retrieve the local device's Seal private key. */
    public suspend fun getDeviceSealPrivateKey(): SealPrivateKey

    /** Retrieve the local device's Seal public key. */
    public suspend fun getDeviceSealPublicKey(): SealPublicKey

    /** Retrieve the local peer identifier. */
    public suspend fun getPeerId(): String

    /** Retrieve the local device certificate, if available. */
    public suspend fun getDeviceCertificate(): DeviceCertificate?

    /** Issue a self-signed [DeviceCertificate] for the local device. */
    public suspend fun issueDeviceCertificate(): DeviceCertificate

    /** Issue a [DeviceCertificate] for a remote device by its hex-encoded public keys. */
    public suspend fun issueCertificateForDevice(
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
    ): DeviceCertificate

    /** Create a [DeviceCertificateState] snapshot for the local device. */
    public suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
        deviceName: String? = null,
    ): DeviceCertificateState

    /** Retrieve the local device's cryptographic keypair. */
    public suspend fun getLocalDeviceKeyPair(): DeviceKeyPair

    /** Retrieve the 32-byte personal sync secret for the local user. */
    public suspend fun getPersonalSyncSecret(): ByteArray

    /** Update or set the 32-byte personal sync secret for the local user. */
    public suspend fun setPersonalSyncSecret(secret: ByteArray)

    /**
     * Import a delegated identity (e.g. following secondary device pairing) and persist it to the
     * store.
     */
    public suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
    ): Boolean

    /**
     * Restore a User Master Identity from a 24-word recovery phrase, issue a fresh Device Key and
     * Device Certificate, and persist the restored state to the store.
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

    /** Retrieve the underlying Kuilt [PersonaStore]. */
    public suspend fun getPersonaStore(): PersonaStore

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
@Inject
public class LavaIdentityStore(
    private val store: DurableStore,
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityStore, AutoCloseable {

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(store, InMemoryDeviceKeyStore(), dispatcher)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMutex = Mutex()
    private var cachedPersonaStore: PersonaStore? = null

    private val _identityState = MutableStateFlow<UserIdentityState?>(null)
    override val identityState: StateFlow<UserIdentityState?> = _identityState.asStateFlow()

    private var localUserIdentity: UserIdentity? = null
    private var localDeviceKeyPair: DeviceKeyPair? = null
    private var localDeviceCertificate: DeviceCertificate? = null
    private var localPeerId: String? = null
    private var activePersona: StoredPersona? = null
    private var activeInceptionBundle: InceptionBundle? = null
    private var activeAnnouncement: DeviceSealAnnouncement? = null

    init {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                if (store.read(SelfIdentityKey) != null) {
                    getOrLoadIdentity()
                }
            }
        }
    }

    private suspend fun getPersonaStoreLocked(): PersonaStore =
        cachedPersonaStore
            ?: PersonaStore.open(store, deviceKeyStore).also { cachedPersonaStore = it }

    override suspend fun getPersonaStore(): PersonaStore = identityMutex.withLock {
        getPersonaStoreLocked()
    }

    override suspend fun getActivePersona(): StoredPersona? {
        getOrLoadIdentity()
        return activePersona
    }

    override suspend fun getInceptionBundle(): InceptionBundle? {
        getOrLoadIdentity()
        return activeInceptionBundle
    }

    override suspend fun getDeviceSealAnnouncement(): DeviceSealAnnouncement? {
        getOrLoadIdentity()
        return activeAnnouncement
    }

    override suspend fun hasPersistedIdentity(): Boolean = identityMutex.withLock {
        localUserIdentity != null ||
            runSuspendCatching { store.read(SelfIdentityKey) }.getOrNull() != null
    }

    override suspend fun getPeerId(): String {
        getOrLoadIdentity()
        return localPeerId ?: "peer-default"
    }

    override suspend fun getDeviceCertificate(): DeviceCertificate? {
        getOrLoadIdentity()
        return localDeviceCertificate
    }

    override suspend fun issueDeviceCertificate(): DeviceCertificate {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()
        return userIdentity.issueDeviceCertificate(
            deviceDidKey = deviceKeyPair.didKey,
            deviceSealPublicKey = deviceKeyPair.sealPublicKey,
        )
    }

    override suspend fun issueCertificateForDevice(
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
    ): DeviceCertificate {
        val (userIdentity, _) = getOrLoadIdentity()
        val sealPublicKeyBytes = encryptionPubKeyHex.hexToByteArray()
        return userIdentity.issueDeviceCertificate(
            deviceDidKey = signingPubKeyHex,
            deviceSealPublicKey = sealPublicKeyBytes,
        )
    }

    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        return deviceKeyPair
    }

    override suspend fun getDeviceIdentity(): DeviceIdentity {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        return deviceKeyPair.deviceIdentity
    }

    override suspend fun getDeviceSealPrivateKey(): SealPrivateKey {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        return deviceKeyPair.sealPrivateKey
    }

    override suspend fun getDeviceSealPublicKey(): SealPublicKey {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        return deviceKeyPair.sealPublicKey
    }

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
                        deviceKey = deviceKeyStore.deviceKey(),
                        personaId = persona.id,
                        sealPublicKey = sealPub,
                        friendlyName = friendlyName,
                    )

                val peerId =
                    "peer-${persona.id.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

                val compatUserIdentity = UserIdentity.generate()
                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = compatUserIdentity.privateKeyBytes?.toHexString(),
                        masterPublicKeyHex = compatUserIdentity.publicKeyBytes.toHexString(),
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceEncryptionPrivateKeyHex = sealPriv.encodePkcs8().toHexString(),
                        deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
                        deviceCertificate = null,
                        personaId = persona.id.value,
                        inceptionWireHex = bundle.wireHex,
                        deviceSealAnnouncementJson =
                            Json.encodeToString(DeviceSealAnnouncement.serializer(), announcement),
                    )
                store.write(SelfIdentityKey, stored)

                localUserIdentity = compatUserIdentity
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

    @OptIn(IdentityInternalApi::class)
    override suspend fun restorePersona(
        recoveryPhrase: RecoveryPhrase,
        inceptionBundle: InceptionBundle,
        deviceName: String?,
    ): StoredPersona =
        withContext(dispatcher) {
            identityMutex.withLock {
                val inception = inceptionBundle.toInception()
                val personaId = inception.persona
                val baseGraph = checkNotNull(PersonaGraph.of(inception, KeyScheme.P256))

                val recoveryKey = recoveryPhrase.deriveP256DeviceKey(inceptionBundle.salt)
                val recoverySigner = recoveryKey.asStatementSigner()

                val replacementDeviceKey = deviceKeyStore.newPersonaKey()
                val replacementSealingKey =
                    PersonaSealingKey(deviceKeyStore.deviceKey().id.compressedPoint())

                val endorsementWrite =
                    baseGraph.endorseAsRecovery(
                        by = recoverySigner,
                        key = replacementDeviceKey.id,
                        sealingKey = replacementSealingKey,
                        rank = DeviceRank.Trusted,
                        recoveryIndex = emptyList(),
                    )
                val endorsedGraph =
                    baseGraph
                        .merge(
                            listOf((endorsementWrite as PersonaWrite.Written<*>).statement),
                            KeyScheme.P256,
                        )
                        .graph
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
                        deviceKey = deviceKeyStore.deviceKey(),
                        personaId = personaId,
                        sealPublicKey = sealPub,
                        friendlyName = friendlyName,
                    )

                val peerId =
                    "peer-${personaId.value.take(8)}-${deviceIdentity.didKey.value.takeLast(4)}"

                val compatUserIdentity = UserIdentity.generate()
                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = compatUserIdentity.privateKeyBytes?.toHexString(),
                        masterPublicKeyHex = compatUserIdentity.publicKeyBytes.toHexString(),
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceEncryptionPrivateKeyHex = sealPriv.encodePkcs8().toHexString(),
                        deviceEncryptionPublicKeyHex = sealPub.encoded().toHexString(),
                        deviceCertificate = null,
                        personaId = personaId.value,
                        inceptionWireHex = inceptionBundle.wireHex,
                        deviceSealAnnouncementJson =
                            Json.encodeToString(DeviceSealAnnouncement.serializer(), announcement),
                    )
                store.write(SelfIdentityKey, stored)

                localUserIdentity = compatUserIdentity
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
    ): UserIdentityState {
        val bundle = bundleText?.takeIf { it.isNotBlank() }?.let { InceptionBundle.parse(it) }
        return if (bundle != null) {
            val parsedPhrase = RecoveryPhrase.parse(phrase)
            restorePersona(parsedPhrase, bundle)
            getOrCreateIdentity()
        } else {
            restoreFromRecoveryPhrase(phrase)
        }
    }

    override suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair> =
        identityMutex.withLock {
            val currentIdentity = localUserIdentity
            val currentDevice = localDeviceKeyPair
            if (currentIdentity != null && currentDevice != null) {
                return@withLock currentIdentity to currentDevice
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

                    val masterPriv =
                        existing.masterPrivateKeyHex?.takeIf { it.isNotBlank() }?.hexToByteArray()
                    val masterPub = existing.masterPublicKeyHex.hexToByteArray()
                    val userIdentity = UserIdentity.fromKeyBytes(masterPriv, masterPub)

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

                    localUserIdentity = userIdentity
                    localDeviceKeyPair = deviceKeyPair
                    localDeviceCertificate = existing.deviceCertificate
                    localPeerId = existing.peerId.value

                    _identityState.value =
                        UserIdentityState(
                            userId = userIdentity.userId,
                            masterPublicKeyHex = existing.masterPublicKeyHex,
                            deviceDidKey = deviceIdentity.didKey.value,
                            deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                            deviceEncryptionPublicKeyHex = existing.deviceEncryptionPublicKeyHex,
                        )

                    return@withLock userIdentity to deviceKeyPair
                } catch (_: Exception) {
                    // Fall through to bootstrap below
                }
            }

            val bootstrapped = bootstrap(store, deviceKeyStore, dispatcher)
            val pId = bootstrapped.personaId?.let { PersonaId.parse(it) }
            if (pId != null && bootstrapped.inceptionWireHex != null) {
                val pStore = getPersonaStoreLocked()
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

            val masterPriv =
                bootstrapped.masterPrivateKeyHex?.takeIf { it.isNotBlank() }?.hexToByteArray()
            val masterPub = bootstrapped.masterPublicKeyHex.hexToByteArray()
            val userIdentity = UserIdentity.fromKeyBytes(masterPriv, masterPub)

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

            localUserIdentity = userIdentity
            localDeviceKeyPair = deviceKeyPair
            localDeviceCertificate = bootstrapped.deviceCertificate
            localPeerId = bootstrapped.peerId.value

            _identityState.value =
                UserIdentityState(
                    userId = userIdentity.userId,
                    masterPublicKeyHex = bootstrapped.masterPublicKeyHex,
                    deviceDidKey = deviceIdentity.didKey.value,
                    deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                    deviceEncryptionPublicKeyHex = bootstrapped.deviceEncryptionPublicKeyHex,
                )

            userIdentity to deviceKeyPair
        }

    override suspend fun getOrCreateIdentity(): UserIdentityState {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()
        return UserIdentityState(
            userId = userIdentity.userId,
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            deviceDidKey = deviceKeyPair.didKey.value,
            deviceSigningPublicKeyHex = deviceKeyPair.didKey.value,
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
        )
    }

    override suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
        deviceName: String?,
    ): DeviceCertificateState =
        withContext(dispatcher) {
            val (userIdentity, _) = getOrLoadIdentity()
            val cert =
                issueCertificateForDevice(
                    signingPubKeyHex = deviceSigningPubKeyHex,
                    encryptionPubKeyHex = deviceEncryptionPubKeyHex,
                )
            DeviceCertificateState(
                userId = userIdentity.userId,
                deviceDidKey = deviceSigningPubKeyHex,
                deviceSigningPublicKeyHex = deviceSigningPubKeyHex,
                deviceEncryptionPublicKeyHex = deviceEncryptionPubKeyHex,
                signatureHex = cert.signature.toHexString(),
                issuedAt = cert.issuedAt,
                deviceName = deviceName,
            )
        }

    override suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
    ): Boolean = identityMutex.withLock {
        withContext(dispatcher) {
            val masterPubKeyBytes = masterPublicKeyHex.hexToByteArray()

            val isValid =
                UserIdentity.verifyCertificateSignature(
                    masterPublicKeyBytes = masterPubKeyBytes,
                    certificate = deviceCertificate,
                )
            if (!isValid) return@withContext false

            val localDeviceIdentity =
                localDeviceKeyPair?.deviceIdentity ?: DeviceIdentity(deviceKeyStore.deviceKey())
            val localSealPrivateKey =
                localDeviceKeyPair?.sealPrivateKey
                    ?: runCatching {
                        store.read(SelfIdentityKey)?.deviceEncryptionPrivateKeyHex?.let {
                            SealPrivateKey.decodePkcs8(it.hexToByteArray())
                        }
                    }
                        .getOrNull()
                    ?: SealPrivateKey.generate()
            val localSealPublicKey = localSealPrivateKey.publicKey

            if (deviceCertificate.payload.deviceDidKey != localDeviceIdentity.didKey.value) {
                return@withContext false
            }
            if (
                !deviceCertificate.payload.deviceSealPublicKey.contentEquals(
                    localSealPublicKey.encoded(),
                )
            ) {
                return@withContext false
            }

            val peerId =
                "peer-${deviceCertificate.payload.userId.take(8)}-${localDeviceIdentity.didKey.value.takeLast(4)}"

            val stored =
                StoredProfileIdentity(
                    peerId = ReplicaId(peerId),
                    masterPrivateKeyHex = null,
                    masterPublicKeyHex = masterPublicKeyHex,
                    deviceDidKey = localDeviceIdentity.didKey.value,
                    deviceEncryptionPrivateKeyHex = localSealPrivateKey.encodePkcs8().toHexString(),
                    deviceEncryptionPublicKeyHex = localSealPublicKey.encoded().toHexString(),
                    deviceCertificate = deviceCertificate,
                    personalSyncSecretHex = store.read(SelfIdentityKey)?.personalSyncSecretHex,
                )

            store.write(SelfIdentityKey, stored)

            val userIdentity = UserIdentity.fromPublicKeyBytes(masterPubKeyBytes)
            val deviceKeyPair =
                DeviceKeyPair(localDeviceIdentity, localSealPrivateKey, localSealPublicKey)

            localUserIdentity = userIdentity
            localDeviceKeyPair = deviceKeyPair
            localDeviceCertificate = deviceCertificate
            localPeerId = peerId
            activePersona = null
            activeInceptionBundle = null
            activeAnnouncement = null

            _identityState.value =
                UserIdentityState(
                    userId = deviceCertificate.payload.userId,
                    masterPublicKeyHex = masterPublicKeyHex,
                    deviceDidKey = localDeviceIdentity.didKey.value,
                    deviceSigningPublicKeyHex = localDeviceIdentity.didKey.value,
                    deviceEncryptionPublicKeyHex = localSealPublicKey.encoded().toHexString(),
                )
            true
        }
    }

    override suspend fun restoreFromRecoveryPhrase(phrase: String): UserIdentityState =
        withContext(dispatcher) {
            val recoveryPhrase = RecoveryPhrase.parse(phrase)
            val userIdentity = UserIdentity.fromRecoveryPhrase(recoveryPhrase)

            identityMutex.withLock {
                val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
                val sealPrivateKey = SealPrivateKey.generate()
                val sealPublicKey = sealPrivateKey.publicKey
                val deviceKeyPair = DeviceKeyPair(deviceIdentity, sealPrivateKey, sealPublicKey)

                val cert =
                    userIdentity.issueDeviceCertificate(
                        deviceDidKey = deviceIdentity.didKey,
                        deviceSealPublicKey = sealPublicKey,
                    )
                val peerId =
                    "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"

                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = userIdentity.privateKeyBytes?.toHexString(),
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceEncryptionPrivateKeyHex = sealPrivateKey.encodePkcs8().toHexString(),
                        deviceEncryptionPublicKeyHex = sealPublicKey.encoded().toHexString(),
                        deviceCertificate = cert,
                        personaId = activePersona?.id?.value,
                        inceptionWireHex = activeInceptionBundle?.wireHex,
                        deviceSealAnnouncementJson =
                            activeAnnouncement?.let {
                                Json.encodeToString(DeviceSealAnnouncement.serializer(), it)
                            },
                    )
                store.write(SelfIdentityKey, stored)

                localUserIdentity = userIdentity
                localDeviceKeyPair = deviceKeyPair
                localDeviceCertificate = cert
                localPeerId = peerId

                val state =
                    UserIdentityState(
                        userId = userIdentity.userId,
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceSigningPublicKeyHex = deviceIdentity.didKey.value,
                        deviceEncryptionPublicKeyHex = sealPublicKey.encoded().toHexString(),
                    )
                _identityState.value = state
                state
            }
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
        ): StoredProfileIdentity =
            withContext(dispatcher) {
                val existing = runCatching { store.read(SelfIdentityKey) }.getOrNull()
                if (existing != null) return@withContext existing

                val recoveryPhrase = RecoveryPhrase.generate()
                val personaStore = PersonaStore.open(store, deviceKeyStore)
                val recoverySource = RecoveryKeySource { salt ->
                    recoveryPhrase.deriveRecordedRecovery(salt)
                }
                val persona =
                    personaStore.mint(
                        random = kotlin.random.Random.Default,
                        recovery = listOf(recoverySource),
                    )
                val graph = checkNotNull(personaStore.graph(persona.id))
                val inceptionStatement = graph.statements.filterIsInstance<Inception>().first()
                val bundle = InceptionBundle.of(inceptionStatement)

                val userIdentity = UserIdentity.generate()
                val deviceIdentity = DeviceIdentity(deviceKeyStore.deviceKey())
                val sealPrivateKey = SealPrivateKey.generate()
                val sealPublicKey = sealPrivateKey.publicKey

                val cert =
                    userIdentity.issueDeviceCertificate(
                        deviceDidKey = deviceIdentity.didKey,
                        deviceSealPublicKey = sealPublicKey,
                    )

                val announcement =
                    DeviceSealAnnouncement.create(
                        deviceKey = deviceKeyStore.deviceKey(),
                        personaId = persona.id,
                        sealPublicKey = sealPublicKey,
                        friendlyName = "Lava Device",
                    )

                val peerId =
                    "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"

                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = userIdentity.privateKeyBytes?.toHexString(),
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                        deviceDidKey = deviceIdentity.didKey.value,
                        deviceEncryptionPrivateKeyHex = sealPrivateKey.encodePkcs8().toHexString(),
                        deviceEncryptionPublicKeyHex = sealPublicKey.encoded().toHexString(),
                        deviceCertificate = cert,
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
