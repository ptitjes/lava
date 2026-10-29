package io.github.ptitjes.lava.core.repository

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.XDH
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.util.runSuspendCatching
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import us.tractat.kuilt.ext.identity.DeviceCertificate
import us.tractat.kuilt.ext.identity.DeviceKeyPair
import us.tractat.kuilt.ext.identity.PairingQRCode
import us.tractat.kuilt.ext.identity.ShortAuthenticationCode
import us.tractat.kuilt.ext.identity.UserIdentity
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import kotlin.time.Clock

@Serializable
public data class StoredProfileIdentity(
    public val peerId: String,
    public val masterPrivateKeyHex: String,
    public val masterPublicKeyHex: String,
    public val deviceSigningPrivateKeyHex: String,
    public val deviceSigningPublicKeyHex: String,
    public val deviceEncryptionPrivateKeyHex: String,
    public val deviceEncryptionPublicKeyHex: String,
    public val deviceCertificate: DeviceCertificate,
)

public interface IdentityRepository : AutoCloseable {
    override fun close() {}
    public val identityState: StateFlow<UserIdentityState?>
    public suspend fun getOrCreateIdentity(): UserIdentityState
    public suspend fun createDeviceCertificate(deviceSigningPubKeyHex: String, deviceEncryptionPubKeyHex: String, deviceName: String? = null): DeviceCertificateState
    public suspend fun generatePairingPayload(ttlSeconds: Long = 180): PairingPayloadState
    public suspend fun verifyPairingPayload(payload: PairingPayloadState): Boolean
    public suspend fun verifySasCode(sasCode: String, payload: PairingPayloadState): Boolean
    public val trustedContacts: StateFlow<List<ContactCardState>>
    public suspend fun addTrustedContact(contact: ContactCardState)
    public suspend fun removeTrustedContact(userId: String)
    public val enrolledDevices: StateFlow<List<EnrolledDeviceState>>
    public suspend fun getCurrentDeviceName(): String = "Lava Device"
    public suspend fun updateCurrentDeviceName(name: String) {}
    public suspend fun enrollDevice(deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String, signatureHex: String? = null): EnrolledDeviceState
    public suspend fun revokeDevice(deviceId: String): Boolean
    public suspend fun authorizeSecondaryDevice(payload: PairingPayloadState, deviceName: String): DeviceCertificateState
    public suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
        deviceName: String = "Secondary Device",
        enrolledDevices: List<EnrolledDeviceState> = emptyList(),
    ): Boolean
    public suspend fun getPeerId(): String
    public suspend fun getDeviceCertificate(): DeviceCertificate?
    public suspend fun issueDeviceCertificate(): DeviceCertificate
    public suspend fun issueCertificateForDevice(signingPubKeyHex: String, encryptionPubKeyHex: String): DeviceCertificate
    public suspend fun getLocalDeviceKeyPair(): DeviceKeyPair
    public suspend fun getPersonalSyncSecret(): ByteArray
    public suspend fun setPersonalSyncSecret(secret: ByteArray)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<IdentityRepository>())
@Inject
public class LavaIdentityRepository(
    private val store: DurableStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityRepository, AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMutex = Mutex()

    private val _identityState = MutableStateFlow<UserIdentityState?>(null)
    override val identityState: StateFlow<UserIdentityState?> = _identityState.asStateFlow()

    private val _trustedContacts = MutableStateFlow<List<ContactCardState>>(emptyList())
    override val trustedContacts: StateFlow<List<ContactCardState>> = _trustedContacts.asStateFlow()

    private val _enrolledDevices = MutableStateFlow<List<EnrolledDeviceState>>(emptyList())
    override val enrolledDevices: StateFlow<List<EnrolledDeviceState>> = _enrolledDevices.asStateFlow()

    private var localUserIdentity: UserIdentity? = null
    private var localDeviceKeyPair: DeviceKeyPair? = null
    private var localDeviceCertificate: DeviceCertificate? = null
    private var localPeerId: String? = null
    private var contactsLoaded = false
    private var devicesLoaded = false

    init {
        scope.launch(dispatcher) {
            runSuspendCatching {
                if (store.read(StoreKey("identity/self.json")) != null) {
                    getOrLoadIdentity()
                }
                ensureContactsLoaded()
                ensureDevicesLoaded()
            }
        }
    }

    override suspend fun getPeerId(): String = withContext(dispatcher) {
        getOrLoadIdentity()
        localPeerId ?: "peer-default"
    }

    override suspend fun getDeviceCertificate(): DeviceCertificate? = withContext(dispatcher) {
        getOrLoadIdentity()
        localDeviceCertificate
    }

    override suspend fun issueDeviceCertificate(): DeviceCertificate = withContext(dispatcher) {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()
        userIdentity.issueDeviceCertificate(
            deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
            deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
        )
    }

    override suspend fun issueCertificateForDevice(
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
    ): DeviceCertificate = withContext(dispatcher) {
        val (userIdentity, _) = getOrLoadIdentity()
        val eddsa = CryptographyProvider.Default.get(EdDSA)
        val deviceSigningKey = eddsa.publicKeyDecoder(EdDSA.Curve.Ed25519)
            .decodeFromByteArrayBlocking(EdDSA.PublicKey.Format.RAW, signingPubKeyHex.hexToByteArray())

        val xdh = CryptographyProvider.Default.get(XDH)
        val deviceEncryptionKey = xdh.publicKeyDecoder(XDH.Curve.X25519)
            .decodeFromByteArrayBlocking(XDH.PublicKey.Format.RAW, encryptionPubKeyHex.hexToByteArray())

        userIdentity.issueDeviceCertificate(
            deviceSigningPublicKey = deviceSigningKey,
            deviceEncryptionPublicKey = deviceEncryptionKey,
        )
    }

    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair = withContext(dispatcher) {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        deviceKeyPair
    }

    private suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair> = identityMutex.withLock {
        val currentIdentity = localUserIdentity
        val currentDevice = localDeviceKeyPair
        if (currentIdentity != null && currentDevice != null) {
            return@withLock currentIdentity to currentDevice
        }

        val selfBytes = store.read(StoreKey("identity/self.json"))
        if (selfBytes != null) {
            try {
                val stored = json.decodeFromString(StoredProfileIdentity.serializer(), selfBytes.decodeToString())
                val userIdentity = if (stored.masterPrivateKeyHex.isNotBlank()) {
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
                val deviceKeyPair = DeviceKeyPair.fromKeyBytes(
                    signingPrivateKeyBytes = stored.deviceSigningPrivateKeyHex.hexToByteArray(),
                    signingPublicKeyBytes = stored.deviceSigningPublicKeyHex.hexToByteArray(),
                    encryptionPrivateKeyBytes = stored.deviceEncryptionPrivateKeyHex.hexToByteArray(),
                    encryptionPublicKeyBytes = stored.deviceEncryptionPublicKeyHex.hexToByteArray(),
                )
                localUserIdentity = userIdentity
                localDeviceKeyPair = deviceKeyPair
                localDeviceCertificate = stored.deviceCertificate
                localPeerId = stored.peerId

                _identityState.value = UserIdentityState(
                    userId = stored.deviceCertificate.payload.userId,
                    masterPublicKeyHex = stored.masterPublicKeyHex,
                    deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
                    deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                )
                return@withLock userIdentity to deviceKeyPair
            } catch (_: Exception) {
                // fall through to regenerate if corrupted
            }
        }

        val userIdentity = UserIdentity.generate()
        val deviceKeyPair = DeviceKeyPair.generate()
        val cert = userIdentity.issueDeviceCertificate(
            deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
            deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
        )
        val peerId = "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"

        val stored = StoredProfileIdentity(
            peerId = peerId,
            masterPrivateKeyHex = userIdentity.privateKeyBytes.toHexString(),
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            deviceSigningPrivateKeyHex = deviceKeyPair.signingPrivateKeyBytes.toHexString(),
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPrivateKeyHex = deviceKeyPair.encryptionPrivateKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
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

        _identityState.value = UserIdentityState(
            userId = userIdentity.userId,
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
        )
        userIdentity to deviceKeyPair
    }

    private suspend fun ensureContactsLoaded() {
        if (!contactsLoaded) {
            loadContacts()
            contactsLoaded = true
        }
    }

    private suspend fun ensureDevicesLoaded() {
        if (!devicesLoaded) {
            loadDevices()
            devicesLoaded = true
        }
    }

    private suspend fun loadContacts() = withContext(dispatcher) {
        val bytes = store.read(StoreKey("identity/contacts.json"))
        if (bytes != null) {
            try {
                val list = json.decodeFromString(ListSerializer(ContactCardState.serializer()), bytes.decodeToString())
                _trustedContacts.value = list
            } catch (_: Exception) {
                _trustedContacts.value = emptyList()
            }
        }
    }

    private suspend fun loadDevices() = withContext(dispatcher) {
        val (_, deviceKeyPair) = getOrLoadIdentity()
        val localDeviceId = deviceKeyPair.signingPublicKeyBytes.toHexString().take(16)
        val bytes = store.read(StoreKey("identity/devices.json"))
        if (bytes != null) {
            try {
                val list = json.decodeFromString(ListSerializer(EnrolledDeviceState.serializer()), bytes.decodeToString())
                val mapped = list.map { it.copy(isCurrentDevice = it.deviceId == localDeviceId) }
                if (mapped.any { it.isCurrentDevice }) {
                    _enrolledDevices.value = mapped
                    return@withContext
                } else {
                    val initialDevice = EnrolledDeviceState(
                        deviceId = localDeviceId,
                        deviceName = "Primary Workstation",
                        deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
                        deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
                        enrolledAt = Clock.System.now().toEpochMilliseconds(),
                        isRevoked = false,
                        isCurrentDevice = true,
                    )
                    val updated = listOf(initialDevice) + mapped
                    _enrolledDevices.value = updated
                    saveDevices(updated)
                    return@withContext
                }
            } catch (_: Exception) {
                // fallback to initial list
            }
        }

        // Initialize with default current device
        val initialDevice = EnrolledDeviceState(
            deviceId = localDeviceId,
            deviceName = "Primary Workstation",
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
            enrolledAt = Clock.System.now().toEpochMilliseconds(),
            isRevoked = false,
            isCurrentDevice = true,
        )
        _enrolledDevices.value = listOf(initialDevice)
        saveDevices(_enrolledDevices.value)
    }

    private suspend fun saveDevices(devices: List<EnrolledDeviceState>) {
        val bytes = json.encodeToString(ListSerializer(EnrolledDeviceState.serializer()), devices).encodeToByteArray()
        store.writeAtomically(StoreKey("identity/devices.json"), bytes)
    }

    override suspend fun getCurrentDeviceName(): String = withContext(dispatcher) {
        ensureDevicesLoaded()
        _enrolledDevices.value.firstOrNull { it.isCurrentDevice }?.deviceName?.ifBlank { "Lava Device" } ?: "Lava Device"
    }

    override suspend fun updateCurrentDeviceName(name: String): Unit = withContext(dispatcher) {
        ensureDevicesLoaded()
        val cleanName = name.trim().ifBlank { "Lava Device" }
        val current = _enrolledDevices.value
        val updated = current.map { device ->
            if (device.isCurrentDevice) {
                device.copy(deviceName = cleanName)
            } else {
                device
            }
        }
        _enrolledDevices.value = updated
        saveDevices(updated)
    }

    override suspend fun getOrCreateIdentity(): UserIdentityState = withContext(dispatcher) {
        getOrLoadIdentity()
        ensureContactsLoaded()
        ensureDevicesLoaded()
        _identityState.value ?: error("Failed to load user identity")
    }

    override suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
        deviceName: String?,
    ): DeviceCertificateState = withContext(dispatcher) {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()

        val cert = userIdentity.issueDeviceCertificate(
            deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
            deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
        )

        DeviceCertificateState(
            userId = cert.payload.userId,
            deviceSigningPublicKeyHex = cert.payload.deviceSigningPublicKey.toHexString(),
            deviceEncryptionPublicKeyHex = cert.payload.deviceEncryptionPublicKey.toHexString(),
            signatureHex = cert.signature.toHexString(),
            issuedAt = Clock.System.now().toEpochMilliseconds(),
            deviceName = deviceName,
        )
    }

    override suspend fun generatePairingPayload(ttlSeconds: Long): PairingPayloadState = withContext(dispatcher) {
        val (userIdentity, deviceKeyPair) = getOrLoadIdentity()
        val qr = PairingQRCode.generate(
            rendezvousHint = userIdentity.userId,
            ttlMillis = ttlSeconds * 1000L,
        )
        val rawEphemeralPubKey = qr.parsed.decodePublicKeyBytes()
        val sas = ShortAuthenticationCode.from(rawEphemeralPubKey).display
        val fingerprint = rawEphemeralPubKey.toHexString().take(16).chunked(4).joinToString("-").uppercase()

        val uri = LavaRendezvous.formatPairingUri(
            rendezvousToken = qr.parsed.rendezvous,
            publicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            expiresAt = qr.parsed.expiresAtMillis,
            deviceFingerprint = fingerprint,
        )

        PairingPayloadState(
            rendezvousToken = qr.parsed.rendezvous,
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            sasCode = sas,
            expiresAt = qr.parsed.expiresAtMillis,
            pairingUri = uri,
            ephemeralPublicKeyHex = qr.parsed.ephemeralPublicKeyBase32,
            deviceFingerprint = fingerprint,
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
        )
    }

    override suspend fun verifyPairingPayload(payload: PairingPayloadState): Boolean = withContext(dispatcher) {
        payload.rendezvousToken.isNotBlank() &&
            payload.masterPublicKeyHex.isNotBlank() &&
            payload.sasCode.isNotBlank() &&
            Clock.System.now().toEpochMilliseconds() <= payload.expiresAt
    }

    override suspend fun verifySasCode(sasCode: String, payload: PairingPayloadState): Boolean = withContext(dispatcher) {
        val cleanInput = sasCode.replace("-", "").trim()
        val cleanExpected = payload.sasCode.replace("-", "").trim()
        cleanInput.equals(cleanExpected, ignoreCase = true)
    }

    override suspend fun enrollDevice(
        deviceName: String,
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
        signatureHex: String?,
    ): EnrolledDeviceState = withContext(dispatcher) {
        ensureDevicesLoaded()
        val deviceId = signingPubKeyHex.take(16)
        val newDevice = EnrolledDeviceState(
            deviceId = deviceId,
            deviceName = deviceName.ifBlank { "Secondary Device" },
            deviceSigningPublicKeyHex = signingPubKeyHex,
            deviceEncryptionPublicKeyHex = encryptionPubKeyHex,
            enrolledAt = Clock.System.now().toEpochMilliseconds(),
            isRevoked = false,
            isCurrentDevice = false,
            signatureHex = signatureHex,
        )
        val current = _enrolledDevices.value.filter { it.deviceId != deviceId }
        val updated = current + newDevice
        _enrolledDevices.value = updated
        saveDevices(updated)
        newDevice
    }

    override suspend fun revokeDevice(deviceId: String): Boolean = withContext(dispatcher) {
        ensureDevicesLoaded()
        val current = _enrolledDevices.value
        val target = current.find { it.deviceId == deviceId } ?: return@withContext false
        if (target.isCurrentDevice) return@withContext false // cannot revoke self

        val updated = current.map { device ->
            if (device.deviceId == deviceId) {
                device.copy(isRevoked = true)
            } else {
                device
            }
        }
        _enrolledDevices.value = updated
        saveDevices(updated)
        true
    }

    override suspend fun authorizeSecondaryDevice(
        payload: PairingPayloadState,
        deviceName: String,
    ): DeviceCertificateState = withContext(dispatcher) {
        val signingPubKeyHex = payload.deviceSigningPublicKeyHex.ifBlank {
            payload.ephemeralPublicKeyHex.ifBlank { "01020304" }
        }
        val encryptionPubKeyHex = payload.deviceEncryptionPublicKeyHex.ifBlank {
            payload.ephemeralPublicKeyHex.ifBlank { "05060708" }
        }
        val cert = createDeviceCertificate(
            deviceSigningPubKeyHex = signingPubKeyHex,
            deviceEncryptionPubKeyHex = encryptionPubKeyHex,
            deviceName = deviceName,
        )
        enrollDevice(
            deviceName = deviceName,
            signingPubKeyHex = cert.deviceSigningPublicKeyHex,
            encryptionPubKeyHex = cert.deviceEncryptionPublicKeyHex,
            signatureHex = cert.signatureHex,
        )
        cert
    }

    override suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
        deviceName: String,
        enrolledDevices: List<EnrolledDeviceState>,
    ): Boolean = withContext(dispatcher) {
        val masterPubKeyBytes = masterPublicKeyHex.hexToByteArray()
        val isValid = UserIdentity.verifyCertificateSignature(masterPubKeyBytes, deviceCertificate)
        if (!isValid) return@withContext false

        val (_, localDevice) = getOrLoadIdentity()
        identityMutex.withLock {
            val peerId = localPeerId ?: "peer-${deviceCertificate.payload.userId.take(8)}-sec"

            val stored = StoredProfileIdentity(
                peerId = peerId,
                masterPrivateKeyHex = "",
                masterPublicKeyHex = masterPublicKeyHex,
                deviceSigningPrivateKeyHex = localDevice.signingPrivateKeyBytes.toHexString(),
                deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                deviceEncryptionPrivateKeyHex = localDevice.encryptionPrivateKeyBytes.toHexString(),
                deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                deviceCertificate = deviceCertificate,
            )

            store.writeAtomically(
                StoreKey("identity/self.json"),
                json.encodeToString(StoredProfileIdentity.serializer(), stored).encodeToByteArray(),
            )

            val dummyPrivateKey = ByteArray(32)
            val userIdentity = UserIdentity.fromKeyBytes(
                privateKeyBytes = dummyPrivateKey,
                publicKeyBytes = masterPubKeyBytes,
            )

            localUserIdentity = userIdentity
            localDeviceCertificate = deviceCertificate
            localPeerId = peerId

            _identityState.value = UserIdentityState(
                userId = deviceCertificate.payload.userId,
                masterPublicKeyHex = masterPublicKeyHex,
                deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
            )
        }

        val localDeviceId = localDevice.signingPublicKeyBytes.toHexString().take(16)
        val currentDevice = EnrolledDeviceState(
            deviceId = localDeviceId,
            deviceName = deviceName.ifBlank { "Secondary Device" },
            deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
            enrolledAt = Clock.System.now().toEpochMilliseconds(),
            isRevoked = false,
            isCurrentDevice = true,
            signatureHex = deviceCertificate.signature.toHexString(),
        )
        val otherDevices = (if (enrolledDevices.isNotEmpty()) enrolledDevices else _enrolledDevices.value)
            .filter { it.deviceId != localDeviceId }
            .map { it.copy(isCurrentDevice = false) }

        val updated = listOf(currentDevice) + otherDevices
        _enrolledDevices.value = updated
        saveDevices(updated)

        true
    }

    override suspend fun addTrustedContact(contact: ContactCardState): Unit = withContext(dispatcher) {
        ensureContactsLoaded()
        val current = _trustedContacts.value.filter { it.userId != contact.userId }
        val updated = current + contact
        _trustedContacts.value = updated
        val bytes = json.encodeToString(ListSerializer(ContactCardState.serializer()), updated).encodeToByteArray()
        store.writeAtomically(StoreKey("identity/contacts.json"), bytes)
    }

    override suspend fun removeTrustedContact(userId: String): Unit = withContext(dispatcher) {
        ensureContactsLoaded()
        val updated = _trustedContacts.value.filter { it.userId != userId }
        _trustedContacts.value = updated
        val bytes = json.encodeToString(ListSerializer(ContactCardState.serializer()), updated).encodeToByteArray()
        store.writeAtomically(StoreKey("identity/contacts.json"), bytes)
    }

    override suspend fun getPersonalSyncSecret(): ByteArray = withContext(dispatcher) {
        identityMutex.withLock {
            val key = StoreKey("identity/personal_sync_secret")
            val existing = store.read(key)
            if (existing != null && existing.isNotEmpty()) return@withLock existing
            val newSecret = kotlin.random.Random.nextBytes(32)
            store.writeAtomically(key, newSecret)
            newSecret
        }
    }

    override suspend fun setPersonalSyncSecret(secret: ByteArray): Unit = withContext(dispatcher) {
        identityMutex.withLock {
            val key = StoreKey("identity/personal_sync_secret")
            store.writeAtomically(key, secret)
        }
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
        public fun bootstrapSync(
            rootDirectory: kotlinx.io.files.Path,
            fileSystem: kotlinx.io.files.FileSystem = kotlinx.io.files.SystemFileSystem,
        ): StoredProfileIdentity {
            val json = Json { ignoreUnknownKeys = true }
            val identityDir = kotlinx.io.files.Path(rootDirectory, "identity")
            val selfPath = kotlinx.io.files.Path(identityDir, "self.json")
            if (fileSystem.exists(selfPath)) {
                try {
                    val bytes = fileSystem.source(selfPath).buffered().use { it.readByteArray() }
                    return json.decodeFromString(StoredProfileIdentity.serializer(), bytes.decodeToString())
                } catch (_: Exception) {}
            }
            val userIdentity = UserIdentity.generate()
            val deviceKeyPair = DeviceKeyPair.generate()
            val cert = userIdentity.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
            )
            fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            val peerId = "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"
            val stored = StoredProfileIdentity(
                peerId = peerId,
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
                sink.write(json.encodeToString(StoredProfileIdentity.serializer(), stored).encodeToByteArray())
                sink.flush()
            }
            fileSystem.atomicMove(tempPath, selfPath)
            return stored
        }

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity = withContext(dispatcher) {
            val json = Json { ignoreUnknownKeys = true }
            val selfBytes = store.read(StoreKey("identity/self.json"))
            if (selfBytes != null) {
                try {
                    return@withContext json.decodeFromString(StoredProfileIdentity.serializer(), selfBytes.decodeToString())
                } catch (_: Exception) {}
            }
            val userIdentity = UserIdentity.generate()
            val deviceKeyPair = DeviceKeyPair.generate()
            val cert = userIdentity.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeyPair.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeyPair.encryptionKeyPair.publicKey,
            )
            fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            val peerId = "peer-${userIdentity.userId.take(8)}-${(1..4).map { ('a'..'z').random() }.joinToString("")}"
            val stored = StoredProfileIdentity(
                peerId = peerId,
                masterPrivateKeyHex = userIdentity.privateKeyBytes.toHex(),
                masterPublicKeyHex = userIdentity.publicKeyBytes.toHex(),
                deviceSigningPrivateKeyHex = deviceKeyPair.signingPrivateKeyBytes.toHex(),
                deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHex(),
                deviceEncryptionPrivateKeyHex = deviceKeyPair.encryptionPrivateKeyBytes.toHex(),
                deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHex(),
                deviceCertificate = cert,
            )
            store.writeAtomically(
                StoreKey("identity/self.json"),
                json.encodeToString(StoredProfileIdentity.serializer(), stored).encodeToByteArray(),
            )
            stored
        }
    }
}
