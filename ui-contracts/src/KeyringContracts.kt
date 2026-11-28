package io.github.ptitjes.lava.ui.contracts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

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
        val params =
            query.split("&").associate { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
            }
        val id = params["id"]
        return if (id != null) {
            val name = params["name"]?.replace("%20", " ") ?: id
            val key = params["key"] ?: ""
            val enc = params["enc"] ?: ""
            val rendezvous = params["rendezvous"]?.replace("%20", " ")
            ContactCardState(
                userId = id,
                displayName = name,
                masterPublicKeyHex = key,
                encryptionPublicKeyHex = enc,
                rendezvousHint = rendezvous,
                verifiedAt = Clock.System.now().toEpochMilliseconds(),
            )
        } else {
            null
        }
    }
    return if (trimmed.contains("{") && trimmed.contains("}")) {
        runCatching {
            contactJson.decodeFromString(ContactCardState.serializer(), trimmed)
        }
            .getOrNull()
    } else {
        null
    }
}

public class ImportContactFormState(
    initialInput: String = "",
    private val contactStore: ContactStore? = null,
    private val coroutineScope: CoroutineScope? = null,
    private val onDismiss: (() -> Unit)? = null,
) {
    public var inputText: String by mutableStateOf(initialInput)
        private set

    public var errorMessage: String? by mutableStateOf(null)
        private set

    public fun updateInput(text: String) {
        inputText = text
        errorMessage = null
    }

    public fun reset() {
        inputText = ""
        errorMessage = null
    }

    public fun submit(
        rawUriOrText: String = inputText,
        onSuccess: ((ContactCardState) -> Unit)? = null,
    ): Boolean {
        val inputToParse = rawUriOrText.ifBlank { inputText }
        val parsed = parseContactCardUri(inputToParse)
        return if (parsed != null) {
            errorMessage = null
            if (contactStore != null && coroutineScope != null) {
                coroutineScope.launch {
                    contactStore.addContact(parsed)
                    reset()
                    onDismiss?.invoke()
                    onSuccess?.invoke(parsed)
                }
            } else {
                reset()
                onDismiss?.invoke()
                onSuccess?.invoke(parsed)
            }
            true
        } else {
            errorMessage = "Invalid Contact Card invite link or payload."
            false
        }
    }
}

@Serializable
public data object PeerKeyringScreen : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class AddContact(val contact: ContactCardState) : Event

        public data class RemoveContact(val userId: String) : Event

        public data class UpdateSearchQuery(val query: String) : Event

        public data class SelectContact(val contact: ContactCardItemState?) : Event

        public data object OpenShareDialog : Event

        public data object DismissShareDialog : Event

        public data object OpenImportDialog : Event

        public data object DismissImportDialog : Event

        public data object DismissDialog : Event

        public data class UpdateImportInput(val input: String) : Event

        public data class ImportContact(val rawUriOrText: String) : Event
    }

    public sealed interface Dialog {
        public data class ShareCard(
            val uri: String,
            val fingerprint: String,
        ) : Dialog

        public data class ImportCard(
            val form: ImportContactFormState,
            val inputText: String = form.inputText,
            val errorMessage: String? = form.errorMessage,
        ) : Dialog
    }

    public data class State(
        val localUser: UserIdentityState? = null,
        val localFingerprint: String = "",
        val localContactCardUri: String = "",
        val contactItems: List<ContactCardItemState> = emptyList(),
        val searchQuery: String = "",
        val filteredContacts: List<ContactCardItemState> = emptyList(),
        val selectedContact: ContactCardItemState? = null,
        val dialog: Dialog? = null,
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState {
        public val contacts: List<ContactCardItemState>
            get() = contactItems
    }
}
