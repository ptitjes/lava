package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
public data object PeerKeyringScreen : CircuitScreen

public fun formatFingerprint(publicKeyHex: String): String {
    val clean = publicKeyHex.filter { it.isLetterOrDigit() }.uppercase()
    if (clean.isBlank()) return "0000-0000-0000-0000"
    val take = clean.take(16).padEnd(16, '0')
    return take.chunked(4).joinToString("-")
}

public fun generateContactCardUri(
    userId: String,
    displayName: String,
    masterPublicKeyHex: String,
    encryptionPublicKeyHex: String = "",
    rendezvousHint: String? = null,
): String {
    val encodedName = displayName.replace(" ", "%20")
    var uri = "lava:user?id=$userId&name=$encodedName&key=$masterPublicKeyHex"
    if (encryptionPublicKeyHex.isNotBlank()) {
        uri += "&enc=$encryptionPublicKeyHex"
    }
    if (!rendezvousHint.isNullOrBlank()) {
        uri += "&rendezvous=${rendezvousHint.replace(" ", "%20")}"
    }
    return uri
}

private val contactJson = Json { ignoreUnknownKeys = true }

public fun parseContactCardUri(rawUriOrText: String): ContactCardState? {
    val trimmed = rawUriOrText.trim()
    if (trimmed.startsWith("lava:user?")) {
        val query = trimmed.substringAfter("lava:user?")
        val params = query.split("&").associate { param ->
            val parts = param.split("=", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
        }
        val id = params["id"] ?: return null
        val name = params["name"]?.replace("%20", " ") ?: id
        val key = params["key"] ?: ""
        val enc = params["enc"] ?: ""
        val rendezvous = params["rendezvous"]?.replace("%20", " ")
        return ContactCardState(
            userId = id,
            displayName = name,
            masterPublicKeyHex = key,
            encryptionPublicKeyHex = enc,
            rendezvousHint = rendezvous,
            verifiedAt = Clock.System.now().toEpochMilliseconds(),
        )
    }
    if (trimmed.contains("{") && trimmed.contains("}")) {
        try {
            return contactJson.decodeFromString(ContactCardState.serializer(), trimmed)
        } catch (_: Exception) {}
    }
    return null
}

public data class ContactCardItemState(
    val userId: String,
    val displayName: String,
    val masterPublicKeyHex: String,
    val encryptionPublicKeyHex: String = "",
    val rendezvousHint: String? = null,
    val formattedFingerprint: String,
    val verifiedAt: Long = 0L,
    val isVerifiedInPerson: Boolean = false,
)

public sealed interface PeerKeyringUiEvent : CircuitUiEvent {
    public data object StartPairing : PeerKeyringUiEvent
    public data object CancelPairing : PeerKeyringUiEvent
    public data class AddContact(val contact: ContactCardState) : PeerKeyringUiEvent
    public data class RemoveContact(val userId: String) : PeerKeyringUiEvent
    public data class UpdateSearchQuery(val query: String) : PeerKeyringUiEvent
    public data class SelectContact(val contact: ContactCardItemState?) : PeerKeyringUiEvent
    public data object OpenShareDialog : PeerKeyringUiEvent
    public data object DismissShareDialog : PeerKeyringUiEvent
    public data object OpenImportDialog : PeerKeyringUiEvent
    public data object DismissImportDialog : PeerKeyringUiEvent
    public data class UpdateImportInput(val input: String) : PeerKeyringUiEvent
    public data class ImportContact(val rawUriOrText: String) : PeerKeyringUiEvent
}

public data class PeerKeyringUiState(
    val localUser: UserIdentityState? = null,
    val localFingerprint: String = "",
    val localContactCardUri: String = "",
    val contacts: List<ContactCardState> = emptyList(),
    val contactItems: List<ContactCardItemState> = emptyList(),
    val searchQuery: String = "",
    val filteredContacts: List<ContactCardItemState> = emptyList(),
    val selectedContact: ContactCardItemState? = null,
    val isShareDialogOpen: Boolean = false,
    val isImportDialogOpen: Boolean = false,
    val importInputText: String = "",
    val importErrorMessage: String? = null,
    val isPairingActive: Boolean = false,
    val pairingPayload: PairingPayloadState? = null,
    val eventSink: (PeerKeyringUiEvent) -> Unit,
) : CircuitUiState

public class PeerKeyringPresenter @AssistedInject constructor(
    private val repository: IdentityRepository,
    @Assisted private val screen: PeerKeyringScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<PeerKeyringUiState> {

    public constructor(
        repository: IdentityRepository,
    ) : this(repository, PeerKeyringScreen, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: PeerKeyringScreen): PeerKeyringPresenter
    }

    override fun present(scope: CoroutineScope): StateFlow<PeerKeyringUiState> {
        val pairingActiveFlow = MutableStateFlow(false)
        val pairingPayloadFlow = MutableStateFlow<PairingPayloadState?>(null)
        val searchQueryFlow = MutableStateFlow("")
        val selectedContactFlow = MutableStateFlow<ContactCardItemState?>(null)
        val isShareDialogOpenFlow = MutableStateFlow(false)
        val isImportDialogOpenFlow = MutableStateFlow(false)
        val importInputFlow = MutableStateFlow("")
        val importErrorFlow = MutableStateFlow<String?>(null)

        val eventSink: (PeerKeyringUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is PeerKeyringUiEvent.StartPairing -> {
                        val payload = repository.generatePairingPayload()
                        pairingPayloadFlow.value = payload
                        pairingActiveFlow.value = true
                    }
                    is PeerKeyringUiEvent.CancelPairing -> {
                        pairingActiveFlow.value = false
                        pairingPayloadFlow.value = null
                    }
                    is PeerKeyringUiEvent.AddContact -> {
                        repository.addTrustedContact(event.contact)
                    }
                    is PeerKeyringUiEvent.RemoveContact -> {
                        repository.removeTrustedContact(event.userId)
                        if (selectedContactFlow.value?.userId == event.userId) {
                            selectedContactFlow.value = null
                        }
                    }
                    is PeerKeyringUiEvent.UpdateSearchQuery -> {
                        searchQueryFlow.value = event.query
                    }
                    is PeerKeyringUiEvent.SelectContact -> {
                        selectedContactFlow.value = event.contact
                    }
                    is PeerKeyringUiEvent.OpenShareDialog -> {
                        isShareDialogOpenFlow.value = true
                    }
                    is PeerKeyringUiEvent.DismissShareDialog -> {
                        isShareDialogOpenFlow.value = false
                    }
                    is PeerKeyringUiEvent.OpenImportDialog -> {
                        importInputFlow.value = ""
                        importErrorFlow.value = null
                        isImportDialogOpenFlow.value = true
                    }
                    is PeerKeyringUiEvent.DismissImportDialog -> {
                        isImportDialogOpenFlow.value = false
                        importErrorFlow.value = null
                    }
                    is PeerKeyringUiEvent.UpdateImportInput -> {
                        importInputFlow.value = event.input
                        importErrorFlow.value = null
                    }
                    is PeerKeyringUiEvent.ImportContact -> {
                        val parsed = parseContactCardUri(event.rawUriOrText)
                        if (parsed != null) {
                            repository.addTrustedContact(parsed)
                            isImportDialogOpenFlow.value = false
                            importInputFlow.value = ""
                            importErrorFlow.value = null
                        } else {
                            importErrorFlow.value = "Invalid Contact Card invite link or payload."
                        }
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            PeerKeyringUiState(
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(
                repository.identityState,
                repository.trustedContacts,
                pairingActiveFlow,
                pairingPayloadFlow,
                searchQueryFlow,
                selectedContactFlow,
                isShareDialogOpenFlow,
                isImportDialogOpenFlow,
                importInputFlow,
                importErrorFlow,
            ) { values ->
                val identity = values[0] as? UserIdentityState
                val contacts = (values[1] as? List<*>)?.filterIsInstance<ContactCardState>() ?: emptyList()
                val isPairing = values[2] as Boolean
                val payload = values[3] as? PairingPayloadState
                val query = values[4] as String
                val selected = values[5] as? ContactCardItemState
                val isShareOpen = values[6] as Boolean
                val isImportOpen = values[7] as Boolean
                val importInput = values[8] as String
                val importError = values[9] as? String

                val localFp = identity?.masterPublicKeyHex?.let { formatFingerprint(it) } ?: ""
                val localUri = if (identity != null) {
                    generateContactCardUri(
                        userId = identity.userId,
                        displayName = "My Device (${identity.userId})",
                        masterPublicKeyHex = identity.masterPublicKeyHex,
                        encryptionPublicKeyHex = identity.deviceEncryptionPublicKeyHex ?: "",
                    )
                } else ""

                val items = contacts.map { contact ->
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

                val filtered = if (query.isBlank()) {
                    items
                } else {
                    val q = query.trim().lowercase()
                    items.filter { item ->
                        item.displayName.lowercase().contains(q) ||
                            item.userId.lowercase().contains(q) ||
                            item.formattedFingerprint.lowercase().contains(q)
                    }
                }

                PeerKeyringUiState(
                    localUser = identity,
                    localFingerprint = localFp,
                    localContactCardUri = localUri,
                    contacts = contacts,
                    contactItems = items,
                    searchQuery = query,
                    filteredContacts = filtered,
                    selectedContact = selected,
                    isShareDialogOpen = isShareOpen,
                    isImportDialogOpen = isImportOpen,
                    importInputText = importInput,
                    importErrorMessage = importError,
                    isPairingActive = isPairing,
                    pairingPayload = payload,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
