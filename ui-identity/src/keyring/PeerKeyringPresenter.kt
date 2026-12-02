package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.ui.contracts.ContactCardItemState
import io.github.ptitjes.lava.ui.contracts.ImportContactFormState
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch

@CircuitInject(PeerKeyringScreen::class, AppScope::class)
@Inject
public class PeerKeyringPresenter(
    private val contactsProducer: ContactsStateProducer,
    private val contactStore: ContactStore,
) : Presenter<PeerKeyringScreen.State> {

    public constructor(
        identityStore: IdentityStore,
        contactStore: ContactStore,
    ) : this(
        contactsProducer = ContactsStateProducer(identityStore, contactStore),
        contactStore = contactStore,
    )

    private enum class ActiveDialog {
        SHARE,
        IMPORT,
    }

    @Composable
    override fun present(): PeerKeyringScreen.State {
        val scope = rememberStableCoroutineScope()
        var searchQuery by retain { mutableStateOf("") }
        var selectedContact by retain { mutableStateOf<ContactCardItemState?>(null) }
        var activeDialog by retain { mutableStateOf<ActiveDialog?>(null) }

        val contactsState = contactsProducer()

        val importFormState = retain {
            ImportContactFormState(
                contactStore = contactStore,
                coroutineScope = scope,
                onDismiss = { activeDialog = null },
            )
        }

        val filteredContacts =
            remember(contactsState.contactItems, searchQuery) {
                filterContacts(contactsState.contactItems, searchQuery)
            }

        return PeerKeyringScreen.State(
            localUser = contactsState.localUser,
            localFingerprint = contactsState.localFingerprint,
            localContactCardUri = contactsState.localContactCardUri,
            contactItems = contactsState.contactItems,
            searchQuery = searchQuery,
            filteredContacts = filteredContacts,
            selectedContact = selectedContact,
            dialog = buildDialog(activeDialog, contactsState, importFormState),
            eventSink = { event ->
                handleEvent(
                    event = event,
                    scope = scope,
                    importFormState = importFormState,
                    getSelectedContact = { selectedContact },
                    setSelectedContact = { selectedContact = it },
                    setSearchQuery = { searchQuery = it },
                    setActiveDialog = { activeDialog = it },
                )
            },
        )
    }

    private fun filterContacts(
        contacts: List<ContactCardItemState>,
        searchQuery: String,
    ): List<ContactCardItemState> {
        if (searchQuery.isBlank()) return contacts
        val q = searchQuery.trim().lowercase()
        return contacts.filter { item ->
            item.displayName.lowercase().contains(q) ||
                item.userId.lowercase().contains(q) ||
                item.formattedFingerprint.lowercase().contains(q)
        }
    }

    private fun buildDialog(
        activeDialog: ActiveDialog?,
        contactsState: ContactsStateProducer.State,
        importFormState: ImportContactFormState,
    ): PeerKeyringScreen.Dialog? =
        when (activeDialog) {
            ActiveDialog.SHARE ->
                PeerKeyringScreen.Dialog.ShareCard(
                    uri = contactsState.localContactCardUri,
                    fingerprint = contactsState.localFingerprint,
                )
            ActiveDialog.IMPORT ->
                PeerKeyringScreen.Dialog.ImportCard(
                    form = importFormState,
                    inputText = importFormState.inputText,
                    errorMessage = importFormState.errorMessage,
                )
            null -> null
        }

    private fun handleEvent(
        event: PeerKeyringScreen.Event,
        scope: kotlinx.coroutines.CoroutineScope,
        importFormState: ImportContactFormState,
        getSelectedContact: () -> ContactCardItemState?,
        setSelectedContact: (ContactCardItemState?) -> Unit,
        setSearchQuery: (String) -> Unit,
        setActiveDialog: (ActiveDialog?) -> Unit,
    ) {
        when (event) {
            is PeerKeyringScreen.Event.AddContact ->
                scope.launch { contactStore.addContact(event.contact) }
            is PeerKeyringScreen.Event.RemoveContact ->
                scope.launch {
                    contactStore.removeContact(event.userId)
                    if (getSelectedContact()?.userId == event.userId) {
                        setSelectedContact(null)
                    }
                }
            is PeerKeyringScreen.Event.UpdateSearchQuery -> setSearchQuery(event.query)
            is PeerKeyringScreen.Event.SelectContact -> setSelectedContact(event.contact)
            is PeerKeyringScreen.Event.OpenShareDialog -> setActiveDialog(ActiveDialog.SHARE)
            is PeerKeyringScreen.Event.DismissShareDialog,
            is PeerKeyringScreen.Event.DismissImportDialog,
            is PeerKeyringScreen.Event.DismissDialog -> {
                setActiveDialog(null)
                importFormState.reset()
            }
            is PeerKeyringScreen.Event.OpenImportDialog -> {
                importFormState.reset()
                setActiveDialog(ActiveDialog.IMPORT)
            }
            is PeerKeyringScreen.Event.UpdateImportInput -> importFormState.updateInput(event.input)
            is PeerKeyringScreen.Event.ImportContact -> importFormState.submit(event.rawUriOrText)
        }
    }
}
