package io.github.ptitjes.lava.ui.screens.keyring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.PairingQRCode
import io.github.ptitjes.lava.core.identity.ShortAuthenticationCode
import io.github.ptitjes.lava.core.identity.UserIdentity
import io.github.ptitjes.lava.core.identity.toState
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.DeviceCertificateState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.LWWMap

@CircuitInject(PeerKeyringScreen::class, AppScope::class)
@Inject
public class PeerKeyringPresenter(
    private val identityStore: IdentityStore,
    private val contactStore: ContactStore,
) : Presenter<PeerKeyringScreen.State> {

    public constructor(
        repository: IdentityRepository,
    ) : this(
        identityStore = (repository as? LavaIdentityRepository)?.identityStore ?: object : IdentityStore {
            override val identityState: StateFlow<UserIdentityState?> = repository.identityState
            override suspend fun getOrLoadIdentity(): Pair<UserIdentity, DeviceKeyPair> =
                UserIdentity.generate() to repository.getLocalDeviceKeyPair()
            override suspend fun getOrCreateIdentity(): UserIdentityState = repository.getOrCreateIdentity()
            override suspend fun getPeerId(): String = repository.getPeerId()
            override suspend fun getDeviceCertificate(): DeviceCertificate? = repository.getDeviceCertificate()
            override suspend fun issueDeviceCertificate(): DeviceCertificate = repository.issueDeviceCertificate()
            override suspend fun issueCertificateForDevice(signingPubKeyHex: String, encryptionPubKeyHex: String): DeviceCertificate =
                repository.issueCertificateForDevice(signingPubKeyHex, encryptionPubKeyHex)
            override suspend fun getLocalDeviceKeyPair(): DeviceKeyPair = repository.getLocalDeviceKeyPair()
            override suspend fun getPersonalSyncSecret(): ByteArray = repository.getPersonalSyncSecret()
            override suspend fun setPersonalSyncSecret(secret: ByteArray) = repository.setPersonalSyncSecret(secret)
            override suspend fun createDeviceCertificate(deviceSigningPubKeyHex: String, deviceEncryptionPubKeyHex: String, deviceName: String?): DeviceCertificateState =
                repository.createDeviceCertificate(deviceSigningPubKeyHex, deviceEncryptionPubKeyHex, deviceName)
            override suspend fun importDelegatedIdentity(masterPublicKeyHex: String, deviceCertificate: DeviceCertificate): Boolean =
                repository.importDelegatedIdentity(masterPublicKeyHex, deviceCertificate)
        },
        contactStore = (repository as? LavaIdentityRepository)?.contactStore ?: object : ContactStore {
            override val contacts: StateFlow<LWWMap<String, ContactCard>> =
                MutableStateFlow(LWWMap.empty())
            override val trustedContacts: StateFlow<List<ContactCardState>> = repository.trustedContacts
            override suspend fun addContact(contact: ContactCard) = repository.addTrustedContact(contact.toState())
            override suspend fun addContact(contact: ContactCardState) = repository.addTrustedContact(contact)
            override suspend fun removeContact(userId: String): Boolean {
                repository.removeTrustedContact(userId)
                return true
            }
            override suspend fun getContact(userId: String): ContactCard? = null
            override suspend fun loadContacts(): LWWMap<String, ContactCard> = LWWMap.empty()
            override suspend fun merge(remote: LWWMap<String, ContactCard>) {}
        },
    )

    private suspend fun generatePairingPayload(ttlSeconds: Long = 180): PairingPayloadState {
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

    @OptIn(ExperimentalStdlibApi::class)
    private fun ByteArray.toHexString(): String {
        return joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    @Composable
    override fun present(): PeerKeyringScreen.State {
        val scope = rememberStableCoroutineScope()
        var isPairingActive by retain { mutableStateOf(false) }
        var pairingPayload by retain { mutableStateOf<PairingPayloadState?>(null) }
        var searchQuery by retain { mutableStateOf("") }
        var selectedContact by retain { mutableStateOf<ContactCardItemState?>(null) }
        var isShareDialogOpen by retain { mutableStateOf(false) }
        var isImportDialogOpen by retain { mutableStateOf(false) }
        var importInputText by retain { mutableStateOf("") }
        var importErrorMessage by retain { mutableStateOf<String?>(null) }

        val identityState by identityStore.identityState.collectAsRetainedState(null)
        val contacts by contactStore.trustedContacts.collectAsRetainedState(emptyList())

        val localFingerprint = identityState?.masterPublicKeyHex?.let { formatFingerprint(it) } ?: ""
        val localContactCardUri = if (identityState != null) {
            generateContactCardUri(
                userId = identityState!!.userId,
                displayName = "My Device (${identityState!!.userId})",
                masterPublicKeyHex = identityState!!.masterPublicKeyHex,
                encryptionPublicKeyHex = identityState!!.deviceEncryptionPublicKeyHex ?: "",
            )
        } else ""

        val contactItems = contacts.map { contact ->
            ContactCardItemState(
                userId = contact.userId,
                displayName = contact.displayName,
                masterPublicKeyHex = contact.masterPublicKeyHex,
                encryptionPublicKeyHex = contact.encryptionPublicKeyHex,
                rendezvousHint = contact.rendezvousHint,
                formattedFingerprint = formatFingerprint(contact.masterPublicKeyHex),
                verifiedAt = contact.verifiedAt,
                isVerifiedInPerson = contact.verifiedAt > 0L,
            )
        }

        val filteredContacts = if (searchQuery.isBlank()) {
            contactItems
        } else {
            val q = searchQuery.trim().lowercase()
            contactItems.filter { item ->
                item.displayName.lowercase().contains(q) ||
                    item.userId.lowercase().contains(q) ||
                    item.formattedFingerprint.lowercase().contains(q)
            }
        }

        return PeerKeyringScreen.State(
            localUser = identityState,
            localFingerprint = localFingerprint,
            localContactCardUri = localContactCardUri,
            contacts = contacts,
            contactItems = contactItems,
            searchQuery = searchQuery,
            filteredContacts = filteredContacts,
            selectedContact = selectedContact,
            isShareDialogOpen = isShareDialogOpen,
            isImportDialogOpen = isImportDialogOpen,
            importInputText = importInputText,
            importErrorMessage = importErrorMessage,
            isPairingActive = isPairingActive,
            pairingPayload = pairingPayload,
            eventSink = { event ->
                when (event) {
                    is PeerKeyringScreen.Event.StartPairing -> {
                        scope.launch {
                            val payload = generatePairingPayload()
                            pairingPayload = payload
                            isPairingActive = true
                        }
                    }
                    is PeerKeyringScreen.Event.CancelPairing -> {
                        isPairingActive = false
                        pairingPayload = null
                    }
                    is PeerKeyringScreen.Event.AddContact -> {
                        scope.launch {
                            contactStore.addContact(event.contact)
                        }
                    }
                    is PeerKeyringScreen.Event.RemoveContact -> {
                        scope.launch {
                            contactStore.removeContact(event.userId)
                            if (selectedContact?.userId == event.userId) {
                                selectedContact = null
                            }
                        }
                    }
                    is PeerKeyringScreen.Event.UpdateSearchQuery -> {
                        searchQuery = event.query
                    }
                    is PeerKeyringScreen.Event.SelectContact -> {
                        selectedContact = event.contact
                    }
                    is PeerKeyringScreen.Event.OpenShareDialog -> {
                        isShareDialogOpen = true
                    }
                    is PeerKeyringScreen.Event.DismissShareDialog -> {
                        isShareDialogOpen = false
                    }
                    is PeerKeyringScreen.Event.OpenImportDialog -> {
                        importInputText = ""
                        importErrorMessage = null
                        isImportDialogOpen = true
                    }
                    is PeerKeyringScreen.Event.DismissImportDialog -> {
                        isImportDialogOpen = false
                        importErrorMessage = null
                    }
                    is PeerKeyringScreen.Event.UpdateImportInput -> {
                        importInputText = event.input
                        importErrorMessage = null
                    }
                    is PeerKeyringScreen.Event.ImportContact -> {
                        val parsed = parseContactCardUri(event.rawUriOrText)
                        if (parsed != null) {
                            scope.launch {
                                contactStore.addContact(parsed)
                                isImportDialogOpen = false
                                importInputText = ""
                                importErrorMessage = null
                            }
                        } else {
                            importErrorMessage = "Invalid Contact Card invite link or payload."
                        }
                    }
                }
            },
        )
    }
}
