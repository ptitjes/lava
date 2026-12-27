package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.text.TextRope
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PublishedRevocations
import us.tractat.kuilt.store.InMemoryDurableStore

val AgentDelegationSyncTest by testSuite {

    test(
        "root-scoped agent delegations: key unsealing, :read vs :edit enforcement, personal/root isolation, and revocation ratchet",
    ) {
        InMemoryMeshLoom.reset()
        val loomOwner = InMemoryMeshLoom(PeerId("peer-del-owner"))
        val loomAlice = InMemoryMeshLoom(PeerId("peer-del-alice"))
        val loomReadAgent = InMemoryMeshLoom(PeerId("peer-del-read-agent"))
        val loomEditAgent = InMemoryMeshLoom(PeerId("peer-del-edit-agent"))

        val wsOwner =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-del-owner",
                loom = loomOwner,
            )
        val wsAlice =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-del-alice",
                loom = loomAlice,
            )
        val wsReadAgent =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-del-read-agent",
                loom = loomReadAgent,
            )
        val wsEditAgent =
            createTestCoreGraph(
                store = InMemoryDurableStore(),
                peerId = "peer-del-edit-agent",
                loom = loomEditAgent,
            )

        try {
            val identOwner = wsOwner.identityStore.getOrCreateIdentity()
            val identAlice = wsAlice.identityStore.getOrCreateIdentity()
            val identReadAgent = wsReadAgent.identityStore.getOrCreateIdentity()
            val identEditAgent = wsEditAgent.identityStore.getOrCreateIdentity()

            // Register contacts on Owner so offline EncryptedKeyBoxes are sealed
            suspend fun contactCardFor(graph: io.github.ptitjes.lava.core.di.TestSyncGraph, name: String): ContactCard {
                val persona = checkNotNull(graph.identityStore.getActivePersona())
                val bundle = checkNotNull(graph.identityStore.getInceptionBundle())
                val announcement = checkNotNull(graph.identityStore.getDeviceSealAnnouncement())
                return ContactCard.of(
                    personaId = persona.id,
                    inception = bundle.toInception(),
                    displayName = name,
                    activeDeviceSealAnnouncements = listOf(announcement),
                )
            }

            wsOwner.contactStore.addContact(contactCardFor(wsAlice, "Alice"))
            wsOwner.contactStore.addContact(contactCardFor(wsReadAgent, "ReadBot"))
            wsOwner.contactStore.addContact(contactCardFor(wsEditAgent, "EditBot"))

            val root1 = RootId("root-shared-1")
            val root2 = RootId("root-shared-2")
            val personalRoot = RootId("root-personal-owner")
            val docId1 = DocId("doc-shared-1")
            val personalDocId = DocId("doc-personal-owner")

            // Owner sets up personal vault + root2 + root1
            wsOwner.treeStore.createRoot("Personal Vault", rootId = personalRoot)
            wsOwner.treeStore.createDocRef(personalRoot, docId = personalDocId, name = "PrivateDiary.md")
            wsOwner.documentStore.insertText(personalDocId, 0, "Top Secret Personal")

            wsOwner.treeStore.createRoot("Other Project", rootId = root2)
            wsOwner.accessPolicyStore.grantAccess(root2, identOwner.userId, AccessRole.Owner)
            val invite2Uri = wsOwner.syncCoordinator.hostSharedRoot(root2)
            val parsedInvite2 = requireNotNull(LavaRendezvous.parseRootInviteUri(invite2Uri))

            wsOwner.treeStore.createRoot("Shared Project", rootId = root1)
            wsOwner.accessPolicyStore.grantAccess(root1, identOwner.userId, AccessRole.Owner)
            wsOwner.accessPolicyStore.grantAccess(root1, identAlice.userId, AccessRole.Editor)
            wsOwner.accessPolicyStore.issueAgentDelegation(
                rootId = root1,
                agentPersonaId = identReadAgent.userId,
                scopeLevel = DelegatedScopeLevel.READ,
            )
            wsOwner.accessPolicyStore.issueAgentDelegation(
                rootId = root1,
                agentPersonaId = identEditAgent.userId,
                scopeLevel = DelegatedScopeLevel.EDIT,
            )

            wsOwner.treeStore.createDocRef(root1, docId = docId1, name = "Spec.md")
            val leaseOwner = wsOwner.documentStore.acquireLease(docId1)
            wsOwner.documentStore.insertText(docId1, 0, "Initial")

            val invite1Uri = wsOwner.syncCoordinator.hostSharedRoot(root1)
            val parsedInvite1 = requireNotNull(LavaRendezvous.parseRootInviteUri(invite1Uri))

            // Alice, ReadAgent, and EditAgent join root1
            wsAlice.syncCoordinator.joinSharedRoot(parsedInvite1)
            wsReadAgent.syncCoordinator.joinSharedRoot(parsedInvite1)
            wsEditAgent.syncCoordinator.joinSharedRoot(parsedInvite1)

            // Wait for everyone to see Spec.md and unseal Root Content Key for epoch 1
            withClue("Alice, ReadAgent, and EditAgent see Spec.md and unseal epoch 1 key") {
                until(20.seconds) {
                    wsAlice.treeStore.observeTree(root1).value.any { it.name == "Spec.md" } &&
                        wsReadAgent.treeStore.observeTree(root1).value.any { it.name == "Spec.md" } &&
                        wsEditAgent.treeStore.observeTree(root1).value.any { it.name == "Spec.md" } &&
                        wsReadAgent.keyManagementService.getRootContentKey(root1, 1L) != null &&
                        wsEditAgent.keyManagementService.getRootContentKey(root1, 1L) != null
                }
            }

            val leaseAlice = wsAlice.documentStore.acquireLease(docId1)
            val leaseRead = wsReadAgent.documentStore.acquireLease(docId1)
            val leaseEdit = wsEditAgent.documentStore.acquireLease(docId1)

            withClue("Agents read initial document content") {
                until(15.seconds) {
                    (leaseRead.document.currentView as TextRope<*>).text() == "Initial" &&
                        (leaseEdit.document.currentView as TextRope<*>).text() == "Initial" &&
                        (leaseAlice.document.currentView as TextRope<*>).text() == "Initial"
                }
            }

            // :read agent attempts unauthorized tree & doc edits -> Owner & Alice MUST drop them
            wsReadAgent.treeStore.createDocRef(
                root1,
                docId = DocId("doc-rogue-read"),
                name = "RogueRead.md",
            )
            wsReadAgent.documentStore.insertText(docId1, 7, " [UNAUTHORIZED]")

            // :edit agent performs authorized edit -> Owner & Alice MUST converge on it
            wsEditAgent.documentStore.insertText(docId1, 7, " + AgentEdit")

            withClue("Owner and Alice converge on :edit agent's edit without :read agent's edit") {
                until(15.seconds) {
                    (leaseOwner.document.currentView as TextRope<*>).text() == "Initial + AgentEdit" &&
                        (leaseAlice.document.currentView as TextRope<*>).text() ==
                            "Initial + AgentEdit"
                }
            }
            delay(250)
            assertEquals("Initial + AgentEdit", (leaseOwner.document.currentView as TextRope<*>).text())
            assertEquals("Initial + AgentEdit", (leaseAlice.document.currentView as TextRope<*>).text())
            assertFalse(wsOwner.treeStore.observeTree(root1).value.any { it.name == "RogueRead.md" })
            assertFalse(wsAlice.treeStore.observeTree(root1).value.any { it.name == "RogueRead.md" })

            // Scope isolation: EditAgent cannot join root2 or Owner's Personal Vault
            val wrongRootJoin = launch { wsEditAgent.syncCoordinator.joinSharedRoot(parsedInvite2) }
            val personalSyncSecret = wsOwner.identityStore.getPersonalSyncSecret()
            val ownerPersonaId = checkNotNull(PersonaId.parse(identOwner.userId))
            val personalRoomKey =
                LavaRendezvous.derivePersonalRoomKey(ownerPersonaId, personalSyncSecret)
            val personalChannelId = NetworkRoomManager.userChannelId(identOwner.userId)
            val personalJoin = launch {
                wsEditAgent.networkRoomManager.openUserRoom(identOwner.userId, personalRoomKey)
            }
            delay(300)
            val ownerPersonalRoster =
                wsOwner.networkRoomManager.activeRooms.value[personalChannelId]?.roster?.value.orEmpty()
            val editAgentPersonaId = checkNotNull(PersonaId.parse(identEditAgent.userId))
            assertFalse(ownerPersonalRoster.any { it.persona == editAgentPersonaId })
            val root2ChannelId = NetworkRoomManager.rootChannelId(root2)
            val root2Roster =
                wsOwner.networkRoomManager.activeRooms.value[root2ChannelId]?.roster?.value.orEmpty()
            assertFalse(root2Roster.any { it.persona == editAgentPersonaId })
            assertFalse(wsEditAgent.treeStore.observeTree(root2).value.any())
            assertFalse(wsEditAgent.treeStore.observeTree(personalRoot).value.any())
            wrongRootJoin.cancel()
            personalJoin.cancel()
            wsEditAgent.networkRoomManager.closeRoom(personalChannelId)
            wsEditAgent.networkRoomManager.closeRoom(root2ChannelId)

            // Revoke EditAgent -> PublishedRevocations + Key Epoch 2 rotation
            val ratchet = wsOwner.accessPolicyStore.revokeAgentDelegation(root1, identEditAgent.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertNotNull(wsOwner.revocationList.notBefore(GrantSubject.Persona(editAgentPersonaId)))

            val postRevokePolicy = checkNotNull(wsOwner.accessPolicyStore.getAccessPolicy(root1))
            val pubHex = postRevokePolicy.publishedRevocations[identOwner.userId]
            assertNotNull(pubHex)
            val pub = PublishedRevocations.decode(pubHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            assertNotNull(pub)
            assertTrue(pub.cutoffs.containsKey(editAgentPersonaId))

            val editAnnouncement = checkNotNull(wsEditAgent.identityStore.getDeviceSealAnnouncement())
            assertNull(postRevokePolicy.getKeyBox(editAnnouncement.payload.deviceDidKey))

            // Alice and ReadAgent unseal epoch 2 and Owner + Alice + ReadAgent rotate to epoch 2
            val contentKeyEpoch2 = checkNotNull(wsOwner.keyManagementService.getRootContentKey(root1, 2L))
            withClue("Alice and ReadAgent receive epoch 2 policy and unseal epoch 2 key") {
                until(15.seconds) {
                    wsAlice.keyManagementService.getRootContentKey(root1, 2L)?.contentEquals(contentKeyEpoch2) == true &&
                        wsReadAgent.keyManagementService.getRootContentKey(root1, 2L)?.contentEquals(contentKeyEpoch2) == true
                }
            }
            val editAgentKey = wsEditAgent.keyManagementService.getRootContentKey(root1, 2L)
            assertFalse(editAgentKey != null && editAgentKey.contentEquals(contentKeyEpoch2))
            val roomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey(root1, contentKeyEpoch2, 2L)
            wsOwner.syncCoordinator.rotateSharedRootEpoch(root1, roomKeyEpoch2)
            wsAlice.syncCoordinator.rotateSharedRootEpoch(root1, roomKeyEpoch2)
            wsReadAgent.syncCoordinator.rotateSharedRootEpoch(root1, roomKeyEpoch2)

            withClue("Owner and Alice reconnect in epoch 2") {
                until(15.seconds) {
                    wsOwner.syncCoordinator.syncState.value.connectedPeerCount >= 1 &&
                        wsAlice.syncCoordinator.syncState.value.connectedPeerCount >= 1
                }
            }

            // Even if EditAgent attempts to re-enter epoch 2 room with the epoch 2 roomKey, admission rejects it
            val reentryJob = launch {
                wsEditAgent.syncCoordinator.rotateSharedRootEpoch(root1, roomKeyEpoch2)
            }
            wsOwner.treeStore.createDocRef(
                root1,
                docId = DocId("doc-epoch-2"),
                name = "Epoch2Secret.md",
            )

            withClue("Alice and ReadAgent receive Epoch2Secret.md in epoch 2") {
                until(15.seconds) {
                    wsAlice.treeStore.observeTree(root1).value.any { it.name == "Epoch2Secret.md" } &&
                        wsReadAgent.treeStore.observeTree(root1).value.any { it.name == "Epoch2Secret.md" }
                }
            }
            delay(200)
            assertFalse(
                wsEditAgent.treeStore.observeTree(root1).value.any { it.name == "Epoch2Secret.md" },
            )
            reentryJob.cancel()

            leaseOwner.release()
            leaseAlice.release()
            leaseRead.release()
            leaseEdit.release()
        } finally {
            wsOwner.close()
            wsAlice.close()
            wsReadAgent.close()
            wsEditAgent.close()
        }
    }
}
