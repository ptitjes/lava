package io.github.ptitjes.lava.ui.contracts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.ContactCardState
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.core.identity.toCard
import io.github.ptitjes.lava.core.identity.toState
import io.github.ptitjes.lava.core.identity.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaId

public data class ContactCardItemState(
    val personaId: String,
    val displayName: String,
    val compactInceptionHex: String = "",
    val activeDeviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    val rendezvousHint: String? = null,
    val formattedFingerprint: String,
    val verifiedAt: Long = 0L,
    val isVerifiedInPerson: Boolean = false,
) {
    public val userId: String
        get() = personaId
}

public fun formatFingerprint(personaIdOrHex: String): String {
    val body = personaIdOrHex.removePrefix("persona:")
    val clean = body.filter { it.isLetterOrDigit() }.uppercase()
    if (clean.isBlank()) return "0000-0000-0000-0000"
    val take = clean.take(16).padEnd(16, '0')
    return take.chunked(4).joinToString("-")
}

public fun generateContactCardUri(
    personaId: PersonaId,
    inception: Inception,
    displayName: String,
    activeDeviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    rendezvousHint: String? = null,
): String =
    ContactCard.of(
            personaId = personaId,
            inception = inception,
            displayName = displayName,
            activeDeviceSealAnnouncements = activeDeviceSealAnnouncements,
            rendezvousHint = rendezvousHint,
        )
        .toUri()

public fun parseContactCardUri(rawUriOrText: String): ContactCardState? {
    val trimmed = rawUriOrText.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { ContactCard.parse(trimmed).toState() }.getOrNull()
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
                    val result = contactStore.importContactCard(parsed.toCard())
                    result.fold(
                        onSuccess = { imported ->
                            reset()
                            onDismiss?.invoke()
                            onSuccess?.invoke(imported.toState())
                        },
                        onFailure = { error ->
                            errorMessage = error.message ?: "Invalid or tampered Contact Card."
                        },
                    )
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

@CircuitSerializable(AppScope::class)
public data object PeerKeyringScreen : Screen {

    public sealed interface Event : CircuitUiEvent {
        public data class AddContact(val contact: ContactCardState) : Event

        public data class RemoveContact(val personaId: String) : Event

        public data class UpdateSearchQuery(val query: String) : Event

        public data class SelectContact(val contact: ContactCardItemState?) : Event

        public data object OpenShareDialog : Event

        public data object DismissShareDialog : Event

        public data object OpenImportDialog : Event

        public data object DismissImportDialog : Event

        public data class ExportContactPublicPersona(val personaId: String) : Event

        public data object DismissExportPublicPersonaDialog : Event

        public data object DismissDialog : Event

        public data class UpdateImportInput(val input: String) : Event

        public data class ImportContact(val rawUriOrText: String) : Event
    }

    public sealed interface Dialog {
        public data class ShareCard(
            val uri: String,
            val fingerprint: String,
            val personaId: String = "",
        ) : Dialog

        public data class ImportCard(
            val form: ImportContactFormState,
            val inputText: String = form.inputText,
            val errorMessage: String? = form.errorMessage,
        ) : Dialog

        public data class ExportPublicPersona(
            val personaId: String,
            val displayName: String,
            val qrPayload: String,
            val bundleText: String,
            val errorMessage: String? = null,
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
