package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore

val AccessPolicyStoreTest by testSuite {
    testSuite("Access policy persistence, mutations, and events") {
        test("persists policy, emits events on mutation and revocation") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store, Dispatchers.Default)
            val kms = LavaKeyManagementService(store, identityStore, Dispatchers.Default)
            val invite = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = store,
                keyManagementService = kms,
                inviteService = invite,
                identityStore = identityStore,
                peerId = ReplicaId("peer-owner"),
                userId = "user-owner",
                dispatcher = Dispatchers.Default,
            )

            val rootId = RootId("root-policy-store-test")
            val events = mutableListOf<AccessPolicyEvent>()
            val job = CoroutineScope(Dispatchers.Default).launch {
                accessPolicyStore.accessPolicyEvents.collect { events.add(it) }
            }

            // Grant owner access
            accessPolicyStore.grantAccess(rootId, "user-owner", AccessRole.Owner)
            // Grant editor access
            accessPolicyStore.grantAccess(rootId, "user-editor", AccessRole.Editor)

            val policy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(policy)
            assertEquals(1L, policy.activeEpoch)
            assertEquals(2, policy.members.entries.size)

            // Revoke editor access
            val ratchet = accessPolicyStore.revokeAccess(rootId, "user-editor")
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)

            val postRevokePolicy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(postRevokePolicy)
            assertEquals(2L, postRevokePolicy.activeEpoch)

            // Verify raw byte storage without CBOR double-encoding
            val rawBytes = store.read(DurableStoreKeys.rootPolicy(rootId))
            assertNotNull(rawBytes)
            assertTrue(rawBytes.contentEquals(RootAccessPolicy.serialize(postRevokePolicy)))
            val deserialized = RootAccessPolicy.deserialize(rawBytes)
            assertEquals(2L, deserialized.activeEpoch)

            job.cancel()
            assertTrue(events.any { it is AccessPolicyEvent.PolicyMutated })
            assertTrue(events.any { it is AccessPolicyEvent.EpochRotated })
        }
    }
}
