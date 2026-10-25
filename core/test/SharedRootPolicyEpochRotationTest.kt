package io.github.ptitjes.lava.core

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaSyncRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaTag
import io.github.ptitjes.lava.core.net.RootInviteState
import de.infix.testBalloon.framework.core.testSuite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.ext.access.AccessRole
import us.tractat.kuilt.ext.tree.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val SharedRootPolicyEpochRotationTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, message: String = "Condition was not met", condition: suspend () -> Boolean) {
        val start = kotlin.time.Clock.System.now().toEpochMilliseconds()
        while ((kotlin.time.Clock.System.now().toEpochMilliseconds() - start) < timeoutMs) {
            if (condition()) return
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                delay(25)
            }
        }
        assertTrue(condition(), "$message within ${timeoutMs}ms")
    }

    test("revoking collaborator increments key epoch, derives new roomKey, and excludes revoked peer from new sync room") {
        val loomOwner = InMemoryMeshLoom(PeerId("peer-owner"))
        val loomAlice = InMemoryMeshLoom(PeerId("peer-alice"))
        val loomBob = InMemoryMeshLoom(PeerId("peer-bob"))

        val storeOwner = InMemoryDurableStore()
        val storeAlice = InMemoryDurableStore()
        val storeBob = InMemoryDurableStore()

        val engineOwner = LavaEngine(store = storeOwner, peerId = "peer-owner")
        val engineAlice = LavaEngine(store = storeAlice, peerId = "peer-alice")
        val engineBob = LavaEngine(store = storeBob, peerId = "peer-bob")

        val repoOwner = LavaIdentityRepository(engineOwner)
        val repoAlice = LavaIdentityRepository(engineAlice)
        val repoBob = LavaIdentityRepository(engineBob)

        val identOwner = repoOwner.getOrCreateIdentity()
        val identAlice = repoAlice.getOrCreateIdentity()
        val identBob = repoBob.getOrCreateIdentity()

        val treeOwner = LavaTreeRepository(engineOwner)
        val treeAlice = LavaTreeRepository(engineAlice)
        val treeBob = LavaTreeRepository(engineBob)

        val accessOwner = LavaAccessRepository(engineOwner)
        val accessAlice = LavaAccessRepository(engineAlice)
        val accessBob = LavaAccessRepository(engineBob)

        val syncOwner = LavaSyncRepository(engine = engineOwner, loom = loomOwner, accessRepository = accessOwner, treeRepository = treeOwner, identityRepository = repoOwner)
        val syncAlice = LavaSyncRepository(engine = engineAlice, loom = loomAlice, accessRepository = accessAlice, treeRepository = treeAlice, identityRepository = repoAlice)
        val syncBob = LavaSyncRepository(engine = engineBob, loom = loomBob, accessRepository = accessBob, treeRepository = treeBob, identityRepository = repoBob)

        try {
            // 1. Owner creates root and shares it
            val root = treeOwner.createRoot("Project Apollo", rootId = "root-apollo")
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

            waitUntil(message = "Alice sees MissionPlan.md") { treeFlowAlice.value.any { it.name == "MissionPlan.md" } }
            waitUntil(message = "Bob sees MissionPlan.md") { treeFlowBob.value.any { it.name == "MissionPlan.md" } }

            // 4. Owner revokes Bob -> increments key epoch to 2 and rotates roomKey
            val ratchet = accessOwner.revokeAccess("root-apollo", identBob.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertEquals(identBob.userId, ratchet.revokedUserId)

            val policyAfter = engineOwner.openRoot("root-apollo")?.accessPolicy
            assertNotNull(policyAfter)
            assertEquals(2L, policyAfter.activeEpoch)

            // Alice rotates epoch to 2 using the ratcheted key
            val contentKeyEpoch2 = engineOwner.getOrCreateRootContentKey("root-apollo")
            val roomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey("root-apollo", contentKeyEpoch2, 2L)
            syncAlice.rotateSharedRootEpoch("root-apollo", roomKeyEpoch2)

            waitUntil(message = "Owner and Alice connected in epoch 2") {
                syncOwner.syncState.value.connectedPeerCount >= 1 &&
                    syncAlice.syncState.value.connectedPeerCount >= 1
            }

            // 5. Owner creates new document in epoch 2; Alice receives it, while Bob is excluded
            treeOwner.createDocRef("root-apollo", docId = "doc-mission-2", name = "SecretLaunchCodes.md")

            waitUntil(message = "Alice receives SecretLaunchCodes.md in epoch 2") {
                treeFlowAlice.value.any { it.name == "SecretLaunchCodes.md" }
            }

            // Bob must not see SecretLaunchCodes.md
            assertFalse(treeFlowBob.value.any { it.name == "SecretLaunchCodes.md" })
        } finally {
            syncBob.disconnectSharedRootRoom("root-apollo")
            syncAlice.disconnectSharedRootRoom("root-apollo")
            syncOwner.disconnectSharedRootRoom("root-apollo")
            engineBob.close()
            engineAlice.close()
            engineOwner.close()
        }
    }
}
