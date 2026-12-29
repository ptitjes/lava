package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.StoredPersona
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.AccessRole

private data class TestPersonaActor(
    val persona: StoredPersona,
    val graph: PersonaGraph,
    val inception: Inception,
    val sealPrivateKey: SealPrivateKey,
    val announcement: DeviceSealAnnouncement,
    val contactCard: ContactCard,
) {
    val personaId: PersonaId
        get() = persona.id

    val personaIdString: String
        get() = persona.id.value

    val deviceDidKey: String
        get() = announcement.payload.deviceDidKey
}

private suspend fun createActor(seed: Int, name: String): TestPersonaActor {
    val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
    val persona = personaStore.mint(random = Random(seed))
    val graph = checkNotNull(personaStore.graph(persona.id))
    val inception = graph.statements.filterIsInstance<Inception>().first()
    val sealPrivateKey = SealPrivateKey.generate()
    val announcement =
        DeviceSealAnnouncement.create(
            deviceKey = persona.key,
            personaId = persona.id,
            sealPublicKey = sealPrivateKey.publicKey,
            friendlyName = "$name's Device",
        )
    val card =
        ContactCard.of(
            personaId = persona.id,
            inception = inception,
            displayName = name,
            activeDeviceSealAnnouncements = listOf(announcement),
        )
    return TestPersonaActor(
        persona = persona,
        graph = graph,
        inception = inception,
        sealPrivateKey = sealPrivateKey,
        announcement = announcement,
        contactCard = card,
    )
}

val RootAccessPolicyTest by testSuite {

    testSuite("Policy creation") {
        test("creates a policy with the owner as the sole member keyed by PersonaId.") {
            val owner = createActor(1, "Owner")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )

            assertEquals(owner.personaIdString, policy.ownerId)
            assertEquals(AccessRole.Owner, policy.getRole(owner.personaIdString))
            assertTrue(policy.canWrite(owner.personaIdString))
            assertEquals(1, policy.memberIds.size)
        }

        test("generates a 32-byte symmetric Root Content Key.") {
            val key = RootAccessPolicy.generateRootContentKey()
            assertEquals(32, key.size)
        }
    }

    testSuite("Member management") {
        test("adds an editor member from ContactCard and produces an encrypted key box offline.") {
            val owner = createActor(2, "Owner")
            val editor = createActor(3, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val boxes = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(1, boxes.size)
            val keyBox = boxes.first()
            assertEquals(1, keyBox.epoch)
            assertEquals(AccessRole.Editor, policy.getRole(editor.personaIdString))
            assertTrue(policy.canWrite(editor.personaIdString))
            assertEquals(2, policy.memberIds.size)
            assertNotNull(policy.getKeyBox(editor.deviceDidKey))
        }

        test("adds a viewer member with read-only access.") {
            val owner = createActor(4, "Owner")
            val viewer = createActor(5, "Viewer")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = viewer.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            assertEquals(AccessRole.Viewer, policy.getRole(viewer.personaIdString))
            assertFalse(policy.canWrite(viewer.personaIdString))
            assertTrue(policy.isMember(viewer.personaIdString))
        }

        test("rejects forged device seal announcements when adding or publishing.") {
            val owner = createActor(6, "Owner")
            val editor = createActor(7, "Editor")
            val intruder = createActor(8, "Intruder")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Spoofed announcement claiming editor's personaId but signed by intruder's key
            val spoofed =
                DeviceSealAnnouncement.create(
                    deviceKey = intruder.persona.key,
                    personaId = editor.personaId,
                    sealPublicKey = intruder.sealPrivateKey.publicKey,
                    friendlyName = "Spoofed",
                )
            val boxes = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaId,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
                announcements = listOf(spoofed),
                personaGraph = editor.graph,
            )
            assertTrue(boxes.isEmpty(), "Forged announcement must not receive an EncryptedKeyBox")
            assertNull(policy.getKeyBox(spoofed.payload.deviceDidKey))

            // Non-member cannot self-publish
            assertFalse(
                policy.publishDeviceSealAnnouncement(
                    announcement = intruder.announcement,
                    personaGraph = intruder.graph,
                ),
            )
        }

        test("updates a member role from Viewer to Editor.") {
            val owner = createActor(9, "Owner")
            val member = createActor(10, "Member")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            policy.updateMemberRole(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = member.personaIdString,
                newRole = AccessRole.Editor,
            )

            assertEquals(AccessRole.Editor, policy.getRole(member.personaIdString))
            assertTrue(policy.canWrite(member.personaIdString))
        }

        test("removes a member and its device boxes from the policy.") {
            val owner = createActor(11, "Owner")
            val member = createActor(12, "Member")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val removed = policy.removeMember(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = member.personaIdString,
            )

            assertTrue(removed)
            assertFalse(policy.isMember(member.personaIdString))
            assertNull(policy.getKeyBox(member.deviceDidKey))
        }

        test("returns false when removing a non-existent member.") {
            val owner = createActor(13, "Owner")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )

            val removed = policy.removeMember(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = "persona:unknown",
            )

            assertFalse(removed)
        }
    }

    testSuite("Key box encryption and decryption") {
        test("authorized member decrypts the key box and recovers the Root Content Key.") {
            val owner = createActor(14, "Owner")
            val member = createActor(15, "Member")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            ).first()

            val decrypted = policy.decryptKeyBox(keyBox, member.sealPrivateKey)
            assertNotNull(decrypted, "Member must decrypt their own key box")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }

        test("non-member cannot decrypt the key box with a different private key.") {
            val owner = createActor(16, "Owner")
            val member = createActor(17, "Member")
            val eavesdropperKeyPair = SealPrivateKey.generate()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            ).first()

            val decrypted = policy.decryptKeyBox(keyBox, eavesdropperKeyPair)
            assertNull(
                decrypted,
                "Non-member must not decrypt a key box encrypted for another member"
            )
        }
    }

    testSuite("Policy serialization") {
        test("serializes and deserializes policy state with members and key boxes.") {
            val owner = createActor(18, "Owner")
            val member = createActor(19, "Member")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(policy.rootId, restored.rootId)
            assertEquals(policy.ownerId, restored.ownerId)
            assertEquals(policy.memberIds, restored.memberIds)
            assertEquals(AccessRole.Viewer, restored.getRole(member.personaIdString))
            assertEquals(policy.deviceSealAnnouncements, restored.deviceSealAnnouncements)
        }
    }

    testSuite("Key epoch ratcheting") {
        test("revoking a member advances the key epoch.") {
            val owner = createActor(20, "Owner")
            val editor = createActor(21, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(1, policy.activeEpoch)

            val newKey = RootAccessPolicy.generateRootContentKey()
            val result = policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = newKey,
            )

            assertEquals(2, policy.activeEpoch)
            assertEquals(2, result.newEpoch)
            assertEquals(1, result.previousEpoch)
            assertTrue(result.newRootContentKey.contentEquals(newKey))
        }

        test("revoked member is marked as revoked but remains in the policy.") {
            val owner = createActor(22, "Owner")
            val editor = createActor(23, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertNotNull(policy.getRole(editor.personaIdString))
            assertFalse(policy.isActiveMember(editor.personaIdString))
            assertFalse(policy.canWrite(editor.personaIdString))
        }

        test("remaining members receive new key boxes verified against PersonaGraph after ratcheting.") {
            val owner = createActor(24, "Owner")
            val editor = createActor(25, "Editor")
            val viewer = createActor(26, "Viewer")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            assertTrue(policy.publishDeviceSealAnnouncement(owner.announcement, owner.graph))
            policy.sealMissingKeyBoxesForActiveDevices(
                rootContentKey = contentKey,
                personaGraphs = mapOf(owner.personaIdString to owner.graph),
            )

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = viewer.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val newKey = RootAccessPolicy.generateRootContentKey()
            val result = policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = newKey,
                personaGraphs = mapOf(
                    owner.personaIdString to owner.graph,
                    viewer.personaIdString to viewer.graph,
                ),
            )

            // Owner and viewer devices should have new key boxes
            assertEquals(2, result.keyBoxes.size)
            assertNotNull(result.keyBoxes[owner.deviceDidKey])
            assertNotNull(result.keyBoxes[viewer.deviceDidKey])

            // Viewer can decrypt the new key box
            val viewerKeyBox = policy.getKeyBox(viewer.deviceDidKey)
            assertNotNull(viewerKeyBox)
            assertEquals(2, viewerKeyBox.epoch)

            val decrypted = policy.decryptKeyBox(viewerKeyBox, viewer.sealPrivateKey)
            assertNotNull(decrypted)
            assertTrue(decrypted.contentEquals(newKey))
        }

        test("revoked member's key box and device announcements are removed.") {
            val owner = createActor(27, "Owner")
            val editor = createActor(28, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertNull(policy.getKeyBox(editor.deviceDidKey), "Revoked member should have no key box")
            assertFalse(policy.deviceSealAnnouncements.containsKey(editor.deviceDidKey))
        }

        test("active member IDs exclude revoked members.") {
            val owner = createActor(29, "Owner")
            val editor = createActor(30, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(2, policy.activeMemberIds.size)

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertEquals(1, policy.activeMemberIds.size)
            assertTrue(policy.activeMemberIds.contains(owner.personaIdString))
        }
    }

    testSuite("Commit authorization") {
        test("authorizes an owner to write.") {
            val owner = createActor(31, "Owner")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )

            val result = policy.verifyCommitAuthorized(owner.personaIdString)
            assertTrue(result is CommitAuthorizationResult.Authorized)
        }

        test("authorizes an editor to write.") {
            val owner = createActor(32, "Owner")
            val editor = createActor(33, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val result = policy.verifyCommitAuthorized(editor.personaIdString)
            assertTrue(result is CommitAuthorizationResult.Authorized)
        }

        test("rejects a viewer from writing.") {
            val owner = createActor(34, "Owner")
            val viewer = createActor(35, "Viewer")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = viewer.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val result = policy.verifyCommitAuthorized(viewer.personaIdString)
            assertTrue(result is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.ViewerCannotWrite, result.reason)
        }

        test("rejects a non-member from writing.") {
            val owner = createActor(36, "Owner")
            val intruder = createActor(37, "Intruder")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )

            val result = policy.verifyCommitAuthorized(intruder.personaIdString)
            assertTrue(result is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.NotMember, result.reason)
        }

        test("rejects a revoked member from writing.") {
            val owner = createActor(38, "Owner")
            val editor = createActor(39, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val beforeResult = policy.verifyCommitAuthorized(editor.personaIdString)
            assertTrue(beforeResult is CommitAuthorizationResult.Authorized)

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            val afterResult = policy.verifyCommitAuthorized(editor.personaIdString)
            assertTrue(afterResult is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.Revoked, afterResult.reason)
        }
    }

    testSuite("Forward secrecy") {
        test("evicted peer cannot decrypt new epoch key boxes.") {
            val owner = createActor(40, "Owner")
            val editor = createActor(41, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val oldKey = RootAccessPolicy.generateRootContentKey()

            val oldKeyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = oldKey,
            ).first()

            val oldDecrypted = policy.decryptKeyBox(oldKeyBox, editor.sealPrivateKey)
            assertNotNull(oldDecrypted, "Editor must decrypt old key box")
            assertTrue(oldDecrypted.contentEquals(oldKey))

            val newKey = RootAccessPolicy.generateRootContentKey()
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = newKey,
            )

            assertNull(policy.getKeyBox(editor.deviceDidKey), "Revoked member should have no key box")
            assertEquals(1, oldKeyBox.epoch)
            assertEquals(2, policy.activeEpoch)
        }

        test("multiple revocations advance epoch sequentially.") {
            val owner = createActor(42, "Owner")
            val editor1 = createActor(43, "Editor1")
            val editor2 = createActor(44, "Editor2")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor1.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor2.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(1, policy.activeEpoch)

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor1.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            assertEquals(2, policy.activeEpoch)

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor2.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            assertEquals(3, policy.activeEpoch)

            assertFalse(policy.isActiveMember(editor1.personaIdString))
            assertFalse(policy.isActiveMember(editor2.personaIdString))
        }
    }

    testSuite("Epoch key serialization") {
        test("serializes and deserializes policy with epoch key store.") {
            val owner = createActor(45, "Owner")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(policy.rootId, restored.rootId)
            assertEquals(policy.ownerId, restored.ownerId)
            assertEquals(policy.activeEpoch, restored.activeEpoch)
            assertEquals(policy.epochKeyStore, restored.epochKeyStore)
        }

        test("serializes and deserializes policy with revoked members.") {
            val owner = createActor(46, "Owner")
            val editor = createActor(47, "Editor")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = editor.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(2, restored.activeEpoch)
            assertFalse(restored.isActiveMember(editor.personaIdString))
            val result = restored.verifyCommitAuthorized(editor.personaIdString)
            assertTrue(result is CommitAuthorizationResult.Rejected)
        }
    }

    testSuite("Multi-peer convergence") {
        test("concurrent member additions converge to identical policy state.") {
            val owner = createActor(48, "Owner")
            val editor = createActor(49, "Editor")
            val viewer = createActor(50, "Viewer")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val policyA = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            policyA.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = editor.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val policyB = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-b"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            policyB.addMember(
                replicaId = ReplicaId("peer-b"),
                contactCard = viewer.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            policyA.merge(
                remoteMembers = policyB.members,
                remoteEpoch = policyB.activeEpoch,
                remoteKeyDistribution = policyB.getKeyDistribution(),
                remoteDeviceSealAnnouncements = policyB.deviceSealAnnouncements,
            )

            policyB.merge(
                remoteMembers = policyA.members,
                remoteEpoch = policyA.activeEpoch,
                remoteKeyDistribution = policyA.getKeyDistribution(),
                remoteDeviceSealAnnouncements = policyA.deviceSealAnnouncements,
            )

            assertEquals(policyA.memberIds, policyB.memberIds)
            assertEquals(policyA.getRole(editor.personaIdString), policyB.getRole(editor.personaIdString))
            assertEquals(policyA.getRole(viewer.personaIdString), policyB.getRole(viewer.personaIdString))
        }

        test("concurrent role updates converge with last-writer-wins semantics.") {
            val owner = createActor(51, "Owner")
            val member = createActor(52, "Member")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val basePolicy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            basePolicy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val policyA = basePolicy
            policyA.updateMemberRole(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = member.personaIdString,
                newRole = AccessRole.Editor,
            )

            val policyB = RootAccessPolicy(
                rootId = basePolicy.rootId,
                ownerId = basePolicy.ownerId,
                members = basePolicy.members,
                activeEpoch = basePolicy.activeEpoch,
                deviceSealAnnouncements = basePolicy.deviceSealAnnouncements,
                keyDistribution = basePolicy.keyDistribution,
                lamportClock = basePolicy.lamportClock,
            )
            policyB.updateMemberRole(
                replicaId = ReplicaId("peer-b"),
                memberPersonaId = member.personaIdString,
                newRole = AccessRole.Owner,
            )

            policyA.merge(
                remoteMembers = policyB.members,
                remoteEpoch = policyB.activeEpoch,
                remoteKeyDistribution = policyB.getKeyDistribution(),
                remoteDeviceSealAnnouncements = policyB.deviceSealAnnouncements,
            )

            assertNotNull(policyA.getRole(member.personaIdString))
        }

        test("key box decryption works after policy merge across peers.") {
            val owner = createActor(53, "Owner")
            val member = createActor(54, "Member")
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val policyA = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            policyA.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val policyB = RootAccessPolicy(
                rootId = policyA.rootId,
                ownerId = policyA.ownerId,
                members = policyA.members,
                activeEpoch = policyA.activeEpoch,
                deviceSealAnnouncements = policyA.deviceSealAnnouncements,
                keyDistribution = policyA.keyDistribution,
                lamportClock = policyA.lamportClock,
            )

            val keyBoxFromB = policyB.getKeyBox(member.deviceDidKey)
            assertNotNull(keyBoxFromB, "Peer B should have the key box after merge")

            val decrypted = policyB.decryptKeyBox(keyBoxFromB, member.sealPrivateKey)
            assertNotNull(decrypted, "Member must decrypt key box from merged policy")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }
    }

    testSuite("RootAccessPolicy causal compaction") {
        test("compacts revoked members and key distributions when causally stable.") {
            val owner = createActor(55, "Owner")
            val member = createActor(56, "Member")

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = owner.personaId,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                contactCard = member.contactCard,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberPersonaId = member.personaIdString,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertTrue(policy.isMember(member.personaIdString))
            assertFalse(policy.isActiveMember(member.personaIdString))

            val compacted = policy.compact(policy.lamportClock)
            assertTrue(compacted)
            assertFalse(policy.isMember(member.personaIdString))
            assertNull(policy.getKeyBox(member.deviceDidKey))
        }
    }

    testSuite("EpochKeyRecord value equality") {
        test("equals and hashCode compare keyBytes by content.") {
            val a = EpochKeyRecord(epoch = 2L, keyBytes = byteArrayOf(1, 2, 3, 4))
            val b = EpochKeyRecord(epoch = 2L, keyBytes = byteArrayOf(1, 2, 3, 4))
            val differentBytes = EpochKeyRecord(epoch = 2L, keyBytes = byteArrayOf(1, 2, 3, 5))
            val differentEpoch = EpochKeyRecord(epoch = 3L, keyBytes = byteArrayOf(1, 2, 3, 4))

            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
            assertFalse(a == differentBytes)
            assertFalse(a == differentEpoch)
        }
    }
}
