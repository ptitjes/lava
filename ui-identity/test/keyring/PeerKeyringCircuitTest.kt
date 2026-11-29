package io.github.ptitjes.lava.keyring

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.ContactCardState
import io.github.ptitjes.lava.core.identity.UserIdentityState
import io.github.ptitjes.lava.ui.identity.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.identity.keyring.ContactsStateProducer
import io.github.ptitjes.lava.ui.identity.keyring.ImportContactFormState
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringPresenter
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.DismissImportDialog
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.DismissShareDialog
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.ImportContact
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.OpenImportDialog
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.OpenShareDialog
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.RemoveContact
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.SelectContact
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.UpdateImportInput
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringScreen.Event.UpdateSearchQuery
import io.github.ptitjes.lava.ui.identity.keyring.PeerKeyringUi
import io.github.ptitjes.lava.ui.identity.keyring.formatFingerprint
import io.github.ptitjes.lava.ui.identity.keyring.generateContactCardUri
import io.github.ptitjes.lava.ui.identity.keyring.parseContactCardUri
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

val PeerKeyringCircuitTest by testSuite {

    testSuite("Contact Card URI parsing and generation") {
        test("generates and parses contact card URIs deterministically.") {
            val uri = generateContactCardUri(
                userId = "user-alice",
                displayName = "Alice Wonderland",
                masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                encryptionPublicKeyHex = "1122334455667788",
                rendezvousHint = "ws://192.168.1.1:8080",
            )

            assertEquals(
                "lava:user?id=user-alice&name=Alice%20Wonderland&key=0102030405060708090a0b0c0d0e0f10&enc=1122334455667788&rendezvous=ws://192.168.1.1:8080",
                uri,
            )

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals("user-alice", parsed.userId)
            assertEquals("Alice Wonderland", parsed.displayName)
            assertEquals("0102030405060708090a0b0c0d0e0f10", parsed.masterPublicKeyHex)
            assertEquals("1122334455667788", parsed.encryptionPublicKeyHex)
            assertEquals("ws://192.168.1.1:8080", parsed.rendezvousHint)

            // Invalid URI parsing returns null
            assertNull(parseContactCardUri("invalid:uri"))
            assertNull(parseContactCardUri("lava:other?id=123"))

            // Fingerprint formatting
            assertEquals("0102-0304-0506-0708", formatFingerprint("0102030405060708090a0b0c0d0e0f10"))
            assertEquals("0000-0000-0000-0000", formatFingerprint(""))
        }
    }

    testSuite("ContactsStateProducer output") {
        test("observes local user identity and formats trusted contacts without presenter duplication") {
            val localIdentity = UserIdentityState(
                userId = "user-local",
                masterPublicKeyHex = "11223344556677889900aabbccddeeff",
                deviceEncryptionPublicKeyHex = "ffeeddccbbaa00998877665544332211",
            )
            val contactsFlow = MutableStateFlow<List<ContactCardState>>(emptyList())
            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns contactsFlow
                everySuspend { addContact(any<ContactCardState>()) } calls { args ->
                    val contact = args.arg<ContactCardState>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.userId == contact.userId } + contact
                }
            }

            val producer = ContactsStateProducer(identityStore, contactStore)
            val testPresenter = object : Presenter<ContactsStateProducer.State> {
                @Composable
                override fun present(): ContactsStateProducer.State = producer.produce()
            }

            testPresenter.test {
                var initial = awaitItem()
                while (initial.localUser == null) {
                    initial = awaitItem()
                }
                assertNotNull(initial.localUser)
                assertTrue(initial.localFingerprint.isNotBlank())
                assertTrue(initial.localContactCardUri.startsWith("lava:user?"))
                assertTrue(initial.contactItems.isEmpty())

                val validCardUri = generateContactCardUri(
                    userId = "peer-alice",
                    displayName = "Alice Wonderland",
                    masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                    encryptionPublicKeyHex = "1122334455667788",
                )
                val parsed = parseContactCardUri(validCardUri)
                assertNotNull(parsed)
                contactStore.addContact(parsed)

                var withAlice = awaitItem()
                while (withAlice.contactItems.isEmpty()) {
                    withAlice = awaitItem()
                }
                assertEquals(1, withAlice.contactItems.size)
                assertEquals("Alice Wonderland", withAlice.contactItems.first().displayName)
                assertEquals("0102-0304-0506-0708", withAlice.contactItems.first().formattedFingerprint)
            }
        }
    }

    testSuite("Presenter state emissions and intents") {
        test("emits local identity and manages dialogs, memoized search filtering, import, and removal.") {
            val localIdentity = UserIdentityState(
                userId = "user-local",
                masterPublicKeyHex = "11223344556677889900aabbccddeeff",
                deviceEncryptionPublicKeyHex = "ffeeddccbbaa00998877665544332211",
            )
            val contactsFlow = MutableStateFlow<List<ContactCardState>>(emptyList())
            val identityStore = mock<IdentityStore> {
                every { identityState } returns MutableStateFlow(localIdentity)
            }
            val contactStore = mock<ContactStore> {
                every { trustedContacts } returns contactsFlow
                everySuspend { addContact(any<ContactCardState>()) } calls { args ->
                    val contact = args.arg<ContactCardState>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.userId == contact.userId } + contact
                }
                everySuspend { removeContact(any()) } calls { args ->
                    val userId = args.arg<String>(0)
                    contactsFlow.value = contactsFlow.value.filterNot { it.userId == userId }
                    true
                }
            }

            val presenter = PeerKeyringPresenter(identityStore, contactStore)

            presenter.test {
                    var initial = awaitItem()
                    while (initial.localUser == null) {
                        initial = awaitItem()
                    }
                    assertNotNull(initial.localUser)
                    assertTrue(initial.localFingerprint.isNotBlank())
                    assertTrue(initial.localContactCardUri.startsWith("lava:user?"))
                    assertNull(initial.dialog)

                    // Open and dismiss share dialog
                    initial.eventSink(OpenShareDialog)
                    val shareOpen = awaitItem()
                    val shareCard = shareOpen.dialog
                    assertTrue(shareCard is PeerKeyringScreen.Dialog.ShareCard)
                    assertEquals(shareOpen.localContactCardUri, shareCard.uri)
                    assertEquals(shareOpen.localFingerprint, shareCard.fingerprint)

                    shareOpen.eventSink(DismissShareDialog)
                    val shareClosed = awaitItem()
                    assertNull(shareClosed.dialog)

                    // Open import dialog, update text, dismiss
                    shareClosed.eventSink(OpenImportDialog)
                    val importOpen = awaitItem()
                    val importCard = importOpen.dialog
                    assertTrue(importCard is PeerKeyringScreen.Dialog.ImportCard)
                    assertEquals("", importCard.inputText)
                    assertNull(importCard.errorMessage)

                    importOpen.eventSink(UpdateImportInput("lava:user?id=test"))
                    val inputUpdated = awaitItem()
                    val inputUpdatedCard = inputUpdated.dialog as PeerKeyringScreen.Dialog.ImportCard
                    assertEquals("lava:user?id=test", inputUpdatedCard.inputText)

                    inputUpdated.eventSink(DismissImportDialog)
                    val importClosed = awaitItem()
                    assertNull(importClosed.dialog)

                    // Import invalid contact card (validation error)
                    importClosed.eventSink(OpenImportDialog)
                    val importReopen = awaitItem()
                    importReopen.eventSink(ImportContact("invalid:link"))
                    val importFailed = awaitItem()
                    val failedCard = importFailed.dialog
                    assertTrue(failedCard is PeerKeyringScreen.Dialog.ImportCard)
                    assertEquals("Invalid Contact Card invite link or payload.", failedCard.errorMessage)

                    // Import valid contact card
                    val validCardUri = generateContactCardUri(
                        userId = "peer-bob",
                        displayName = "Bob",
                        masterPublicKeyHex = "aabbccddeeff00112233445566778899",
                        encryptionPublicKeyHex = "9988776655443322",
                    )
                    importFailed.eventSink(ImportContact(validCardUri))

                    // Consume until contact is present and dialog dismissed
                    var withBob = awaitItem()
                    while (withBob.contactItems.none { it.userId == "peer-bob" } || withBob.dialog != null) {
                        withBob = awaitItem()
                    }
                    assertEquals(1, withBob.contactItems.size)
                    assertEquals("Bob", withBob.contactItems.first().displayName)
                    assertEquals("AABB-CCDD-EEFF-0011", withBob.contactItems.first().formattedFingerprint)
                    assertNull(withBob.dialog)

                    // Search filtering
                    withBob.eventSink(UpdateSearchQuery("nonexistent"))
                    var searchEmpty = awaitItem()
                    while (searchEmpty.searchQuery != "nonexistent") {
                        searchEmpty = awaitItem()
                    }
                    assertEquals("nonexistent", searchEmpty.searchQuery)
                    assertTrue(searchEmpty.filteredContacts.isEmpty())

                    searchEmpty.eventSink(UpdateSearchQuery("bob"))
                    var searchFound = awaitItem()
                    while (searchFound.searchQuery != "bob") {
                        searchFound = awaitItem()
                    }
                    assertEquals(1, searchFound.filteredContacts.size)

                    // Clear search
                    searchFound.eventSink(UpdateSearchQuery(""))
                    var searchCleared = awaitItem()
                    while (searchCleared.searchQuery != "") {
                        searchCleared = awaitItem()
                    }
                    assertEquals(1, searchCleared.filteredContacts.size)

                    // Memoization check: opening dialog or updating input does not recompute filtered contacts list instance
                    val initialFilteredInstance = searchCleared.filteredContacts
                    searchCleared.eventSink(OpenShareDialog)
                    val shareModalOpen = awaitItem()
                    assertSame(initialFilteredInstance, shareModalOpen.filteredContacts)

                    shareModalOpen.eventSink(DismissShareDialog)
                    val shareModalClosed = awaitItem()
                    assertSame(initialFilteredInstance, shareModalClosed.filteredContacts)

                    // Select contact
                    val bobItem = shareModalClosed.contactItems.first()
                    shareModalClosed.eventSink(SelectContact(bobItem))
                    var contactSelected = awaitItem()
                    while (contactSelected.selectedContact == null) {
                        contactSelected = awaitItem()
                    }
                    assertEquals(bobItem.userId, contactSelected.selectedContact.userId)

                    // Remove contact
                    contactSelected.eventSink(RemoveContact("peer-bob"))
                    var contactRemoved = awaitItem()
                    while (contactRemoved.contactItems.any { it.userId == "peer-bob" } || contactRemoved.selectedContact != null) {
                        contactRemoved = awaitItem()
                    }
                    assertTrue(contactRemoved.contactItems.isEmpty())
                    assertNull(contactRemoved.selectedContact)
                }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for share dialog and contact removal.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val contact = ContactCardItemState(
                userId = "user-alice",
                displayName = "Alice",
                masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                formattedFingerprint = "0102-0304-0506-0708",
            )
            val state = PeerKeyringScreen.State(
                contactItems = listOf(contact),
                filteredContacts = listOf(contact),
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        PeerKeyringUi(state = state)
                    }
                }

                onNodeWithText("My Card").performClick()
                events.assertEvent(OpenShareDialog)

                onNodeWithText("+ Import").performClick()
                events.assertEvents(
                    OpenShareDialog,
                    OpenImportDialog,
                )

                onNodeWithContentDescription("Remove Alice").performClick()
                events.assertEvents(
                    OpenShareDialog,
                    OpenImportDialog,
                    RemoveContact("user-alice"),
                )

                onNodeWithText("Filter contacts by name or fingerprint...").performTextInput("bob")
                waitForIdle()
                events.assertEvents(
                    OpenShareDialog,
                    OpenImportDialog,
                    RemoveContact("user-alice"),
                    UpdateSearchQuery("bob"),
                )
            }
        }

        test("renders share contact card dialog and copies contact card URI.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val sampleUri = "lava:user?id=user-1&key=01020304"
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ShareCard(
                    uri = sampleUri,
                    fingerprint = "0102-0304-0506-0708",
                ),
                localFingerprint = "0102-0304-0506-0708",
                localContactCardUri = sampleUri,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        PeerKeyringUi(state = state)
                    }
                }

                onNodeWithText("Your Contact Card").assertExists()
                onNodeWithText(sampleUri).assertExists()
                onNodeWithText("Copy Link").performClick()
                onNodeWithText("Copied!").assertExists()
            }
        }

        test("renders import contact card dialog with validation error message.") {
            val events = TestEventSink<PeerKeyringScreen.Event>()
            val formState = ImportContactFormState(initialInput = "invalid:uri")
            formState.submit()
            val state = PeerKeyringScreen.State(
                dialog = PeerKeyringScreen.Dialog.ImportCard(form = formState),
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        PeerKeyringUi(state = state)
                    }
                }

                onNodeWithText("Import Contact Card").assertExists()
                onNodeWithText("Invalid Contact Card invite link or payload.").assertExists()
            }
        }
    }
}
