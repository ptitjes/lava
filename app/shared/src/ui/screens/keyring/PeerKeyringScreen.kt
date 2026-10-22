package io.github.ptitjes.lava.ui.screens.keyring

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
public data object PeerKeyringScreen : Screen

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
