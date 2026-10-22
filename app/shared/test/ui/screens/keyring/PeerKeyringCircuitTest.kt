package io.github.ptitjes.lava.keyring

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.keyring.ContactCardItemState
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringPresenter
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringScreen
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringUi
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringUiEvent
import io.github.ptitjes.lava.ui.screens.keyring.PeerKeyringUiState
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

    testSuite("Circuit DI resolution") {
        test("AppGraph.circuit resolves both PeerKeyringPresenter and PeerKeyringUi.") {
            val graph = getPlatformAppGraph()
            try {
                val circuit = graph.circuit
                assertNotNull(circuit)

                val presenter = circuit.presenter(PeerKeyringScreen, FakeNavigator(PeerKeyringScreen))
                assertNotNull(presenter, "Circuit must resolve PeerKeyringPresenter from Metro multibindings")

                val ui = circuit.ui(PeerKeyringScreen)
                assertNotNull(ui, "Circuit must resolve PeerKeyringUi from Metro multibindings")
            } finally {
                graph.engine.close()
            }
        }
    }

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
                    initial.eventSink(PeerKeyringUiEvent.OpenShareDialog)
                    val shareOpen = awaitItem()
                    assertTrue(shareOpen.isShareDialogOpen)

                    shareOpen.eventSink(PeerKeyringUiEvent.DismissShareDialog)
                    val shareClosed = awaitItem()
                    assertFalse(shareClosed.isShareDialogOpen)

                    // Open import dialog, update text, dismiss
                    shareClosed.eventSink(PeerKeyringUiEvent.OpenImportDialog)
                    val importOpen = awaitItem()
                    assertTrue(importOpen.isImportDialogOpen)
                    assertEquals("", importOpen.importInputText)

                    importOpen.eventSink(PeerKeyringUiEvent.UpdateImportInput("lava:user?id=test"))
                    val inputUpdated = awaitItem()
                    assertEquals("lava:user?id=test", inputUpdated.importInputText)

                    inputUpdated.eventSink(PeerKeyringUiEvent.DismissImportDialog)
                    val importClosed = awaitItem()
                    assertFalse(importClosed.isImportDialogOpen)

                    // Import invalid contact card
                    importClosed.eventSink(PeerKeyringUiEvent.ImportContact("invalid:link"))
                    val importFailed = awaitItem()
                    assertEquals("Invalid Contact Card invite link or payload.", importFailed.importErrorMessage)

                    // Import valid contact card
                    val validCardUri = generateContactCardUri(
                        userId = "peer-bob",
                        displayName = "Bob",
                        masterPublicKeyHex = "aabbccddeeff00112233445566778899",
                        encryptionPublicKeyHex = "9988776655443322",
                    )
                    importFailed.eventSink(PeerKeyringUiEvent.ImportContact(validCardUri))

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
                    withBob.eventSink(PeerKeyringUiEvent.UpdateSearchQuery("nonexistent"))
                    val searchEmpty = awaitItem()
                    assertEquals("nonexistent", searchEmpty.searchQuery)
                    assertTrue(searchEmpty.filteredContacts.isEmpty())

                    searchEmpty.eventSink(PeerKeyringUiEvent.UpdateSearchQuery("bob"))
                    val searchFound = awaitItem()
                    assertEquals(1, searchFound.filteredContacts.size)

                    // Clear search
                    searchFound.eventSink(PeerKeyringUiEvent.UpdateSearchQuery(""))
                    val searchCleared = awaitItem()
                    assertEquals(1, searchCleared.filteredContacts.size)

                    // Select contact
                    val bobItem = searchCleared.contactItems.first()
                    searchCleared.eventSink(PeerKeyringUiEvent.SelectContact(bobItem))
                    val contactSelected = awaitItem()
                    assertEquals(bobItem.userId, contactSelected.selectedContact?.userId)

                    // Remove contact
                    contactSelected.eventSink(PeerKeyringUiEvent.RemoveContact("peer-bob"))
                    var contactRemoved = awaitItem()
                    while (contactRemoved.contacts.any { it.userId == "peer-bob" } || contactRemoved.selectedContact != null) {
                        contactRemoved = awaitItem()
                    }
                    assertTrue(contactRemoved.contacts.isEmpty())
                    assertNull(contactRemoved.selectedContact)

                    // Device pairing
                    contactRemoved.eventSink(PeerKeyringUiEvent.StartPairing)
                    var pairingActive = awaitItem()
                    while (!pairingActive.isPairingActive || pairingActive.pairingPayload == null) {
                        pairingActive = awaitItem()
                    }
                    assertTrue(pairingActive.isPairingActive)
                    assertNotNull(pairingActive.pairingPayload)

                    pairingActive.eventSink(PeerKeyringUiEvent.CancelPairing)
                    var pairingCancelled = awaitItem()
                    while (pairingCancelled.isPairingActive || pairingCancelled.pairingPayload != null) {
                        pairingCancelled = awaitItem()
                    }
                    assertFalse(pairingCancelled.isPairingActive)
                    assertNull(pairingCancelled.pairingPayload)
                }
            } finally {
                graph.engine.close()
            }
        }
    }

    testSuite("Stateless UI event sink") {
        test("dispatches UI events for share dialog and contact removal.") {
            val events = TestEventSink<PeerKeyringUiEvent>()
            val contact = ContactCardItemState(
                userId = "user-alice",
                displayName = "Alice",
                masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                formattedFingerprint = "0102-0304-0506-0708",
            )
            val state = PeerKeyringUiState(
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

                onNodeWithTag("btn_share_contact_card").performClick()
                events.assertEvent(PeerKeyringUiEvent.OpenShareDialog)

                onNodeWithTag("btn_import_contact_card").performClick()
                events.assertEvents(
                    PeerKeyringUiEvent.OpenShareDialog,
                    PeerKeyringUiEvent.OpenImportDialog,
                )

                onNodeWithTag("btn_remove_contact_user-alice").performClick()
                events.assertEvents(
                    PeerKeyringUiEvent.OpenShareDialog,
                    PeerKeyringUiEvent.OpenImportDialog,
                    PeerKeyringUiEvent.RemoveContact("user-alice"),
                )

                onNodeWithTag("keyring_search_input").performTextInput("bob")
                events.assertEvents(
                    PeerKeyringUiEvent.OpenShareDialog,
                    PeerKeyringUiEvent.OpenImportDialog,
                    PeerKeyringUiEvent.RemoveContact("user-alice"),
                    PeerKeyringUiEvent.UpdateSearchQuery("bob"),
                )
            }
        }
    }
}
