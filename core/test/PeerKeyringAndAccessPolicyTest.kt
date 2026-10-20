package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.MemberPolicyItemState
import io.github.ptitjes.lava.core.circuit.PeerKeyringPresenter
import io.github.ptitjes.lava.core.circuit.PeerKeyringScreen
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiEvent
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyPresenter
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyScreen
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.core.circuit.formatFingerprint
import io.github.ptitjes.lava.core.circuit.generateContactCardUri
import io.github.ptitjes.lava.core.circuit.parseContactCardUri
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
val PeerKeyringAndAccessPolicyTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 15000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Fingerprint formatting & Contact Card parsing") {
        test("formats 16-character hexadecimal fingerprint in 4-character chunks.") {
            val fp1 = formatFingerprint("0123456789abcdef")
            assertEquals("0123-4567-89AB-CDEF", fp1)

            val fp2 = formatFingerprint("aabbccddeeff0011223344")
            assertEquals("AABB-CCDD-EEFF-0011", fp2)

            val fpEmpty = formatFingerprint("")
            assertEquals("0000-0000-0000-0000", fpEmpty)
        }

        test("generates and parses contact card URI correctly.") {
            val uri = generateContactCardUri("user-alice", "Alice Smith", "abcdef0123456789")
            assertEquals("lava:user?id=user-alice&name=Alice%20Smith&key=abcdef0123456789", uri)

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals("user-alice", parsed.userId)
            assertEquals("Alice Smith", parsed.displayName)
            assertEquals("abcdef0123456789", parsed.masterPublicKeyHex)
            assertTrue(parsed.verifiedAt > 0L)
        }

        test("returns null for malformed contact card text.") {
            val invalid = parseContactCardUri("https://example.com/invalid")
            assertNull(invalid)
        }
    }

    testSuite("PeerKeyringPresenter collaborator management") {
        test("displays trusted collaborators with formatted fingerprints and supports search filtering.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val presenter = PeerKeyringPresenter(repo, PeerKeyringScreen)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.localUser != null }

            // Add contacts
            val contactAlice = ContactCardState(
                userId = "user-alice",
                displayName = "Alice Wonderland",
                masterPublicKeyHex = "112233445566778899aabbccddeeff00",
                verifiedAt = 1000L,
            )
            val contactBob = ContactCardState(
                userId = "user-bob",
                displayName = "Bob Builder",
                masterPublicKeyHex = "aabbccddeeff00112233445566778899",
                verifiedAt = 2000L,
            )

            stateFlow.value.eventSink(PeerKeyringUiEvent.AddContact(contactAlice))
            stateFlow.value.eventSink(PeerKeyringUiEvent.AddContact(contactBob))

            waitUntil { stateFlow.value.contactItems.size == 2 }

            val aliceItem = stateFlow.value.contactItems.first { it.userId == "user-alice" }
            assertEquals("1122-3344-5566-7788", aliceItem.formattedFingerprint)
            assertEquals("Alice Wonderland", aliceItem.displayName)
            assertTrue(aliceItem.isVerifiedInPerson)

            // Search filter by name
            stateFlow.value.eventSink(PeerKeyringUiEvent.UpdateSearchQuery("alice"))
            waitUntil { stateFlow.value.filteredContacts.size == 1 }
            assertEquals("user-alice", stateFlow.value.filteredContacts.first().userId)

            // Search filter by fingerprint
            stateFlow.value.eventSink(PeerKeyringUiEvent.UpdateSearchQuery("AABB-CCDD"))
            waitUntil { stateFlow.value.searchQuery == "AABB-CCDD" && stateFlow.value.filteredContacts.size == 1 }
            assertEquals("user-bob", stateFlow.value.filteredContacts.first().userId)

            // Clear search
            stateFlow.value.eventSink(PeerKeyringUiEvent.UpdateSearchQuery(""))
            waitUntil { stateFlow.value.filteredContacts.size == 2 }

            // Remove contact
            stateFlow.value.eventSink(PeerKeyringUiEvent.RemoveContact("user-bob"))
            waitUntil { stateFlow.value.contactItems.size == 1 }
            assertEquals("user-alice", stateFlow.value.contactItems.first().userId)

            scope.cancel()
        }

        test("imports contact via Contact Card invite link dialog.") {
            val store = InMemoryDurableStore()
            val repo = LavaIdentityRepository(store)
            val presenter = PeerKeyringPresenter(repo, PeerKeyringScreen)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.localUser != null }

            // Open import dialog
            stateFlow.value.eventSink(PeerKeyringUiEvent.OpenImportDialog)
            waitUntil { stateFlow.value.isImportDialogOpen }

            // Enter valid invite link
            val inviteLink = "lava:user?id=user-charlie&name=Charlie%20Chaplin&key=9988776655443322"
            stateFlow.value.eventSink(PeerKeyringUiEvent.UpdateImportInput(inviteLink))
            stateFlow.value.eventSink(PeerKeyringUiEvent.ImportContact(inviteLink))

            waitUntil { !stateFlow.value.isImportDialogOpen }
            waitUntil { stateFlow.value.contactItems.any { it.userId == "user-charlie" } }

            val imported = stateFlow.value.contactItems.first { it.userId == "user-charlie" }
            assertEquals("Charlie Chaplin", imported.displayName)
            assertEquals("9988-7766-5544-3322", imported.formattedFingerprint)

            scope.cancel()
        }
    }

    testSuite("RootAccessPolicyPresenter membership & forward secrecy rotation") {
        test("manages member roles and enforces Owner privileges.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "owner-alice")
            engine.createRoot("shared-workspace", rootId = "shared-workspace")
            val repo = LavaAccessRepository(engine)
            val presenter = RootAccessPolicyPresenter(
                repository = repo,
                screen = RootAccessPolicyScreen(rootId = "shared-workspace"),
                currentUserId = "owner-alice",
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.isOwner }

            // Grant Editor role to Bob
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.GrantRole("user-bob", AccessRole.Editor))
            waitUntil { stateFlow.value.members.any { it.userId == "user-bob" } }

            val bobMember = stateFlow.value.members.first { it.userId == "user-bob" }
            assertEquals(AccessRole.Editor, bobMember.role)
            assertFalse(bobMember.isRevoked)

            // Update Bob to Viewer
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.GrantRole("user-bob", AccessRole.Viewer))
            waitUntil { stateFlow.value.members.first { it.userId == "user-bob" }.role == AccessRole.Viewer }

            scope.cancel()
            engine.close()
        }

        test("revoking collaborator displays confirmation, rotates key epoch, and encapsulates remaining members.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "owner-alice")
            engine.createRoot("project-root", rootId = "project-root")
            val repo = LavaAccessRepository(engine)
            val presenter = RootAccessPolicyPresenter(
                repository = repo,
                screen = RootAccessPolicyScreen(rootId = "project-root"),
                currentUserId = "owner-alice",
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.isOwner }

            // Add members
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.GrantRole("owner-alice", AccessRole.Owner))
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.GrantRole("collaborator-bob", AccessRole.Editor))
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.GrantRole("collaborator-carol", AccessRole.Viewer))

            waitUntil { stateFlow.value.members.size == 3 }
            assertEquals(1L, stateFlow.value.activeEpoch)

            val bobTarget = stateFlow.value.members.first { it.userId == "collaborator-bob" }

            // Request revoke confirmation dialog
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.RequestRevokeMember(bobTarget))
            waitUntil { stateFlow.value.revocationTarget != null }
            assertEquals("collaborator-bob", stateFlow.value.revocationTarget?.userId)
            assertTrue(stateFlow.value.revocationExplanation.contains("fresh security keys"))

            // Confirm revocation
            stateFlow.value.eventSink(RootAccessPolicyUiEvent.ConfirmRevokeMember("collaborator-bob"))

            waitUntil { stateFlow.value.revocationTarget == null }
            waitUntil { stateFlow.value.activeEpoch == 2L }

            val remainingMembers = stateFlow.value.members.filter { !it.isRevoked }
            assertEquals(2, remainingMembers.size)
            assertTrue(remainingMembers.any { it.userId == "owner-alice" })
            assertTrue(remainingMembers.any { it.userId == "collaborator-carol" })

            val revokedBob = stateFlow.value.members.first { it.userId == "collaborator-bob" }
            assertTrue(revokedBob.isRevoked)

            val ratchet = stateFlow.value.lastRatchetResult
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(2, ratchet.encapsulatedMembers.size)
            assertTrue(ratchet.encapsulatedMembers.contains("owner-alice"))
            assertTrue(ratchet.encapsulatedMembers.contains("collaborator-carol"))
            assertFalse(ratchet.encapsulatedMembers.contains("collaborator-bob"))

            scope.cancel()
            engine.close()
        }
    }
}
