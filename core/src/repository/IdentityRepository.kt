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
import us.tractat.kuilt.ext.identity.UserIdentity
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import kotlin.random.Random

public interface IdentityRepository {
    public val identityState: StateFlow<UserIdentityState?>
    public suspend fun getOrCreateIdentity(): UserIdentityState
    public suspend fun createDeviceCertificate(deviceSigningPubKeyHex: String, deviceEncryptionPubKeyHex: String): DeviceCertificateState
    public suspend fun generatePairingPayload(): PairingPayloadState
    public suspend fun verifyPairingPayload(payload: PairingPayloadState): Boolean
    public val trustedContacts: StateFlow<List<ContactCardState>>
    public suspend fun addTrustedContact(contact: ContactCardState)
    public suspend fun removeTrustedContact(userId: String)
}

public class LavaIdentityRepository(
    private val store: DurableStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true }
    private val identityMutex = Mutex()

    private val _identityState = MutableStateFlow<UserIdentityState?>(null)
    override val identityState: StateFlow<UserIdentityState?> = _identityState.asStateFlow()

    private val _trustedContacts = MutableStateFlow<List<ContactCardState>>(emptyList())
    override val trustedContacts: StateFlow<List<ContactCardState>> = _trustedContacts.asStateFlow()

    private var localUserIdentity: UserIdentity? = null
    private var localDeviceKeyPair: DeviceKeyPair? = null

    init {
        scope.launch(dispatcher) {
            getOrLoadIdentity()
            loadContacts()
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

    override suspend fun getOrCreateIdentity(): UserIdentityState = withContext(dispatcher) {
        getOrLoadIdentity()
        _identityState.value ?: error("Failed to load user identity")
    }

    override suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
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
            issuedAt = 0L,
        )
    }

    override suspend fun generatePairingPayload(): PairingPayloadState = withContext(dispatcher) {
        val identity = getOrCreateIdentity()
        val token = "rendezvous-${Random.nextInt(100000, 999999)}"
        val sas = "${Random.nextInt(100, 999)}-${Random.nextInt(100, 999)}"
        PairingPayloadState(
            rendezvousToken = token,
            masterPublicKeyHex = identity.masterPublicKeyHex,
            sasCode = sas,
            expiresAt = 180000L,
        )
    }

    override suspend fun verifyPairingPayload(payload: PairingPayloadState): Boolean = withContext(dispatcher) {
        payload.rendezvousToken.isNotBlank() && payload.masterPublicKeyHex.isNotBlank() && payload.sasCode.isNotBlank()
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
