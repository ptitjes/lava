package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.XDH
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.di.CoreScope
import io.github.ptitjes.lava.core.repository.DeviceCertificateState
import io.github.ptitjes.lava.core.repository.StoredProfileIdentity
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
import io.github.ptitjes.lava.core.util.runSuspendCatching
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
import kotlinx.io.buffered
import kotlinx.io.readByteArray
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

    public companion object {
        public suspend fun bootstrapSync(
            rootDirectory: kotlinx.io.files.Path,
            fileSystem: kotlinx.io.files.FileSystem = kotlinx.io.files.SystemFileSystem,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrapSync(rootDirectory, fileSystem)

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrap(store, dispatcher)
    }
}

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
                if (store.read(StoreKey("identity/self.json")) != null) {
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

        val xdh = CryptographyProvider.Default.get(XDH)
        val deviceEncryptionKey =
            xdh.publicKeyDecoder(XDH.Curve.X25519)
                .decodeFromByteArray(
                    XDH.PublicKey.Format.RAW,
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

            val selfBytes = store.read(StoreKey("identity/self.json"))
            if (selfBytes != null) {
                try {
                    val stored =
                        json.decodeFromString(
                            StoredProfileIdentity.serializer(),
                            selfBytes.decodeToString(),
                        )
                    val userIdentity =
                        if (stored.masterPrivateKeyHex.isNotBlank()) {
                            UserIdentity.fromKeyBytes(
                                privateKeyBytes = stored.masterPrivateKeyHex.hexToByteArray(),
                                publicKeyBytes = stored.masterPublicKeyHex.hexToByteArray(),
                            )
                        } else {
                            val dummyPrivateKey = ByteArray(32)
                            UserIdentity.fromKeyBytes(
                                privateKeyBytes = dummyPrivateKey,
                                publicKeyBytes = stored.masterPublicKeyHex.hexToByteArray(),
                            )
                        }
                    val deviceKeyPair =
                        DeviceKeyPair.fromKeyBytes(
                            signingPrivateKeyBytes =
                                stored.deviceSigningPrivateKeyHex.hexToByteArray(),
                            signingPublicKeyBytes =
                                stored.deviceSigningPublicKeyHex.hexToByteArray(),
                            encryptionPrivateKeyBytes =
                                stored.deviceEncryptionPrivateKeyHex.hexToByteArray(),
                            encryptionPublicKeyBytes =
                                stored.deviceEncryptionPublicKeyHex.hexToByteArray(),
                        )
                    localUserIdentity = userIdentity
                    localDeviceKeyPair = deviceKeyPair
                    localDeviceCertificate = stored.deviceCertificate
                    localPeerId = stored.peerId.value

                    _identityState.value =
                        UserIdentityState(
                            userId = stored.deviceCertificate.payload.userId,
                            masterPublicKeyHex = stored.masterPublicKeyHex,
                            deviceSigningPublicKeyHex =
                                deviceKeyPair.signingPublicKeyBytes.toHexString(),
                            deviceEncryptionPublicKeyHex =
                                deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                        )
                    return@withLock userIdentity to deviceKeyPair
                } catch (_: Exception) {
                    // fall through to regenerate if corrupted
                }
            }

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
                    deviceSigningPrivateKeyHex = deviceKeyPair.signingPrivateKeyBytes.toHexString(),
                    deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPrivateKeyHex =
                        deviceKeyPair.encryptionPrivateKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex =
                        deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                    deviceCertificate = cert,
                )
            store.writeAtomically(
                StoreKey("identity/self.json"),
                json.encodeToString(StoredProfileIdentity.serializer(), stored).encodeToByteArray(),
            )

            localUserIdentity = userIdentity
            localDeviceKeyPair = deviceKeyPair
            localDeviceCertificate = cert
            localPeerId = peerId

            _identityState.value =
                UserIdentityState(
                    userId = userIdentity.userId,
                    masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
                    deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex =
                        deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                )
            userIdentity to deviceKeyPair
        }

    override suspend fun getOrCreateIdentity(): UserIdentityState =
        withContext(dispatcher) {
            getOrLoadIdentity()
            _identityState.value ?: error("Failed to load user identity")
        }

    override suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
        deviceName: String?,
    ): DeviceCertificateState {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()

        val cert =
            userIdentity.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
            )

        return DeviceCertificateState(
            userId = cert.payload.userId,
            deviceSigningPublicKeyHex = cert.payload.deviceSigningPublicKey.toHexString(),
            deviceEncryptionPublicKeyHex = cert.payload.deviceEncryptionPublicKey.toHexString(),
            signatureHex = cert.signature.toHexString(),
            issuedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = deviceName,
        )
    }

    override suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
    ): Boolean {
        val masterPubKeyBytes = masterPublicKeyHex.hexToByteArray()
        val isValid = UserIdentity.verifyCertificateSignature(masterPubKeyBytes, deviceCertificate)
        if (!isValid) return false

        val (_, localDevice) = getOrLoadIdentity()
        identityMutex.withLock {
            val peerId = localPeerId ?: "peer-${deviceCertificate.payload.userId.take(8)}-sec"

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

            store.writeAtomically(
                StoreKey("identity/self.json"),
                json.encodeToString(StoredProfileIdentity.serializer(), stored).encodeToByteArray(),
            )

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

    override suspend fun getPersonalSyncSecret(): ByteArray = identityMutex.withLock {
        val key = StoreKey("identity/personal_sync_secret")
        val existing = store.read(key)
        if (existing != null && existing.isNotEmpty()) return@withLock existing
        val newSecret = kotlin.random.Random.nextBytes(32)
        store.writeAtomically(key, newSecret)
        newSecret
    }

    override suspend fun setPersonalSyncSecret(secret: ByteArray): Unit = identityMutex.withLock {
        val key = StoreKey("identity/personal_sync_secret")
        store.writeAtomically(key, secret)
    }

    override fun close() {
        scope.cancel()
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    private fun String.hexToByteArray(): ByteArray {
        val result = ByteArray(length / 2)
        for (i in result.indices) {
            val index = i * 2
            result[i] = substring(index, index + 2).toInt(16).toByte()
        }
        return result
    }

    public companion object {
        public suspend fun bootstrapSync(
            rootDirectory: kotlinx.io.files.Path,
            fileSystem: kotlinx.io.files.FileSystem = kotlinx.io.files.SystemFileSystem,
        ): StoredProfileIdentity {
            val json = Json { ignoreUnknownKeys = true }
            val identityDir = kotlinx.io.files.Path(rootDirectory, "identity")
            val selfPath = kotlinx.io.files.Path(identityDir, "self.json")
            if (fileSystem.exists(selfPath)) {
                try {
                    val bytes = fileSystem.source(selfPath).buffered().use { it.readByteArray() }
                    return json.decodeFromString(
                        StoredProfileIdentity.serializer(),
                        bytes.decodeToString(),
                    )
                } catch (_: Exception) {}
            }
            val userIdentity = UserIdentity.generate()
            val deviceKeyPair = DeviceKeyPair.generate()
            val cert =
                userIdentity.issueDeviceCertificate(
                    deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                    deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
                )
            fun ByteArray.toHex(): String =
                joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            val peerId =
                "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"
            val stored =
                StoredProfileIdentity(
                    peerId = ReplicaId(peerId),
                    masterPrivateKeyHex = userIdentity.privateKeyBytes.toHex(),
                    masterPublicKeyHex = userIdentity.publicKeyBytes.toHex(),
                    deviceSigningPrivateKeyHex = deviceKeyPair.signingPrivateKeyBytes.toHex(),
                    deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHex(),
                    deviceEncryptionPrivateKeyHex = deviceKeyPair.encryptionPrivateKeyBytes.toHex(),
                    deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHex(),
                    deviceCertificate = cert,
                )
            fileSystem.createDirectories(identityDir)
            val tempPath = kotlinx.io.files.Path(identityDir, "self.json.tmp")
            fileSystem.sink(tempPath).buffered().use { sink ->
                sink.write(
                    json
                        .encodeToString(StoredProfileIdentity.serializer(), stored)
                        .encodeToByteArray(),
                )
                sink.flush()
            }
            fileSystem.atomicMove(tempPath, selfPath)
            return stored
        }

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity =
            withContext(dispatcher) {
                val json = Json { ignoreUnknownKeys = true }
                val selfBytes = store.read(StoreKey("identity/self.json"))
                if (selfBytes != null) {
                    try {
                        return@withContext json.decodeFromString(
                            StoredProfileIdentity.serializer(),
                            selfBytes.decodeToString(),
                        )
                    } catch (_: Exception) {}
                }
                val userIdentity = UserIdentity.generate()
                val deviceKeyPair = DeviceKeyPair.generate()
                val cert =
                    userIdentity.issueDeviceCertificate(
                        deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                        deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
                    )
                fun ByteArray.toHex(): String =
                    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
                val peerId =
                    "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"
                val stored =
                    StoredProfileIdentity(
                        peerId = ReplicaId(peerId),
                        masterPrivateKeyHex = userIdentity.privateKeyBytes.toHex(),
                        masterPublicKeyHex = userIdentity.publicKeyBytes.toHex(),
                        deviceSigningPrivateKeyHex = deviceKeyPair.signingPrivateKeyBytes.toHex(),
                        deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHex(),
                        deviceEncryptionPrivateKeyHex =
                            deviceKeyPair.encryptionPrivateKeyBytes.toHex(),
                        deviceEncryptionPublicKeyHex =
                            deviceKeyPair.encryptionPublicKeyBytes.toHex(),
                        deviceCertificate = cert,
                    )
                store.writeAtomically(
                    StoreKey("identity/self.json"),
                    json
                        .encodeToString(StoredProfileIdentity.serializer(), stored)
                        .encodeToByteArray(),
                )
                stored
            }
    }
}
