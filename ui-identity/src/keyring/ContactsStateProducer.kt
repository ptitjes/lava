package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitUiState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.contracts.generateContactCardUri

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
            remember(identityState?.masterPublicKeyHex) {
                identityState?.masterPublicKeyHex?.let { formatFingerprint(it) } ?: ""
            }

        val localContactCardUri =
            remember(identityState) {
                if (identityState != null) {
                    generateContactCardUri(
                        userId = identityState!!.userId,
                        displayName = "My Device (${identityState!!.userId})",
                        masterPublicKeyHex = identityState!!.masterPublicKeyHex,
                        encryptionPublicKeyHex = identityState!!.deviceEncryptionPublicKeyHex ?: "",
                    )
                } else {
                    ""
                }
            }

        val contactItems =
            remember(rawContacts) {
                rawContacts.map { contact ->
                    ContactCardItemState(
                        userId = contact.userId,
                        displayName = contact.displayName,
                        masterPublicKeyHex = contact.masterPublicKeyHex,
                        encryptionPublicKeyHex = contact.encryptionPublicKeyHex,
                        rendezvousHint = contact.rendezvousHint,
                        formattedFingerprint = formatFingerprint(contact.masterPublicKeyHex),
                        activeDeviceCertificates = contact.activeDeviceCertificates,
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

    @Composable public operator fun invoke(): State = produce()
}
