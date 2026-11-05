package io.github.ptitjes.lava.core.repository

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EdDSA
import dev.whyoleg.cryptography.algorithms.XDH
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.DeviceRegistryStore
import io.github.ptitjes.lava.core.identity.EnrolledDevice
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.identity.PairingQRCode
import io.github.ptitjes.lava.core.identity.ShortAuthenticationCode
import io.github.ptitjes.lava.core.identity.UserIdentity
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.StoreKey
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
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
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
    public val identityStore: IdentityStore get() = error("Not supported")
    public val deviceRegistryStore: DeviceRegistryStore get() = error("Not supported")
    public val contactStore: ContactStore get() = error("Not supported")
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
    override val identityStore: IdentityStore,
    override val deviceRegistryStore: DeviceRegistryStore,
    override val contactStore: ContactStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : IdentityRepository, AutoCloseable {

    public constructor(
        store: DurableStore,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        identityStore = LavaIdentityStore(store, dispatcher),
        dispatcher = dispatcher,
    )

    private constructor(
        store: DurableStore,
        identityStore: IdentityStore,
        dispatcher: CoroutineDispatcher,
    ) : this(
        identityStore = identityStore,
        deviceRegistryStore = LavaDeviceRegistryStore(store, identityStore, dispatcher),
        contactStore = LavaContactStore(store, identityStore, dispatcher),
        dispatcher = dispatcher,
    )

    override val identityState: StateFlow<UserIdentityState?>
        get() = identityStore.identityState

    override val trustedContacts: StateFlow<List<ContactCardState>>
        get() = contactStore.trustedContacts

    override val enrolledDevices: StateFlow<List<EnrolledDeviceState>>
        get() = deviceRegistryStore.enrolledDevices

    override suspend fun getPeerId(): String = identityStore.getPeerId()

    override suspend fun getDeviceCertificate(): DeviceCertificate? = identityStore.getDeviceCertificate()

    override suspend fun issueDeviceCertificate(): DeviceCertificate = identityStore.issueDeviceCertificate()

    override suspend fun issueCertificateForDevice(
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
    ): DeviceCertificate = identityStore.issueCertificateForDevice(signingPubKeyHex, encryptionPubKeyHex)

    override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair = identityStore.getLocalDeviceKeyPair()

    override suspend fun getOrCreateIdentity(): UserIdentityState = identityStore.getOrCreateIdentity()

    override suspend fun createDeviceCertificate(
        deviceSigningPubKeyHex: String,
        deviceEncryptionPubKeyHex: String,
        deviceName: String?,
    ): DeviceCertificateState = identityStore.createDeviceCertificate(
        deviceSigningPubKeyHex = deviceSigningPubKeyHex,
        deviceEncryptionPubKeyHex = deviceEncryptionPubKeyHex,
        deviceName = deviceName,
    )

    override suspend fun getCurrentDeviceName(): String = deviceRegistryStore.getCurrentDeviceName()

    override suspend fun updateCurrentDeviceName(name: String) = deviceRegistryStore.updateCurrentDeviceName(name)

    override suspend fun enrollDevice(
        deviceName: String,
        signingPubKeyHex: String,
        encryptionPubKeyHex: String,
        signatureHex: String?,
    ): EnrolledDeviceState {
        val enrolled = deviceRegistryStore.enrollDevice(
            deviceName = deviceName,
            signingPubKeyHex = signingPubKeyHex,
            encryptionPubKeyHex = encryptionPubKeyHex,
            signatureHex = signatureHex,
        )
        return deviceRegistryStore.enrolledDevices.value.firstOrNull { it.deviceId == enrolled.deviceId }
            ?: EnrolledDeviceState(
                deviceId = enrolled.deviceId,
                deviceName = enrolled.deviceName,
                deviceSigningPublicKeyHex = enrolled.deviceSigningPublicKeyHex,
                deviceEncryptionPublicKeyHex = enrolled.deviceEncryptionPublicKeyHex,
                enrolledAt = enrolled.enrolledAt,
                isRevoked = enrolled.isRevoked,
                isCurrentDevice = false,
                signatureHex = enrolled.signatureHex,
            )
    }

    override suspend fun revokeDevice(deviceId: String): Boolean = deviceRegistryStore.revokeDevice(deviceId)

    override suspend fun addTrustedContact(contact: ContactCardState) {
        contactStore.addContact(contact)
    }

    override suspend fun removeTrustedContact(userId: String) {
        contactStore.removeContact(userId)
    }

    override suspend fun getPersonalSyncSecret(): ByteArray = identityStore.getPersonalSyncSecret()

    override suspend fun setPersonalSyncSecret(secret: ByteArray) = identityStore.setPersonalSyncSecret(secret)

    override suspend fun generatePairingPayload(ttlSeconds: Long): PairingPayloadState {
        val identity = identityStore.getOrCreateIdentity()
        val deviceKeyPair = identityStore.getLocalDeviceKeyPair()
        val qr = PairingQRCode.generate(
            rendezvousHint = identity.userId,
            ttlMillis = ttlSeconds * 1000L,
        )
        val rawEphemeralPubKey = qr.parsed.decodePublicKeyBytes()
        val sas = ShortAuthenticationCode.from(rawEphemeralPubKey).display
        val fingerprint = rawEphemeralPubKey.toHexString().take(16).chunked(4).joinToString("-").uppercase()

        val uri = LavaRendezvous.formatPairingUri(
            rendezvousToken = qr.parsed.rendezvous,
            publicKeyHex = identity.masterPublicKeyHex,
            expiresAt = qr.parsed.expiresAtMillis,
            deviceFingerprint = fingerprint,
        )

        return PairingPayloadState(
            rendezvousToken = qr.parsed.rendezvous,
            masterPublicKeyHex = identity.masterPublicKeyHex,
            sasCode = sas,
            expiresAt = qr.parsed.expiresAtMillis,
            pairingUri = uri,
            ephemeralPublicKeyHex = qr.parsed.ephemeralPublicKeyBase32,
            deviceFingerprint = fingerprint,
            deviceSigningPublicKeyHex = deviceKeyPair.signingPublicKeyBytes.toHexString(),
            deviceEncryptionPublicKeyHex = deviceKeyPair.encryptionPublicKeyBytes.toHexString(),
        )
    }

    override suspend fun verifyPairingPayload(payload: PairingPayloadState): Boolean {
        return payload.rendezvousToken.isNotBlank() &&
            payload.masterPublicKeyHex.isNotBlank() &&
            payload.sasCode.isNotBlank() &&
            Clock.System.now().toEpochMilliseconds() <= payload.expiresAt
    }

    override suspend fun verifySasCode(sasCode: String, payload: PairingPayloadState): Boolean {
        val cleanInput = sasCode.replace("-", "").trim()
        val cleanExpected = payload.sasCode.replace("-", "").trim()
        return cleanInput.equals(cleanExpected, ignoreCase = true)
    }

    override suspend fun authorizeSecondaryDevice(
        payload: PairingPayloadState,
        deviceName: String,
    ): DeviceCertificateState {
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
        return cert
    }

    override suspend fun importDelegatedIdentity(
        masterPublicKeyHex: String,
        deviceCertificate: DeviceCertificate,
        deviceName: String,
        enrolledDevices: List<EnrolledDeviceState>,
    ): Boolean {
        val imported = identityStore.importDelegatedIdentity(masterPublicKeyHex, deviceCertificate)
        if (!imported) return false

        val localDevice = identityStore.getLocalDeviceKeyPair()
        val localDeviceId = localDevice.signingPublicKeyBytes.toHexString().take(16)
        deviceRegistryStore.enrollDevice(
            EnrolledDevice(
                deviceId = localDeviceId,
                deviceName = deviceName.ifBlank { "Secondary Device" },
                deviceSigningPublicKeyHex = localDevice.signingPublicKeyBytes.toHexString(),
                deviceEncryptionPublicKeyHex = localDevice.encryptionPublicKeyBytes.toHexString(),
                enrolledAt = Clock.System.now().toEpochMilliseconds(),
                isRevoked = false,
                signatureHex = deviceCertificate.signature.toHexString(),
            )
        )
        for (device in enrolledDevices) {
            if (device.deviceId != localDeviceId) {
                deviceRegistryStore.enrollDevice(
                    EnrolledDevice(
                        deviceId = device.deviceId,
                        deviceName = device.deviceName,
                        deviceSigningPublicKeyHex = device.deviceSigningPublicKeyHex,
                        deviceEncryptionPublicKeyHex = device.deviceEncryptionPublicKeyHex,
                        enrolledAt = device.enrolledAt,
                        isRevoked = device.isRevoked,
                        signatureHex = device.signatureHex,
                    )
                )
            }
        }
        return true
    }

    override fun close() {
        identityStore.close()
        deviceRegistryStore.close()
        contactStore.close()
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    public companion object {
        public fun bootstrapSync(
            rootDirectory: kotlinx.io.files.Path,
            fileSystem: kotlinx.io.files.FileSystem = kotlinx.io.files.SystemFileSystem,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrapSync(rootDirectory, fileSystem)

        public suspend fun bootstrap(
            store: DurableStore,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
        ): StoredProfileIdentity = LavaIdentityStore.bootstrap(store, dispatcher)
    }
}
