package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.DocTypeIds
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.seconds

val SharedRootPolicyEpochRotationTest by testSuite {

    test("revoking collaborator increments key epoch, derives new roomKey, and excludes revoked peer from new sync room") {
        InMemoryMeshLoom.reset()
        val loomOwner = InMemoryMeshLoom(PeerId("peer-apollo-owner"))
        val loomAlice = InMemoryMeshLoom(PeerId("peer-apollo-alice"))
        val loomBob = InMemoryMeshLoom(PeerId("peer-apollo-bob"))

        val storeOwner = InMemoryDurableStore()
        val storeAlice = InMemoryDurableStore()
        val storeBob = InMemoryDurableStore()

        val wsOwner = createTestCoreGraph(store = storeOwner, peerId = "peer-apollo-owner", loom = loomOwner)
        val wsAlice = createTestCoreGraph(store = storeAlice, peerId = "peer-apollo-alice", loom = loomAlice)
        val wsBob = createTestCoreGraph(store = storeBob, peerId = "peer-apollo-bob", loom = loomBob)

        val idOwner = wsOwner.identityStore
        val idAlice = wsAlice.identityStore
        val idBob = wsBob.identityStore

        val identOwner = idOwner.getOrCreateIdentity()
        val identAlice = idAlice.getOrCreateIdentity()
        val identBob = idBob.getOrCreateIdentity()

        val treeOwner = wsOwner.treeStore
        val treeAlice = wsAlice.treeStore
        val treeBob = wsBob.treeStore

        val accessOwner = wsOwner.accessPolicyStore
        val accessAlice = wsAlice.accessPolicyStore
        val accessBob = wsBob.accessPolicyStore

        val syncOwner = wsOwner.syncCoordinator
        val syncAlice = wsAlice.syncCoordinator
        val syncBob = wsBob.syncCoordinator

        try {
            // 1. Owner creates root and shares it
            treeOwner.createRoot("Project Apollo", rootId = RootId("root-apollo"))
            val inviteUri = syncOwner.hostSharedRoot(RootId("root-apollo"))
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

            // 2. Alice and Bob join via invite URI
            syncAlice.joinSharedRoot(parsedInvite)
            syncBob.joinSharedRoot(parsedInvite)

            val treeFlowAlice = treeAlice.observeTree(RootId("root-apollo"))
            val treeFlowBob = treeBob.observeTree(RootId("root-apollo"))

            // 3. Owner grants Editor role to Alice and Bob in access policy
            accessOwner.grantAccess(RootId("root-apollo"), identAlice.userId, AccessRole.Editor)
            accessOwner.grantAccess(RootId("root-apollo"), identBob.userId, AccessRole.Editor)

            // Owner creates initial document
            treeOwner.createDocRef(RootId("root-apollo"), docId = DocId("doc-mission-1"), name = "MissionPlan.md")

            withClue("Alice sees MissionPlan.md") { until(10.seconds) { treeFlowAlice.value.any { it.name == "MissionPlan.md" } } }
            withClue("Bob sees MissionPlan.md") { until(10.seconds) { treeFlowBob.value.any { it.name == "MissionPlan.md" } } }

            // 4. Owner revokes Bob -> increments key epoch to 2 and rotates roomKey
            val ratchet = accessOwner.revokeAccess(RootId("root-apollo"), identBob.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertEquals(identBob.userId, ratchet.revokedUserId)

            val policyAfter = accessOwner.observePolicy(RootId("root-apollo")).value
            assertEquals(2L, policyAfter.epoch)

            // Alice and Owner rotate epoch to 2 using the ratcheted key
            val contentKeyEpoch2 = wsOwner.keyManagementService.getOrCreateRootContentKey(RootId("root-apollo"), 2L)
            val roomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey(RootId("root-apollo"), contentKeyEpoch2, 2L)
            syncOwner.rotateSharedRootEpoch(RootId("root-apollo"), roomKeyEpoch2)
            syncAlice.rotateSharedRootEpoch(RootId("root-apollo"), roomKeyEpoch2)

            withClue("Owner and Alice connected in epoch 2") {
                until(10.seconds) {
                    syncOwner.syncState.value.connectedPeerCount >= 1 &&
                        syncAlice.syncState.value.connectedPeerCount >= 1
                }
            }

            // 5. Owner creates new document in epoch 2; Alice receives it, while Bob is excluded
            treeOwner.createDocRef(RootId("root-apollo"), docId = DocId("doc-mission-2"), name = "SecretLaunchCodes.md")

            withClue("Alice receives SecretLaunchCodes.md in epoch 2") {
                until(10.seconds) {
                    treeFlowAlice.value.any { it.name == "SecretLaunchCodes.md" }
                }
            }

            // Bob does not receive SecretLaunchCodes.md because he is not in the new room
            assertFalse(treeFlowBob.value.any { it.name == "SecretLaunchCodes.md" })
        } finally {
            wsOwner.close()
            wsAlice.close()
            wsBob.close()
        }
    }
}
