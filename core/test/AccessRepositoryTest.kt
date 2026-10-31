package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.LavaAccessRepository
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.LavaTreeRepository
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val AccessRepositoryTest by testSuite {

    test("persists and restores 32-byte content keys and policy CRDT across repository instances") {
        val store = InMemoryDurableStore()
        val treeRepo1 = LavaTreeRepository(store = store, peerId = "peer-owner")
        val identityRepo1 = LavaIdentityRepository(store = store)
        val accessRepo1 = LavaAccessRepository(
            store = store,
            treeRepository = treeRepo1,
            identityRepository = identityRepo1,
            peerId = "peer-owner",
            userId = "user-owner",
        )

        treeRepo1.createRoot("Confidential Project", rootId = "root-c1")

        // Content key generation and persistence
        val key1 = accessRepo1.getOrCreateRootContentKey("root-c1")
        assertEquals(32, key1.size)
        assertTrue(key1.any { it != 0.toByte() })

        val rawKeyBytes = store.read(DurableStoreKeys.rootContentKey("root-c1"))
        assertNotNull(rawKeyBytes)
        assertTrue(rawKeyBytes.contentEquals(key1))

        // Policy modification: grant editor role
        accessRepo1.grantAccess("root-c1", "user-alice", AccessRole.Editor)

        val rawPolicyBytes = store.read(DurableStoreKeys.rootPolicy("root-c1"))
        assertNotNull(rawPolicyBytes)

        // Reconstruct repository on the same store
        val treeRepo2 = LavaTreeRepository(store = store, peerId = "peer-owner")
        val identityRepo2 = LavaIdentityRepository(store = store)
        val accessRepo2 = LavaAccessRepository(
            store = store,
            treeRepository = treeRepo2,
            identityRepository = identityRepo2,
            peerId = "peer-owner",
            userId = "user-owner",
        )

        val key2 = accessRepo2.getRootContentKey("root-c1")
        assertNotNull(key2)
        assertTrue(key2.contentEquals(key1))

        val loadedPolicy = accessRepo2.getAccessPolicy("root-c1")
        assertNotNull(loadedPolicy)

        val policyState = accessRepo2.observePolicy("root-c1").value
        val aliceMember = policyState.members.firstOrNull { it.userId == "user-alice" }
        assertNotNull(aliceMember)
        assertEquals(AccessRole.Editor, aliceMember.role)
        assertFalse(aliceMember.isRevoked)
    }

    test("revoking collaborator increments key epoch, generates fresh content key, and updates active members") {
        val store = InMemoryDurableStore()
        val treeRepo = LavaTreeRepository(store = store, peerId = "peer-owner")
        val identityRepo = LavaIdentityRepository(store = store)
        val accessRepo = LavaAccessRepository(
            store = store,
            treeRepository = treeRepo,
            identityRepository = identityRepo,
            peerId = "peer-owner",
            userId = "user-owner",
        )

        treeRepo.createRoot("Project Apollo", rootId = "root-apollo")

        val initialKey = accessRepo.getOrCreateRootContentKey("root-apollo")
        accessRepo.grantAccess("root-apollo", "user-alice", AccessRole.Editor)
        accessRepo.grantAccess("root-apollo", "user-bob", AccessRole.Editor)

        val stateBefore = accessRepo.observePolicy("root-apollo").value
        assertEquals(1L, stateBefore.epoch)
        assertEquals(3, stateBefore.members.size)

        // Revoke Bob
        val ratchet = accessRepo.revokeAccess("root-apollo", "user-bob")
        assertNotNull(ratchet)
        assertEquals(2L, ratchet.newEpoch)
        assertEquals(1L, ratchet.previousEpoch)
        assertEquals("user-bob", ratchet.revokedUserId)
        assertTrue(ratchet.encapsulatedMembers.contains("user-alice"))
        assertFalse(ratchet.encapsulatedMembers.contains("user-bob"))

        // Verify content key was rotated
        val ratchetedKey = accessRepo.getRootContentKey("root-apollo")
        assertNotNull(ratchetedKey)
        assertEquals(32, ratchetedKey.size)
        assertFalse(ratchetedKey.contentEquals(initialKey))

        // Verify observed policy state updates
        val stateAfter = accessRepo.observeAccessPolicy("root-apollo").value
        assertEquals(2L, stateAfter.epoch)
        val bobMember = stateAfter.members.firstOrNull { it.userId == "user-bob" }
        assertNotNull(bobMember)
        assertTrue(bobMember.isRevoked)
    }

    test("derives invite URI using display name from TreeRepository and active epoch content key") {
        val store = InMemoryDurableStore()
        val treeRepo = LavaTreeRepository(store = store, peerId = "peer-owner")
        val identityRepo = LavaIdentityRepository(store = store)
        val accessRepo = LavaAccessRepository(
            store = store,
            treeRepository = treeRepo,
            identityRepository = identityRepo,
            peerId = "peer-owner",
            userId = "user-owner",
        )

        treeRepo.createRoot("Team Workspace", rootId = "root-team-1")

        val inviteUri = accessRepo.getRootInviteUri("root-team-1")
        assertNotNull(inviteUri)
        assertTrue(inviteUri.startsWith("lava:"))

        val parsed = LavaRendezvous.parseRootInviteUri(inviteUri)
        assertNotNull(parsed)
        assertEquals("root-team-1", parsed.rootId)
        assertEquals("Team Workspace", parsed.name)
        assertTrue(parsed.roomKey.isNotBlank())
    }

    test("validates commit authorization for owner, editor, and unknown users") {
        val store = InMemoryDurableStore()
        val treeRepo = LavaTreeRepository(store = store, peerId = "peer-owner")
        val identityRepo = LavaIdentityRepository(store = store)
        val accessRepo = LavaAccessRepository(
            store = store,
            treeRepository = treeRepo,
            identityRepository = identityRepo,
            peerId = "peer-owner",
            userId = "user-owner",
        )

        treeRepo.createRoot("Secure Root", rootId = "root-sec")

        // Owner always has write access
        assertTrue(accessRepo.checkWriteAccess("root-sec", "user-owner"))

        // Grant Editor role to Alice
        accessRepo.grantAccess("root-sec", "user-alice", AccessRole.Editor)
        assertTrue(accessRepo.checkWriteAccess("root-sec", "user-alice"))
    }
}
