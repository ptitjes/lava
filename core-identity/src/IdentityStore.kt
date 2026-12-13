@file:Suppress("TooManyFunctions", "LongMethod")

package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.StoreKey
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Clock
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
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId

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

    /** Retrieve or bootstrap the local user identity state. */
    public suspend fun getOrCreateIdentity(): UserIdentityState

    /** Retrieve or load the local [UserIdentity] and [DeviceKeyPair]. */
    public suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair>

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

    public companion object {
        public object SelfIdentityKey :
            StoreKey<StoredProfileIdentity>(
                "identity/self.json",
                StoredProfileIdentity.serializer(),
            )

        public suspend fun hasPersistedIdentity(store: DurableStore): Boolean =
            store.read(SelfIdentityKey) != null

        public suspend fun getPersistedPeerId(store: DurableStore): String? =
            store.read(SelfIdentityKey)?.peerId?.value

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrap(store, dispatcher)
    }
}

public fun IdentityStore(
    store: DurableStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): IdentityStore = LavaIdentityStore(store, dispatcher)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<IdentityStore>())
@Inject
public class LavaIdentityStore(
    private val store: DurableStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityStore, AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMutex = Mutex()

    private val _identityState = MutableStateFlow<UserIdentityState?>(null)
    override val identityState: StateFlow<UserIdentityState?> = _identityState.asStateFlow()

    private var localUserIdentity: UserIdentity? = null
    private var localDeviceKeyPair: DeviceKeyPair? = null
    private var localDeviceCertificate: DeviceCertificate? = null
    private var localPeerId: String? = null

    init {
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runSuspendCatching {
                if (store.read(SelfIdentityKey) != null) {
                    getOrLoadIdentity()
                }
            }
        }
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
            deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
            deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
        )
    }

    override suspend fun issueCertificateForDevice(
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
    ): DeviceCertificate {
        val (userIdentity, _) = getOrLoadIdentity()
        val eddsa = CryptographyProvider.Default.get(EdDSA)
        val deviceSigningKey =
            eddsa
                .publicKeyDecoder(EdDSA.Curve.Ed25519)
                .decodeFromByteArray(
                    EdDSA.PublicKey.Format.RAW,
                    signingPubKeyHex.hexToByteArray(),
                )

        val ecdh = CryptographyProvider.Default.get(ECDH)
        val deviceEncryptionKey =
            ecdh
                .publicKeyDecoder(EC.Curve.P256)
                .decodeFromByteArray(
                    EC.PublicKey.Format.RAW,
                    encryptionPubKeyHex.hexToByteArray(),
                )

        return userIdentity.issueDeviceCertificate(
            deviceSigningPublicKey = deviceSigningKey,
            deviceEncryptionPublicKey = deviceEncryptionKey,
        )
    }

    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        return deviceKeyPair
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
                    val userIdentity =
                        if (existing.masterPrivateKeyHex.isNotBlank()) {
                            UserIdentity.fromKeyBytes(
                                privateKeyBytes = existing.masterPrivateKeyHex.hexToByteArray(),
                                publicKeyBytes = existing.masterPublicKeyHex.hexToByteArray(),
                            )
                        } else {
                            val dummyPrivateKey = ByteArray(32)
                            UserIdentity.fromKeyBytes(
                                privateKeyBytes = dummyPrivateKey,
                                publicKeyBytes = existing.masterPublicKeyHex.hexToByteArray(),
                            )
                        }
                    val deviceKeyPair =
                        DeviceKeyPair.fromKeyBytes(
                            signingPrivateKeyBytes =
                                existing.deviceSigningPrivateKeyHex.hexToByteArray(),
                            signingPublicKeyBytes =
                                existing.deviceSigningPublicKeyHex.hexToByteArray(),
                            encryptionPrivateKeyBytes =
                                existing.deviceEncryptionPrivateKeyHex.hexToByteArray(),
                            encryptionPublicKeyBytes =
                                existing.deviceEncryptionPublicKeyHex.hexToByteArray(),
                        )

                    localUserIdentity = userIdentity
                    localDeviceKeyPair = deviceKeyPair
                    localDeviceCertificate = existing.deviceCertificate
                    localPeerId = existing.peerId.value

                    _identityState.value =
                        UserIdentityState(
                            userId = userIdentity.userId,
                            masterPublicKeyHex = existing.masterPublicKeyHex,
                            deviceSigningPublicKeyHex = existing.deviceSigningPublicKeyHex,
                            deviceEncryptionPublicKeyHex = existing.deviceEncryptionPublicKeyHex,
                        )

                    return@withLock userIdentity to deviceKeyPair
                } catch (_: Exception) {
                    // Fall through to bootstrap below
                }
            }

            val bootstrapped = bootstrap(store, dispatcher)
            val userIdentity =
                UserIdentity.fromKeyBytes(
                    privateKeyBytes = bootstrapped.masterPrivateKeyHex.hexToByteArray(),
                    publicKeyBytes = bootstrapped.masterPublicKeyHex.hexToByteArray(),
                )
            val deviceKeyPair =
                DeviceKeyPair.fromKeyBytes(
                    signingPrivateKeyBytes =
                        bootstrapped.deviceSigningPrivateKeyHex.hexToByteArray(),
                    signingPublicKeyBytes = bootstrapped.deviceSigningPublicKeyHex.hexToByteArray(),
                    encryptionPrivateKeyBytes =
                        bootstrapped.deviceEncryptionPrivateKeyHex.hexToByteArray(),
                    encryptionPublicKeyBytes =
                        bootstrapped.deviceEncryptionPublicKeyHex.hexToByteArray(),
                )

            localUserIdentity = userIdentity
            localDeviceKeyPair = deviceKeyPair
            localDeviceCertificate = bootstrapped.deviceCertificate
            localPeerId = bootstrapped.peerId.value

            _identityState.value =
                UserIdentityState(
                    userId = userIdentity.userId,
                    masterPublicKeyHex = bootstrapped.masterPublicKeyHex,
                    deviceSigningPublicKeyHex = bootstrapped.deviceSigningPublicKeyHex,
                    deviceEncryptionPublicKeyHex = bootstrapped.deviceEncryptionPublicKeyHex,
                )

            userIdentity to deviceKeyPair
        }

    override suspend fun getOrCreateIdentity(): UserIdentityState {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()
        return UserIdentityState(
            userId = userIdentity.userId,
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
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
                deviceSigningPublicKeyHex = deviceSigningPubKeyHex,
                deviceEncryptionPublicKeyHex = deviceEncryptionPubKeyHex,
                signatureHex = cert.signature.toHexString(),
                issuedAt = Clock.System.now().toEpochMilliseconds(),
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

            val localDevice = DeviceKeyPair.generate()

            val deviceSigningKeyHex = deviceCertificate.payload.deviceSigningPublicKey.toHexString()
            val deviceEncryptionKeyHex =
                deviceCertificate.payload.deviceEncryptionPublicKey.toHexString()

            val peerId =
                "peer-${deviceCertificate.payload.userId.take(8)}-${deviceSigningKeyHex.take(4)}"

            val stored =
                StoredProfileIdentity(
                    peerId = ReplicaId(peerId),
                    masterPrivateKeyHex = "",
                    masterPublicKeyHex = masterPublicKeyHex,
                    deviceSigningPrivateKeyHex = localDevice.signingPrivateKeyBytes.toHexString(),
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPrivateKeyHex =
                        localDevice.encryptionPrivateKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex =
                        localDevice.encryptionPublicKeyBytes.toHexString(),
                    deviceCertificate = deviceCertificate,
                )

            store.write(SelfIdentityKey, stored)

            val dummyPrivateKey = ByteArray(32)
            val userIdentity =
                UserIdentity.fromKeyBytes(
                    privateKeyBytes = dummyPrivateKey,
                    publicKeyBytes = masterPubKeyBytes,
                )

            localUserIdentity = userIdentity
            localDeviceCertificate = deviceCertificate
            localPeerId = peerId

            _identityState.value =
                UserIdentityState(
                    userId = deviceCertificate.payload.userId,
                    masterPublicKeyHex = masterPublicKeyHex,
                    deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex =
                        localDevice.encryptionPublicKeyBytes.toHexString(),
                )
        }
        return true
    }

    override suspend fun restoreFromRecoveryPhrase(phrase: String): UserIdentityState =
        withContext(dispatcher) {
            val recoveryPhrase = RecoveryPhrase.parse(phrase)
            val userIdentity = UserIdentity.fromRecoveryPhrase(recoveryPhrase)

            identityMutex.withLock {
                val deviceKeyPair = DeviceKeyPair.generate()
                val cert =
                    userIdentity.issueDeviceCertificate(
                        deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                        deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
                    )
                val peerId =
                    "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"

                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = userIdentity.privateKeyBytes.toHexString(),
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                        deviceSigningPrivateKeyHex =
                            deviceKeyPair.signingPrivateKeyBytes.toHexString(),
                        deviceSigningPublicKeyHex =
                            deviceKeyPair.signingPublicKeyBytes.toHexString(),
                        deviceEncryptionPrivateKeyHex =
                            deviceKeyPair.encryptionPrivateKeyBytes.toHexString(),
                        deviceEncryptionPublicKeyHex =
                            deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                        deviceCertificate = cert,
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
                        deviceSigningPublicKeyHex =
                            deviceKeyPair.signingPublicKeyBytes.toHexString(),
                        deviceEncryptionPublicKeyHex =
                            deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                    )
                _identityState.value = state
                state
            }
        }

    override suspend fun getPersonalSyncSecret(): ByteArray = identityMutex.withLock {
        val existing = store.read(PersonalSyncSecretKey)
        if (existing != null && existing.isNotEmpty()) return@withLock existing
        val newSecret = kotlin.random.Random.nextBytes(32)
        store.write(PersonalSyncSecretKey, newSecret)
        newSecret
    }

    override suspend fun setPersonalSyncSecret(secret: ByteArray): Unit = identityMutex.withLock {
        store.write(PersonalSyncSecretKey, secret)
    }

    override fun close() {
        scope.cancel()
    }

    public companion object {
        public object SelfIdentityKey :
            StoreKey<StoredProfileIdentity>(
                "identity/self.json",
                StoredProfileIdentity.serializer(),
            )

        public object PersonalSyncSecretKey :
            StoreKey<ByteArray>("identity/personal_sync_secret", ByteArraySerializer())

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity =
            withContext(dispatcher) {
                val existing = runCatching { store.read(SelfIdentityKey) }.getOrNull()
                if (existing != null) return@withContext existing

                val userIdentity = UserIdentity.generate()
                val deviceKeyPair = DeviceKeyPair.generate()

                val cert =
                    userIdentity.issueDeviceCertificate(
                        deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                        deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
                    )

                val peerId =
                    "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"

                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = userIdentity.privateKeyBytes.toHexString(),
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                        deviceSigningPrivateKeyHex =
                            deviceKeyPair.signingPrivateKeyBytes.toHexString(),
                        deviceSigningPublicKeyHex =
                            deviceKeyPair.signingPublicKeyBytes.toHexString(),
                        deviceEncryptionPrivateKeyHex =
                            deviceKeyPair.encryptionPrivateKeyBytes.toHexString(),
                        deviceEncryptionPublicKeyHex =
                            deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                        deviceCertificate = cert,
                    )
                store.write(SelfIdentityKey, stored)
                stored
            }
    }
}
