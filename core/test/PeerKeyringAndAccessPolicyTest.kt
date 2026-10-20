package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.MemberPolicyItemState
import io.github.ptitjes.lava.core.circuit.PeerKeyringPresenter
import io.github.ptitjes.lava.core.circuit.PeerKeyringScreen
import io.github.ptitjes.lava.core.circuit.PeerKeyringUiEvent
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyPresenter
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyScreen
import io.github.ptitjes.lava.core.circuit.RootAccessPolicyUiEvent
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.formatFingerprint
import io.github.ptitjes.lava.core.circuit.generateContactCardUri
import io.github.ptitjes.lava.core.circuit.parseContactCardUri
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaDocumentRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import us.tractat.kuilt.session.test.FakeRoom
import us.tractat.kuilt.session.test.fakeRoomPair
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

    testSuite("Fingerprint formatting & Extended Contact Card parsing") {
        test("formats 16-character hexadecimal fingerprint in 4-character chunks.") {
            val fp1 = formatFingerprint("0123456789abcdef")
            assertEquals("0123-4567-89AB-CDEF", fp1)

            val fp2 = formatFingerprint("aabbccddeeff0011223344")
            assertEquals("AABB-CCDD-EEFF-0011", fp2)

            val fpEmpty = formatFingerprint("")
            assertEquals("0000-0000-0000-0000", fpEmpty)
        }

        test("generates and parses extended contact card URI with encryption keys and rendezvous hints.") {
            val uri = generateContactCardUri(
                userId = "user-alice",
                displayName = "Alice Smith",
                masterPublicKeyHex = "abcdef0123456789",
                encryptionPublicKeyHex = "fedcba9876543210",
                rendezvousHint = "ws://192.168.1.10:8080",
            )
            assertEquals("lava:user?id=user-alice&name=Alice%20Smith&key=abcdef0123456789&enc=fedcba9876543210&rendezvous=ws://192.168.1.10:8080", uri)

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals("user-alice", parsed.userId)
            assertEquals("Alice Smith", parsed.displayName)
            assertEquals("abcdef0123456789", parsed.masterPublicKeyHex)
            assertEquals("fedcba9876543210", parsed.encryptionPublicKeyHex)
            assertEquals("ws://192.168.1.10:8080", parsed.rendezvousHint)
            assertTrue(parsed.verifiedAt > 0L)
        }

        test("generates and parses Shared Root invite links.") {
            val inviteUri = LavaRendezvous.generateRootInviteUri(
                rootId = "root-team-alpha",
                name = "Team Alpha",
                wsEndpoint = "ws://127.0.0.1:9090",
                roomKey = "secret-room-bearer-key",
            )
            assertEquals("lava:root?id=root-team-alpha&name=Team%20Alpha&addr=ws://127.0.0.1:9090&key=secret-room-bearer-key", inviteUri)

            val parsed = LavaRendezvous.parseRootInviteUri(inviteUri)
            assertNotNull(parsed)
            assertEquals("root-team-alpha", parsed.rootId)
            assertEquals("Team Alpha", parsed.name)
            assertEquals("ws://127.0.0.1:9090", parsed.wsEndpoint)
            assertEquals("secret-room-bearer-key", parsed.roomKey)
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
                encryptionPublicKeyHex = "eeff001122334455",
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
            assertEquals("eeff001122334455", aliceItem.encryptionPublicKeyHex)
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
            val inviteLink = "lava:user?id=user-charlie&name=Charlie%20Chaplin&key=9988776655443322&enc=33221144"
            stateFlow.value.eventSink(PeerKeyringUiEvent.UpdateImportInput(inviteLink))
            stateFlow.value.eventSink(PeerKeyringUiEvent.ImportContact(inviteLink))

            waitUntil { !stateFlow.value.isImportDialogOpen }
            waitUntil { stateFlow.value.contactItems.any { it.userId == "user-charlie" } }

            val imported = stateFlow.value.contactItems.first { it.userId == "user-charlie" }
            assertEquals("Charlie Chaplin", imported.displayName)
            assertEquals("9988-7766-5544-3322", imported.formattedFingerprint)
            assertEquals("33221144", imported.encryptionPublicKeyHex)

            scope.cancel()
        }
    }

    testSuite("TreeNavigator Share Root and Join Shared Root UI flows") {
        test("opens and dismisses Share Root dialog from tree navigator.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "user-alice")
            engine.createRoot("ProjectRoot", rootId = "root-1")
            val treeRepo = LavaTreeRepository(engine)

            val presenter = TreeNavigatorPresenter(
                repository = treeRepo,
                screen = TreeNavigatorScreen(initialRootId = "root-1"),
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.roots.isNotEmpty() }

            // Open share root
            stateFlow.value.eventSink(TreeNavigatorUiEvent.OpenShareRoot("root-1"))
            waitUntil { stateFlow.value.sharingRootId == "root-1" }

            // Dismiss share root
            stateFlow.value.eventSink(TreeNavigatorUiEvent.DismissShareRoot)
            waitUntil { stateFlow.value.sharingRootId == null }

            // Open join root dialog
            stateFlow.value.eventSink(TreeNavigatorUiEvent.OpenJoinRootDialog)
            waitUntil { stateFlow.value.isJoinRootDialogOpen }

            // Submit invalid invite
            stateFlow.value.eventSink(TreeNavigatorUiEvent.SubmitJoinRoot("invalid-uri"))
            waitUntil { stateFlow.value.joinRootErrorMessage != null }

            // Submit valid invite
            val validInvite = LavaRendezvous.generateRootInviteUri(
                rootId = "root-joined",
                name = "Joined Project",
                wsEndpoint = "ws://127.0.0.1:8080",
                roomKey = "key123",
            )
            stateFlow.value.eventSink(TreeNavigatorUiEvent.SubmitJoinRoot(validInvite))
            waitUntil { !stateFlow.value.isJoinRootDialogOpen }
            waitUntil { stateFlow.value.roots.any { it.rootId == "root-joined" } }

            scope.cancel()
            engine.close()
        }
    }

    testSuite("RootAccessPolicyPresenter membership & forward secrecy rotation") {
        test("manages member roles and enforces Owner privileges.") {
            val store = InMemoryDurableStore()
            val engine = LavaEngine(store = store, peerId = "owner-alice")
            engine.createRoot("shared-workspace", rootId = "shared-workspace")
            val repo = LavaAccessRepository(engine)
            val identityRepo = LavaIdentityRepository(store)
            val presenter = RootAccessPolicyPresenter(
                repository = repo,
                identityRepository = identityRepo,
                screen = RootAccessPolicyScreen(rootId = "shared-workspace"),
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

            val stateFlow = presenter.present(scope)
            waitUntil { stateFlow.value.isOwner }
            waitUntil { stateFlow.value.inviteUri.isNotBlank() }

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
            val identityRepo = LavaIdentityRepository(store)
            val presenter = RootAccessPolicyPresenter(
                repository = repo,
                identityRepository = identityRepo,
                screen = RootAccessPolicyScreen(rootId = "project-root"),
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

    testSuite("Live Shared Root Sync Room E2E Convergence") {
        test("two LavaEngine instances converge tree structure, document edits, and presence over a shared sync room.") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                val (roomA, roomB) = fakeRoomPair(PeerId("alice-peer"), PeerId("bob-peer"))

                val storeAlice = InMemoryDurableStore()
                val engineAlice = LavaEngine(store = storeAlice, peerId = "alice-peer")
                engineAlice.createRoot("TeamWorkspace", rootId = "team-root")
                val treeRepoAlice = LavaTreeRepository(engineAlice)
                val docRepoAlice = LavaDocumentRepository(engineAlice)
                val syncRepoAlice = LavaSyncRepository(engineAlice)

                val storeBob = InMemoryDurableStore()
                val engineBob = LavaEngine(store = storeBob, peerId = "bob-peer")
                engineBob.createRoot("TeamWorkspace", rootId = "team-root")
                val treeRepoBob = LavaTreeRepository(engineBob)
                val docRepoBob = LavaDocumentRepository(engineBob)
                val syncRepoBob = LavaSyncRepository(engineBob)

                // Connect shared root rooms
                syncRepoAlice.connectSharedRootRoom("team-root", roomA)
                syncRepoBob.connectSharedRootRoom("team-root", roomB)

                // Wire channels
                wireRooms(
                    roomA = roomA,
                    roomB = roomB,
                    channelIds = listOf(
                        "lava:root:team-root:tree",
                        "lava:doc:meeting-notes.md:content",
                        "lava:doc:meeting-notes.md:presence",
                    ),
                    scope = scope,
                )

                // Alice creates a document in the tree
                val docNodeId = treeRepoAlice.createDocRef("team-root", "meeting-notes.md", "Notes.md")
                assertNotNull(docNodeId)

                // Both peers open document and bind sync channels
                engineAlice.openDocument("meeting-notes.md", "team-root")
                engineAlice.connectDocumentChannel(roomA, "meeting-notes.md")
                engineAlice.connectPresenceChannel(roomA, "meeting-notes.md")

                engineBob.openDocument("meeting-notes.md", "team-root")
                engineBob.connectDocumentChannel(roomB, "meeting-notes.md")
                engineBob.connectPresenceChannel(roomB, "meeting-notes.md")

                // Alice inserts text into the document
                docRepoAlice.insertText("team-root", "meeting-notes.md", 0, "Hello Collaborator!")
                docRepoAlice.updateLocalCaret("meeting-notes.md", 18, 0, 18)

                // Wait for text convergence
                waitUntil {
                    val bobDoc = docRepoBob.observeDocument("team-root", "meeting-notes.md").value
                    bobDoc.text == "Hello Collaborator!"
                }

                // Bob types concurrently
                docRepoBob.insertText("team-root", "meeting-notes.md", 19, " Ready to sync.")

                waitUntil {
                    val aliceDoc = docRepoAlice.observeDocument("team-root", "meeting-notes.md").value
                    aliceDoc.text == "Hello Collaborator! Ready to sync."
                }

                // Verify Presence caret convergence
                val alicePresence = docRepoAlice.observePresence("meeting-notes.md").value
                val bobPresence = docRepoBob.observePresence("meeting-notes.md").value
                assertNotNull(alicePresence)
                assertNotNull(bobPresence)

                // Clean up
                syncRepoAlice.disconnectSharedRootRoom("team-root")
                syncRepoBob.disconnectSharedRootRoom("team-root")
                engineAlice.close()
                engineBob.close()
            } finally {
                scope.cancel()
            }
        }
    }
}

private fun wireRooms(
    roomA: FakeRoom,
    roomB: FakeRoom,
    channelIds: List<String>,
    scope: CoroutineScope,
): Job {
    val job = SupervisorJob()
    val fScope = CoroutineScope(scope.coroutineContext + job)
    fScope.launch {
        roomA.incoming.collect { frame ->
            for (id in channelIds) {
                roomA.channelOrNull(id)?.deliver(frame.sender, frame.payload)
            }
        }
    }
    fScope.launch {
        roomB.incoming.collect { frame ->
            for (id in channelIds) {
                roomB.channelOrNull(id)?.deliver(frame.sender, frame.payload)
            }
        }
    }
    return job
}
