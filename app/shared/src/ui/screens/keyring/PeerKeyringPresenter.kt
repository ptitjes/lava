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
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch

@CircuitInject(PeerKeyringScreen::class, AppScope::class)
@Inject
public class PeerKeyringPresenter(
    private val repository: IdentityRepository,
) : Presenter<PeerKeyringScreen.State> {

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

        val identityState by repository.identityState.collectAsRetainedState(null)
        val contacts by repository.trustedContacts.collectAsRetainedState(emptyList())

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
                            val payload = repository.generatePairingPayload()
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
                            repository.addTrustedContact(event.contact)
                        }
                    }
                    is PeerKeyringScreen.Event.RemoveContact -> {
                        scope.launch {
                            repository.removeTrustedContact(event.userId)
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
                                repository.addTrustedContact(parsed)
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
