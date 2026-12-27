package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.di.createTestCoreGraph
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.DevicePairingState
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.store.InMemoryDurableStore

val SharedRootPolicyEpochRotationTest by testSuite {

    test("strict PersonaId admission, zero-deadlock paired device join, uninvited rejection, and whole-persona revocation epoch rotation") {
        InMemoryMeshLoom.reset()
        val loomOwner = InMemoryMeshLoom(PeerId("peer-apollo-owner"))
        val loomAlice = InMemoryMeshLoom(PeerId("peer-apollo-alice"))
        val loomAlice2 = InMemoryMeshLoom(PeerId("peer-apollo-alice-2"))
        val loomBob = InMemoryMeshLoom(PeerId("peer-apollo-bob"))
        val loomEve = InMemoryMeshLoom(PeerId("peer-apollo-eve"))

        val wsOwner = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-apollo-owner", loom = loomOwner)
        val wsAlice = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-apollo-alice", loom = loomAlice)
        val wsAlice2 = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-apollo-alice-2", loom = loomAlice2)
        val wsBob = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-apollo-bob", loom = loomBob)
        val wsEve = createTestCoreGraph(store = InMemoryDurableStore(), peerId = "peer-apollo-eve", loom = loomEve)

        val identOwner = wsOwner.identityStore.getOrCreateIdentity()
        val identAlice = wsAlice.identityStore.getOrCreateIdentity()
        val identBob = wsBob.identityStore.getOrCreateIdentity()
        val identEve = wsEve.identityStore.getOrCreateIdentity()

        val rootId = RootId("root-apollo")
        val channelId = NetworkRoomManager.rootChannelId(rootId)

        val treeOwner = wsOwner.treeStore
        val treeAlice = wsAlice.treeStore
        val treeAlice2 = wsAlice2.treeStore
        val treeBob = wsBob.treeStore
        val treeEve = wsEve.treeStore

        val accessOwner = wsOwner.accessPolicyStore
        val syncOwner = wsOwner.syncCoordinator
        val syncAlice = wsAlice.syncCoordinator
        val syncAlice2 = wsAlice2.syncCoordinator
        val syncBob = wsBob.syncCoordinator
        val syncEve = wsEve.syncCoordinator

        try {
            // Pair Alice's second device (enrolling host) under Alice's primary Persona (authorizing joiner)
            val pairingPayload = wsAlice2.devicePairingCoordinator.generatePairingPayload()
            val pairHost = wsAlice2.devicePairingCoordinator.startPairingHostSession(pairingPayload)
            val pairJoiner = wsAlice.devicePairingCoordinator.createPairingJoinerSession(pairingPayload)
            until(10.seconds) {
                pairJoiner.state.value is DevicePairingState.WaitingForConfirmation ||
                    pairJoiner.state.value is DevicePairingState.Completed
            }
            if (pairJoiner.state.value is DevicePairingState.WaitingForConfirmation) {
                pairJoiner.confirmDelegation("Alice Laptop")
            }
            until(10.seconds) {
                pairHost.state.value is DevicePairingState.Completed &&
                    pairJoiner.state.value is DevicePairingState.Completed
            }
            pairHost.close()
            pairJoiner.close()

            // 1. Owner creates root, authorizes Owner + Alice + Bob in RootAccessPolicy, then shares it
            treeOwner.createRoot("Project Apollo", rootId = rootId)
            accessOwner.grantAccess(rootId, identOwner.userId, AccessRole.Owner)
            accessOwner.grantAccess(rootId, identAlice.userId, AccessRole.Editor)
            accessOwner.grantAccess(rootId, identBob.userId, AccessRole.Editor)

            val inviteUri = syncOwner.hostSharedRoot(rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))

            // 2. Alice (Device 1 & newly paired Device 2), Bob, and uninvited Eve attempt to join via invite URI
            syncAlice.joinSharedRoot(parsedInvite)
            syncAlice2.joinSharedRoot(parsedInvite)
            syncBob.joinSharedRoot(parsedInvite)
            val eveJoinJob = launch { syncEve.joinSharedRoot(parsedInvite) }

            val treeFlowAlice = treeAlice.observeTree(rootId)
            val treeFlowAlice2 = treeAlice2.observeTree(rootId)
            val treeFlowBob = treeBob.observeTree(rootId)
            val treeFlowEve = treeEve.observeTree(rootId)

            // Owner creates initial document
            treeOwner.createDocRef(rootId, docId = DocId("doc-mission-1"), name = "MissionPlan.md")

            withClue("Alice Device 1 sees MissionPlan.md") {
                until(15.seconds) { treeFlowAlice.value.any { it.name == "MissionPlan.md" } }
            }
            withClue("Alice newly paired Device 2 sees MissionPlan.md with zero deadlock") {
                until(15.seconds) { treeFlowAlice2.value.any { it.name == "MissionPlan.md" } }
            }
            withClue("Bob sees MissionPlan.md") {
                until(15.seconds) { treeFlowBob.value.any { it.name == "MissionPlan.md" } }
            }

            // Verify Member.persona attribution on Owner's room roster and Eve's exclusion
            val alicePersonaId = PersonaId.parse(identAlice.userId)
            val bobPersonaId = checkNotNull(PersonaId.parse(identBob.userId))
            val evePersonaId = PersonaId.parse(identEve.userId)
            val ownerRoster = wsOwner.networkRoomManager.activeRooms.value[channelId]?.roster?.value.orEmpty()
            assertTrue(ownerRoster.count { it.persona == alicePersonaId } >= 1)
            assertTrue(ownerRoster.any { it.persona == bobPersonaId })
            assertFalse(ownerRoster.any { it.persona == evePersonaId })

            // Even after waiting briefly, uninvited Eve holding the invite URI is rejected and never receives MissionPlan.md
            delay(100)
            assertFalse(treeFlowEve.value.any { it.name == "MissionPlan.md" })
            eveJoinJob.cancel()

            // 3. Owner revokes Bob -> whole-persona revocation + key epoch increment to 2 + roomKey rotation
            val ratchet = accessOwner.revokeAccess(rootId, identBob.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertEquals(identBob.userId, ratchet.revokedUserId)
            assertNotNull(wsOwner.revocationList.notBefore(GrantSubject.Persona(bobPersonaId)))

            val policyAfter = accessOwner.observePolicy(rootId).value
            assertEquals(2L, policyAfter.epoch)

            // Alice (both devices) and Owner rotate epoch to 2 using the ratcheted key
            val contentKeyEpoch2 = wsOwner.keyManagementService.getOrCreateRootContentKey(rootId, 2L)
            val roomKeyEpoch2 = LavaRendezvous.deriveSharedRootRoomKey(rootId, contentKeyEpoch2, 2L)
            syncOwner.rotateSharedRootEpoch(rootId, roomKeyEpoch2)
            syncAlice.rotateSharedRootEpoch(rootId, roomKeyEpoch2)
            syncAlice2.rotateSharedRootEpoch(rootId, roomKeyEpoch2)

            withClue("Owner and Alice connected in epoch 2") {
                until(15.seconds) {
                    syncOwner.syncState.value.connectedPeerCount >= 1 &&
                        syncAlice.syncState.value.connectedPeerCount >= 1
                }
            }

            // 4. Owner creates new document in epoch 2; Alice receives it, while Bob is excluded
            treeOwner.createDocRef(rootId, docId = DocId("doc-mission-2"), name = "SecretLaunchCodes.md")

            withClue("Alice receives SecretLaunchCodes.md in epoch 2") {
                until(15.seconds) {
                    treeFlowAlice.value.any { it.name == "SecretLaunchCodes.md" }
                }
            }
            withClue("Alice Device 2 receives SecretLaunchCodes.md in epoch 2") {
                until(15.seconds) {
                    treeFlowAlice2.value.any { it.name == "SecretLaunchCodes.md" }
                }
            }

            // Bob does not receive SecretLaunchCodes.md because he is revoked & excluded
            assertFalse(treeFlowBob.value.any { it.name == "SecretLaunchCodes.md" })
        } finally {
            wsOwner.close()
            wsAlice.close()
            wsAlice2.close()
            wsBob.close()
            wsEve.close()
        }
    }
}
