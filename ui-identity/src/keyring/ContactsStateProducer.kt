package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitUiState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.contracts.generateContactCardUri
import io.github.ptitjes.lava.ui.utils.retain
import us.tractat.kuilt.identity.PersonaId

@Inject
public class ContactsStateProducer(
    private val identityStore: IdentityStore,
    private val contactStore: ContactStore,
) {
    public data class State(
        val localUser: UserIdentityState? = null,
        val localFingerprint: String = "",
        val localContactCardUri: String = "",
        val contactItems: List<ContactCardItemState> = emptyList(),
    ) : CircuitUiState {
        public val contacts: List<ContactCardItemState>
            get() = contactItems
    }

    @Composable
    public fun produce(): State {
        val identityState by identityStore.identityState.collectAsRetainedState(null)
        val rawContacts by contactStore.trustedContacts.collectAsRetainedState(emptyList())

        val localFingerprint =
            remember(identityState?.userId, identityState?.masterPublicKeyHex) {
                val id = identityState
                if (id != null) formatFingerprint(id.userId.ifBlank { id.masterPublicKeyHex })
                else ""
            }

        var localContactCardUri by retain { mutableStateOf("") }
        LaunchedEffect(identityState?.userId, identityState?.deviceEncryptionPublicKeyHex) {
            localContactCardUri = buildLocalContactCardUri(identityState)
        }

        val contactItems =
            remember(rawContacts) {
                rawContacts.map { contact ->
                    ContactCardItemState(
                        personaId = contact.personaId,
                        displayName = contact.displayName,
                        compactInceptionHex = contact.compactInceptionHex,
                        activeDeviceSealAnnouncements = contact.activeDeviceSealAnnouncements,
                        rendezvousHint = contact.rendezvousHint,
                        formattedFingerprint = formatFingerprint(contact.personaId),
                        verifiedAt = contact.verifiedAt,
                        isVerifiedInPerson = contact.verifiedAt > 0L,
                    )
                }
            }

        return State(
            localUser = identityState,
            localFingerprint = localFingerprint,
            localContactCardUri = localContactCardUri,
            contactItems = contactItems,
        )
    }

    private suspend fun buildLocalContactCardUri(identity: UserIdentityState?): String {
        val id = identity ?: return ""
        val personaId = PersonaId.parse(id.userId) ?: return ""
        val inceptionBundle = runSuspendCatching { identityStore.getInceptionBundle() }.getOrNull()
        val announcement = runSuspendCatching {
            identityStore.getDeviceSealAnnouncement()
        }
            .getOrNull()
        val inception =
            inceptionBundle?.let { runCatching { it.toInception() }.getOrNull() } ?: return ""
        return generateContactCardUri(
            personaId = personaId,
            inception = inception,
            displayName = "My Device (${id.userId})",
            activeDeviceSealAnnouncements = listOfNotNull(announcement),
        )
    }

    @Composable public operator fun invoke(): State = produce()
}
