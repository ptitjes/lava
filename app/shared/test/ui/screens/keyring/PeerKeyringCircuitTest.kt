package io.github.ptitjes.lava.keyring

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringPresenter
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.CancelPairing
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.DismissImportDialog
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.DismissShareDialog
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.ImportContact
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.OpenImportDialog
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.OpenShareDialog
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.RemoveContact
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.SelectContact
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.StartPairing
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.UpdateImportInput
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen.Event.UpdateSearchQuery
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringUi
import io.github.ptitjes.lava.ui.screens.keyring.formatFingerprint
import io.github.ptitjes.lava.ui.screens.keyring.generateContactCardUri
import io.github.ptitjes.lava.ui.screens.keyring.parseContactCardUri
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    testSuite("Presenter state emissions and intents") {
        test("emits local identity and manages contact search, import, and removal.") {
            val graph = getPlatformAppGraph()
            try {
                val identityRepo = graph.identityRepository
                val presenter = PeerKeyringPresenter(identityRepo)

                presenter.test {
                    var initial = awaitItem()
                    while (initial.localUser == null) {
                        initial = awaitItem()
                    }
                    assertNotNull(initial.localUser)
                    assertTrue(initial.localFingerprint.isNotBlank())
                    assertTrue(initial.localContactCardUri.startsWith("lava:user?"))
                    assertFalse(initial.isShareDialogOpen)
                    assertFalse(initial.isImportDialogOpen)
                    assertFalse(initial.isPairingActive)

                    // Open and dismiss share dialog
                    initial.eventSink(OpenShareDialog)
                    val shareOpen = awaitItem()
                    assertTrue(shareOpen.isShareDialogOpen)

                    shareOpen.eventSink(DismissShareDialog)
                    val shareClosed = awaitItem()
                    assertFalse(shareClosed.isShareDialogOpen)

                    // Open import dialog, update text, dismiss
                    shareClosed.eventSink(OpenImportDialog)
                    val importOpen = awaitItem()
                    assertTrue(importOpen.isImportDialogOpen)
                    assertEquals("", importOpen.importInputText)

                    importOpen.eventSink(UpdateImportInput("lava:user?id=test"))
                    val inputUpdated = awaitItem()
                    assertEquals("lava:user?id=test", inputUpdated.importInputText)

                    inputUpdated.eventSink(DismissImportDialog)
                    val importClosed = awaitItem()
                    assertFalse(importClosed.isImportDialogOpen)

                    // Import invalid contact card
                    importClosed.eventSink(ImportContact("invalid:link"))
                    val importFailed = awaitItem()
                    assertEquals("Invalid Contact Card invite link or payload.", importFailed.importErrorMessage)

                    // Import valid contact card
                    val validCardUri = generateContactCardUri(
                        userId = "peer-bob",
                        displayName = "Bob",
                        masterPublicKeyHex = "aabbccddeeff00112233445566778899",
                        encryptionPublicKeyHex = "9988776655443322",
                    )
                    importFailed.eventSink(ImportContact(validCardUri))

                    // Consume until contact is present
                    var withBob = awaitItem()
                    while (withBob.contacts.none { it.userId == "peer-bob" }) {
                        withBob = awaitItem()
                    }
                    assertEquals(1, withBob.contacts.size)
                    assertEquals("Bob", withBob.contacts.first().displayName)
                    assertEquals(1, withBob.contactItems.size)
                    assertEquals("AABB-CCDD-EEFF-0011", withBob.contactItems.first().formattedFingerprint)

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

                    // Select contact
                    val bobItem = searchCleared.contactItems.first()
                    searchCleared.eventSink(SelectContact(bobItem))
                    var contactSelected = awaitItem()
                    while (contactSelected.selectedContact == null) {
                        contactSelected = awaitItem()
                    }
                    assertEquals(bobItem.userId, contactSelected.selectedContact.userId)

                    // Remove contact
                    contactSelected.eventSink(RemoveContact("peer-bob"))
                    var contactRemoved = awaitItem()
                    while (contactRemoved.contacts.any { it.userId == "peer-bob" } || contactRemoved.selectedContact != null) {
                        contactRemoved = awaitItem()
                    }
                    assertTrue(contactRemoved.contacts.isEmpty())
                    assertNull(contactRemoved.selectedContact)

                    // Device pairing
                    contactRemoved.eventSink(StartPairing)
                    var pairingActive = awaitItem()
                    while (!pairingActive.isPairingActive || pairingActive.pairingPayload == null) {
                        pairingActive = awaitItem()
                    }
                    assertTrue(pairingActive.isPairingActive)
                    assertNotNull(pairingActive.pairingPayload)

                    pairingActive.eventSink(CancelPairing)
                    var pairingCancelled = awaitItem()
                    while (pairingCancelled.isPairingActive || pairingCancelled.pairingPayload != null) {
                        pairingCancelled = awaitItem()
                    }
                    assertFalse(pairingCancelled.isPairingActive)
                    assertNull(pairingCancelled.pairingPayload)
                }
            } finally {
                graph.close()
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
                contacts = listOf(
                    ContactCardState(
                        userId = "user-alice",
                        displayName = "Alice",
                        masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                    ),
                ),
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
                isShareDialogOpen = true,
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
    }
}
