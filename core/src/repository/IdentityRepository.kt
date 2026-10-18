package io.github.ptitjes.lava.core.repository

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.identity.DeviceKeyPair
import us.tractat.kuilt.ext.identity.PairingQRCode
import us.tractat.kuilt.ext.identity.ShortAuthenticationCode
import us.tractat.kuilt.ext.identity.UserIdentity
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import kotlin.time.Clock

public interface IdentityRepository {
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
    public suspend fun enrollDevice(deviceName: String, signingPubKeyHex: String, encryptionPubKeyHex: String, signatureHex: String? = null): EnrolledDeviceState
    public suspend fun revokeDevice(deviceId: String): Boolean
    public suspend fun authorizeSecondaryDevice(payload: PairingPayloadState, deviceName: String): DeviceCertificateState
}

public class LavaIdentityRepository(
    private val store: DurableStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityRepository {

    public constructor(
        engine: io.github.ptitjes.lava.core.LavaEngine,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(engine.store, dispatcher)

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

    init {
        scope.launch(dispatcher) {
            getOrLoadIdentity()
            loadContacts()
            loadDevices()
        }
    }

    private suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair> = identityMutex.withLock {
        val currentIdentity = localUserIdentity
        val currentDevice = localDeviceKeyPair
        if (currentIdentity != null && currentDevice != null) {
            return@withLock currentIdentity to currentDevice
        }
        val userIdentity = currentIdentity ?: UserIdentity.generate().also { localUserIdentity = it }
        val deviceKeyPair = currentDevice ?: DeviceKeyPair.generate().also { localDeviceKeyPair = it }

        _identityState.value = UserIdentityState(
            userId = userIdentity.userId,
            masterPublicKeyHex = userIdentity.publicKeyBytes.toHexString(),
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
        )
        userIdentity to deviceKeyPair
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
                _enrolledDevices.value = list
                return@withContext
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

    override suspend fun getOrCreateIdentity(): UserIdentityState = withContext(dispatcher) {
        getOrLoadIdentity()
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
        val identity = getOrCreateIdentity()
        val qr = PairingQRCode.generate(
            rendezvousHint = identity.userId,
            ttlMillis = ttlSeconds * 1000L,
        )
        val rawEphemeralPubKey = qr.parsed.decodePublicKeyBytes()
        val sas = ShortAuthenticationCode.from(rawEphemeralPubKey).display
        val fingerprint = rawEphemeralPubKey.toHexString().take(16).chunked(4).joinToString("-").uppercase()

        PairingPayloadState(
            rendezvousToken = qr.parsed.rendezvous,
            masterPublicKeyHex = identity.masterPublicKeyHex,
            sasCode = sas,
            expiresAt = qr.parsed.expiresAtMillis,
            pairingUri = qr.payload,
            ephemeralPublicKeyHex = qr.parsed.ephemeralPublicKeyBase32,
            deviceFingerprint = fingerprint,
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
        val cert = createDeviceCertificate(
            deviceSigningPubKeyHex = payload.ephemeralPublicKeyHex.ifBlank { "01020304" },
            deviceEncryptionPubKeyHex = payload.ephemeralPublicKeyHex.ifBlank { "05060708" },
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

    override suspend fun addTrustedContact(contact: ContactCardState): Unit = withContext(dispatcher) {
        val current = _trustedContacts.value.filter { it.userId != contact.userId }
        val updated = current + contact
        _trustedContacts.value = updated
        val bytes = json.encodeToString(ListSerializer(ContactCardState.serializer()), updated).encodeToByteArray()
        store.writeAtomically(StoreKey("identity/contacts.json"), bytes)
    }

    override suspend fun removeTrustedContact(userId: String): Unit = withContext(dispatcher) {
        val updated = _trustedContacts.value.filter { it.userId != userId }
        _trustedContacts.value = updated
        val bytes = json.encodeToString(ListSerializer(ContactCardState.serializer()), updated).encodeToByteArray()
        store.writeAtomically(StoreKey("identity/contacts.json"), bytes)
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }
}
