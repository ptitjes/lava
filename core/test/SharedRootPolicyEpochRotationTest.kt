package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import us.tractat.kuilt.core.PeerId
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val SharedRootPolicyEpochRotationTest by testSuite {

    test("revoking collaborator increments key epoch, derives new roomKey, and excludes revoked peer from new sync room") {
        val loomOwner = InMemoryMeshLoom(PeerId("peer-owner"))
        val loomAlice = InMemoryMeshLoom(PeerId("peer-alice"))
        val loomBob = InMemoryMeshLoom(PeerId("peer-bob"))

        val storeOwner = InMemoryDurableStore()
        val storeAlice = InMemoryDurableStore()
        val storeBob = InMemoryDurableStore()

        val wsOwner = TestLavaWorkspace(store = storeOwner, peerId = "peer-owner", loom = loomOwner)
        val wsAlice = TestLavaWorkspace(store = storeAlice, peerId = "peer-alice", loom = loomAlice)
        val wsBob = TestLavaWorkspace(store = storeBob, peerId = "peer-bob", loom = loomBob)

        val repoOwner = wsOwner.identityRepository
        val repoAlice = wsAlice.identityRepository
        val repoBob = wsBob.identityRepository

        val identOwner = repoOwner.getOrCreateIdentity()
        val identAlice = repoAlice.getOrCreateIdentity()
        val identBob = repoBob.getOrCreateIdentity()

        val treeOwner = wsOwner.treeRepository
        val treeAlice = wsAlice.treeRepository
        val treeBob = wsBob.treeRepository

        val accessOwner = wsOwner.accessRepository
        val accessAlice = wsAlice.accessRepository
        val accessBob = wsBob.accessRepository

        val syncOwner = wsOwner.syncRepository
        val syncAlice = wsAlice.syncRepository
        val syncBob = wsBob.syncRepository

        try {
            // 1. Owner creates root and shares it
            treeOwner.createRoot("Project Apollo", rootId = "root-apollo")
            val inviteUri = syncOwner.hostSharedRoot("root-apollo")
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

            // 2. Alice and Bob join via invite URI
            syncAlice.joinSharedRoot(parsedInvite)
            syncBob.joinSharedRoot(parsedInvite)

            val treeFlowAlice = treeAlice.observeTree("root-apollo")
            val treeFlowBob = treeBob.observeTree("root-apollo")

            // 3. Owner grants Editor role to Alice and Bob in access policy
            accessOwner.grantAccess("root-apollo", identAlice.userId, AccessRole.Editor)
            accessOwner.grantAccess("root-apollo", identBob.userId, AccessRole.Editor)

            // Owner creates initial document
            treeOwner.createDocRef("root-apollo", docId = "doc-mission-1", name = "MissionPlan.md")

            withClue("Alice sees MissionPlan.md") { until(10.seconds) { treeFlowAlice.value.any { it.name == "MissionPlan.md" } } }
            withClue("Bob sees MissionPlan.md") { until(10.seconds) { treeFlowBob.value.any { it.name == "MissionPlan.md" } } }

            // 4. Owner revokes Bob -> increments key epoch to 2 and rotates roomKey
            val ratchet = accessOwner.revokeAccess("root-apollo", identBob.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertEquals(identBob.userId, ratchet.revokedUserId)

            val policyAfter = accessOwner.observePolicy("root-apollo").value
            assertEquals(2L, policyAfter.epoch)

            // Alice rotates epoch to 2 using the ratcheted key
            val contentKeyEpoch2 = accessOwner.getOrCreateRootContentKey("root-apollo")
            val roomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey("root-apollo", contentKeyEpoch2, 2L)
            syncAlice.rotateSharedRootEpoch("root-apollo", roomKeyEpoch2)

            withClue("Owner and Alice connected in epoch 2") {
                until(10.seconds) {
                    syncOwner.syncState.value.connectedPeerCount >= 1 &&
                        syncAlice.syncState.value.connectedPeerCount >= 1
                }
            }

            // 5. Owner creates new document in epoch 2; Alice receives it, while Bob is excluded
            treeOwner.createDocRef("root-apollo", docId = "doc-mission-2", name = "SecretLaunchCodes.md")

            withClue("Alice receives SecretLaunchCodes.md in epoch 2") {
                until(10.seconds) {
                    treeFlowAlice.value.any { it.name == "SecretLaunchCodes.md" }
                }
            }

            // Bob must not see SecretLaunchCodes.md
            assertFalse(treeFlowBob.value.any { it.name == "SecretLaunchCodes.md" })
        } finally {
            syncBob.disconnectSharedRootRoom("root-apollo")
            syncAlice.disconnectSharedRootRoom("root-apollo")
            syncOwner.disconnectSharedRootRoom("root-apollo")
            wsBob.close()
            wsAlice.close()
            wsOwner.close()
        }
    }
}
