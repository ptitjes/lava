package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.LavaContactStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.GrantSubject
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.store.InMemoryDurableStore

val AccessPolicyStoreTest by testSuite {
    testSuite("Access policy persistence, mutations, and events") {
        test("persists policy, seals offline from ContactStore, revokes via RevocationList, and emits events") {
            val ownerStore = InMemoryDurableStore()
            val ownerIdentityStore = LavaIdentityStore(ownerStore, Dispatchers.Default)
            val ownerIdentity = ownerIdentityStore.getOrCreateIdentity()
            val ownerContactStore = LavaContactStore(ownerStore, ownerIdentityStore, Dispatchers.Default)

            // Collaborator Bob mints a Persona and shares his ContactCard
            val bobStore = InMemoryDurableStore()
            val bobIdentityStore = LavaIdentityStore(bobStore, Dispatchers.Default)
            val bobIdentity = bobIdentityStore.getOrCreateIdentity()
            val bobPersona = checkNotNull(bobIdentityStore.getActivePersona())
            val bobBundle = checkNotNull(bobIdentityStore.getInceptionBundle())
            val bobAnnouncement = checkNotNull(bobIdentityStore.getDeviceSealAnnouncement())
            val bobCard =
                ContactCard.of(
                    personaId = bobPersona.id,
                    inception = bobBundle.toInception(),
                    displayName = "Bob",
                    activeDeviceSealAnnouncements = listOf(bobAnnouncement),
                )

            // Owner imports Bob's ContactCard offline
            ownerContactStore.addContact(bobCard)

            val revocationList = RevocationList.inMemory()
            val kms = LavaKeyManagementService(ownerStore, ownerIdentityStore, Dispatchers.Default)
            val invite = LavaInviteService()
            val accessPolicyStore = LavaAccessPolicyStore(
                store = ownerStore,
                keyManagementService = kms,
                inviteService = invite,
                identityStore = ownerIdentityStore,
                contactStore = ownerContactStore,
                revocationList = revocationList,
                peerId = ReplicaId("peer-owner"),
                dispatcher = Dispatchers.Default,
            )

            val rootId = RootId("root-policy-store-test")
            val events = mutableListOf<AccessPolicyEvent>()
            val job = CoroutineScope(Dispatchers.Default).launch {
                accessPolicyStore.accessPolicyEvents.collect { events.add(it) }
            }

            // Grant owner access and editor access to Bob
            accessPolicyStore.grantAccess(rootId, ownerIdentity.userId, AccessRole.Owner)
            accessPolicyStore.grantAccess(rootId, bobIdentity.userId, AccessRole.Editor)

            val policy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(policy)
            assertEquals(1L, policy.activeEpoch)
            assertEquals(2, policy.members.entries.size)
            assertEquals(ownerIdentity.userId, policy.ownerId)
            val bobKeyBox = policy.getKeyBox(bobAnnouncement.payload.deviceDidKey)
            assertNotNull(bobKeyBox, "Adding Bob from ContactStore must immediately seal an EncryptedKeyBox offline")

            val unsealedByBob = kms.unsealKeyBox(
                rootId = rootId,
                keyBox = bobKeyBox,
                recipientPrivateKey = bobIdentityStore.getDeviceSealPrivateKey().encodePkcs8(),
            )
            assertNotNull(unsealedByBob)

            // Revoke editor access
            val ratchet = accessPolicyStore.revokeAccess(rootId, bobIdentity.userId)
            assertNotNull(ratchet)
            assertEquals(2L, ratchet.newEpoch)
            assertEquals(1L, ratchet.previousEpoch)
            assertNotNull(revocationList.notBefore(GrantSubject.Persona(bobPersona.id)))

            val postRevokePolicy = accessPolicyStore.getAccessPolicy(rootId)
            assertNotNull(postRevokePolicy)
            assertEquals(2L, postRevokePolicy.activeEpoch)

            // Verify raw byte storage without CBOR double-encoding
            val rawBytes = ownerStore.read(DurableStoreKeys.rootPolicy(rootId))
            assertNotNull(rawBytes)
            assertTrue(rawBytes.contentEquals(RootAccessPolicy.serialize(postRevokePolicy)))
            val deserialized = RootAccessPolicy.deserialize(rawBytes)
            assertEquals(2L, deserialized.activeEpoch)

            job.cancel()
            assertTrue(events.any { it is AccessPolicyEvent.PolicyMutated })
            assertTrue(events.any { it is AccessPolicyEvent.EpochRotated })

            ownerContactStore.close()
            ownerIdentityStore.close()
            bobIdentityStore.close()
            accessPolicyStore.close()
        }
    }
}
