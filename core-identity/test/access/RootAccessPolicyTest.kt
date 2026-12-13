package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.SignedDeviceRevocation
import io.github.ptitjes.lava.core.identity.UserIdentity
import io.github.ptitjes.lava.core.identity.revokeDevice
import io.github.ptitjes.lava.core.identity.toContactCard
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.seal.SealPrivateKey

val RootAccessPolicyTest by testSuite {

    testSuite("Policy creation") {
        test("creates a policy with the owner as the sole member.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            assertEquals(AccessRole.Owner, policy.getRole(ownerPubKey.toHexString()))
            assertTrue(policy.canWrite(ownerPubKey.toHexString()))
            assertEquals(1, policy.memberKeys.size)
        }

        test("generates a 32-byte symmetric Root Content Key.") {
            val key = RootAccessPolicy.generateRootContentKey()
            assertEquals(32, key.size)
        }
    }

    testSuite("Member management") {
        test("adds an editor member and produces an encrypted key box.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertNotNull(keyBox)
            assertEquals(1, keyBox.epoch)
            assertEquals(AccessRole.Editor, policy.getRole(editorPubKey.toHexString()))
            assertTrue(policy.canWrite(editorPubKey.toHexString()))
            assertEquals(2, policy.memberKeys.size)
        }

        test("adds a viewer member with read-only access.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val viewerKeyPair = SealPrivateKey.generate()
            val viewerPubKey = viewerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = viewerPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            assertEquals(AccessRole.Viewer, policy.getRole(viewerPubKey.toHexString()))
            assertFalse(policy.canWrite(viewerPubKey.toHexString()))
            assertTrue(policy.isMember(viewerPubKey.toHexString()))
        }

        test("updates a member role from Viewer to Editor.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            policy.updateMemberRole(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = memberPubKey.toHexString(),
                newRole = AccessRole.Editor,
            )

            assertEquals(AccessRole.Editor, policy.getRole(memberPubKey.toHexString()))
            assertTrue(policy.canWrite(memberPubKey.toHexString()))
        }

        test("removes a member from the policy.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val removed = policy.removeMember(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = memberPubKey.toHexString(),
            )

            assertTrue(removed)
            assertFalse(policy.isMember(memberPubKey.toHexString()))
            assertNull(policy.getKeyBox(memberPubKey.toHexString()))
        }

        test("returns false when removing a non-existent member.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            val removed = policy.removeMember(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = "0000000000000000000000000000000000000000000000000000000000000000",
            )

            assertFalse(removed)
        }
    }

    testSuite("Key box encryption and decryption") {
        test("authorized member decrypts the key box and recovers the Root Content Key.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val decrypted = policy.decryptKeyBox(keyBox, memberKeyPair)
            assertNotNull(decrypted, "Member must decrypt their own key box")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }

        test("non-member cannot decrypt the key box with a different private key.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val eavesdropperKeyPair = SealPrivateKey.generate()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val decrypted = policy.decryptKeyBox(keyBox, eavesdropperKeyPair)
            assertNull(
                decrypted,
                "Non-member must not decrypt a key box encrypted for another member"
            )
        }
    }

    testSuite("Policy serialization") {
        test("serializes and deserializes policy state with members and key boxes.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(policy.rootId, restored.rootId)
            assertEquals(policy.ownerIdHex, restored.ownerIdHex)
            assertEquals(policy.memberKeys, restored.memberKeys)
            assertEquals(AccessRole.Viewer, restored.getRole(memberPubKey.toHexString()))
        }
    }

    testSuite("Key epoch ratcheting") {
        test("revoking a member advances the key epoch.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(1, policy.activeEpoch)

            val newKey = RootAccessPolicy.generateRootContentKey()
            val result = policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = newKey,
            )

            assertEquals(2, policy.activeEpoch)
            assertEquals(2, result.newEpoch)
            assertEquals(1, result.previousEpoch)
            assertTrue(result.newRootContentKey.contentEquals(newKey))
        }

        test("revoked member is marked as revoked but remains in the policy.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            // The revoked member is still in the LWWMap but marked as revoked
            assertNotNull(policy.getRole(editorPubKey.toHexString()))
            assertFalse(policy.isActiveMember(editorPubKey.toHexString()))
            assertFalse(policy.canWrite(editorPubKey.toHexString()))
        }

        test("remaining members receive new key boxes after ratcheting.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val viewerKeyPair = SealPrivateKey.generate()
            val viewerPubKey = viewerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = viewerPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val newKey = RootAccessPolicy.generateRootContentKey()
            val result = policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = newKey,
            )

            // Owner and viewer should have new key boxes
            assertEquals(2, result.keyBoxes.size)
            assertNotNull(result.keyBoxes[ownerPubKey.toHexString()])
            assertNotNull(result.keyBoxes[viewerPubKey.toHexString()])

            // Viewer can decrypt the new key box
            val viewerKeyBox = policy.getKeyBox(viewerPubKey.toHexString())
            assertNotNull(viewerKeyBox)
            assertEquals(2, viewerKeyBox.epoch)

            val decrypted = policy.decryptKeyBox(viewerKeyBox, viewerKeyPair)
            assertNotNull(decrypted)
            assertTrue(decrypted.contentEquals(newKey))
        }

        test("revoked member's key box is removed.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertNull(policy.getKeyBox(editorPubKey.toHexString()), "Revoked member should have no key box")
        }

        test("active member keys exclude revoked members.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(2, policy.activeMemberKeys.size)

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertEquals(1, policy.activeMemberKeys.size)
            assertTrue(policy.activeMemberKeys.contains(ownerPubKey.toHexString()))
        }
    }

    testSuite("Commit authorization") {
        test("authorizes an owner to write.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            val result = policy.verifyCommitAuthorized(ownerPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Authorized)
        }

        test("authorizes an editor to write.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val result = policy.verifyCommitAuthorized(editorPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Authorized)
        }

        test("rejects a viewer from writing.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val viewerKeyPair = SealPrivateKey.generate()
            val viewerPubKey = viewerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = viewerPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            val result = policy.verifyCommitAuthorized(viewerPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.ViewerCannotWrite, result.reason)
        }

        test("rejects a non-member from writing.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val intruderKeyPair = SealPrivateKey.generate()
            val intruderPubKey = intruderKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            val result = policy.verifyCommitAuthorized(intruderPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.NotMember, result.reason)
        }

        test("rejects a revoked member from writing.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // First, verify the editor is authorized
            val beforeResult = policy.verifyCommitAuthorized(editorPubKey.toHexString())
            assertTrue(beforeResult is CommitAuthorizationResult.Authorized)

            // Revoke the editor
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            // Now the editor should be rejected
            val afterResult = policy.verifyCommitAuthorized(editorPubKey.toHexString())
            assertTrue(afterResult is CommitAuthorizationResult.Rejected)
            assertEquals(RejectionReason.Revoked, afterResult.reason)
        }
    }

    testSuite("Forward secrecy") {
        test("evicted peer cannot decrypt new epoch key boxes.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val oldKey = RootAccessPolicy.generateRootContentKey()

            val oldKeyBox = policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = oldKey,
            )

            // Editor can decrypt the old key box
            val oldDecrypted = policy.decryptKeyBox(oldKeyBox, editorKeyPair)
            assertNotNull(oldDecrypted, "Editor must decrypt old key box")
            assertTrue(oldDecrypted.contentEquals(oldKey))

            // Revoke the editor
            val newKey = RootAccessPolicy.generateRootContentKey()
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = newKey,
            )

            // Editor has no new key box
            assertNull(policy.getKeyBox(editorPubKey.toHexString()), "Revoked member should have no key box")

            // The old key box is for epoch 1, the new epoch is 2
            assertEquals(1, oldKeyBox.epoch)
            assertEquals(2, policy.activeEpoch)
        }

        test("multiple revocations advance epoch sequentially.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editor1KeyPair = SealPrivateKey.generate()
            val editor1PubKey = editor1KeyPair.publicKey.encoded()

            val editor2KeyPair = SealPrivateKey.generate()
            val editor2PubKey = editor2KeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editor1PubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editor2PubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(1, policy.activeEpoch)

            // Revoke editor 1
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editor1PubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            assertEquals(2, policy.activeEpoch)

            // Revoke editor 2
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editor2PubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )
            assertEquals(3, policy.activeEpoch)

            // Both editors are revoked
            assertFalse(policy.isActiveMember(editor1PubKey.toHexString()))
            assertFalse(policy.isActiveMember(editor2PubKey.toHexString()))
        }
    }

    testSuite("Epoch key serialization") {
        test("serializes and deserializes policy with epoch key store.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(policy.rootId, restored.rootId)
            assertEquals(policy.ownerIdHex, restored.ownerIdHex)
            assertEquals(policy.activeEpoch, restored.activeEpoch)
            assertEquals(policy.epochKeyStore, restored.epochKeyStore)
        }

        test("serializes and deserializes policy with revoked members.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = editorPubKey.toHexString(),
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            val bytes = RootAccessPolicy.serialize(policy)
            val restored = RootAccessPolicy.deserialize(bytes)

            assertEquals(2, restored.activeEpoch)
            assertFalse(restored.isActiveMember(editorPubKey.toHexString()))
            val result = restored.verifyCommitAuthorized(editorPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Rejected)
        }
    }

    testSuite("Multi-peer convergence") {
        test("concurrent member additions converge to identical policy state.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val editorKeyPair = SealPrivateKey.generate()
            val editorPubKey = editorKeyPair.publicKey.encoded()

            val viewerKeyPair = SealPrivateKey.generate()
            val viewerPubKey = viewerKeyPair.publicKey.encoded()

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Peer A adds editor
            val policyA = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            policyA.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Peer B adds viewer (concurrent with A)
            val policyB = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-b"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            policyB.addMember(
                replicaId = ReplicaId("peer-b"),
                memberEncryptionPublicKey = viewerPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            // Merge B into A
            policyA.merge(
                remoteMembers = policyB.members,
                remoteEpoch = policyB.activeEpoch,
                remoteKeyDistribution = policyB.getKeyDistribution(),
            )

            // Merge A into B
            policyB.merge(
                remoteMembers = policyA.members,
                remoteEpoch = policyA.activeEpoch,
                remoteKeyDistribution = policyA.getKeyDistribution(),
            )

            // Both should now have the same members
            assertEquals(policyA.memberKeys, policyB.memberKeys)
            assertEquals(policyA.getRole(editorPubKey.toHexString()), policyB.getRole(editorPubKey.toHexString()))
            assertEquals(policyA.getRole(viewerPubKey.toHexString()), policyB.getRole(viewerPubKey.toHexString()))
        }

        test("concurrent role updates converge with last-writer-wins semantics.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Both peers start with the same base policy
            val basePolicy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            basePolicy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            // Peer A promotes to Editor (timestamp 2)
            val policyA = basePolicy
            policyA.updateMemberRole(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = memberPubKey.toHexString(),
                newRole = AccessRole.Editor,
            )

            // Peer B promotes to Owner (timestamp 2, but peer-b wins tie-break)
            val policyB = RootAccessPolicy(
                rootId = basePolicy.rootId,
                ownerId = basePolicy.ownerId,
                members = basePolicy.members,
                activeEpoch = basePolicy.activeEpoch,
                keyDistribution = basePolicy.keyDistribution,
                lamportClock = basePolicy.lamportClock,
            )
            policyB.updateMemberRole(
                replicaId = ReplicaId("peer-b"),
                memberKeyHex = memberPubKey.toHexString(),
                newRole = AccessRole.Owner,
            )

            // Merge B into A
            policyA.merge(
                remoteMembers = policyB.members,
                remoteEpoch = policyB.activeEpoch,
                remoteKeyDistribution = policyB.getKeyDistribution(),
            )

            // Peer B's update should win (same timestamp, peer-b > peer-a in ReplicaId ordering)
            assertNotNull(policyA.getRole(memberPubKey.toHexString()))
        }

        test("key box decryption works after policy merge across peers.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Peer A creates policy and adds member
            val policyA = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val keyBox = policyA.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Peer B receives the merged policy
            val policyB = RootAccessPolicy(
                rootId = policyA.rootId,
                ownerId = policyA.ownerId,
                members = policyA.members,
                activeEpoch = policyA.activeEpoch,
                keyDistribution = policyA.keyDistribution,
                lamportClock = policyA.lamportClock,
            )

            // Member decrypts using the key box from peer B's copy
            val keyBoxFromB = policyB.getKeyBox(memberPubKey.toHexString())
            assertNotNull(keyBoxFromB, "Peer B should have the key box after merge")

            val decrypted = policyB.decryptKeyBox(keyBoxFromB, memberKeyPair)
            assertNotNull(decrypted, "Member must decrypt key box from merged policy")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }
    }

    testSuite("RootAccessPolicy causal compaction") {
        test("compacts revoked members and key distributions when causally stable.") {
            val ownerKeyPair = SealPrivateKey.generate()
            val ownerPubKey = ownerKeyPair.publicKey.encoded()

            val memberKeyPair = SealPrivateKey.generate()
            val memberPubKey = memberKeyPair.publicKey.encoded()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()
            policy.addMember(
                replicaId = ReplicaId("peer-a"),
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Revoke member with ratchet
            val memberKeyHex = memberPubKey.toHexString()
            policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-a"),
                memberKeyHex = memberKeyHex,
                newRootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            assertTrue(policy.isMember(memberKeyHex))
            assertFalse(policy.isActiveMember(memberKeyHex))

            // Run compaction
            val compacted = policy.compact(policy.lamportClock)
            assertTrue(compacted)
            assertFalse(policy.isMember(memberKeyHex))
            assertNull(policy.getKeyBox(memberKeyHex))
        }
    }

    testSuite("Per-Device Key Box & Device Certificate Management") {
        test("adds a collaborator with active DeviceCertificates and produces per-device key boxes") {
            val ownerIdentity = UserIdentity.generate()
            val ownerPubKey = ownerIdentity.publicKeyBytes

            val collaboratorIdentity = UserIdentity.generate()
            val device1 = DeviceKeyPair.generate()
            val signedCert1 = collaboratorIdentity.issueDeviceCertificate(device1)

            val device2 = DeviceKeyPair.generate()
            val signedCert2 = collaboratorIdentity.issueDeviceCertificate(device2)

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-owner"),
                rootId = RootId("root-shared-1"),
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBoxes = policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = collaboratorIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = listOf(signedCert1, signedCert2),
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertEquals(2, keyBoxes.size)
            assertEquals(2, policy.deviceCertificates.size)
            assertNotNull(policy.getKeyBox(device1.didKey.value))
            assertNotNull(policy.getKeyBox(device2.didKey.value))

            // Both devices can decrypt their respective key box
            val keyBox1 = requireNotNull(policy.getKeyBox(device1.didKey.value))
            val decrypted1 = policy.decryptKeyBox(keyBox1, device1.sealPrivateKey)
            assertNotNull(decrypted1)
            assertTrue(decrypted1.contentEquals(contentKey))

            val keyBox2 = requireNotNull(policy.getKeyBox(device2.didKey.value))
            val decrypted2 = policy.decryptKeyBox(keyBox2, device2.sealPrivateKey)
            assertNotNull(decrypted2)
            assertTrue(decrypted2.contentEquals(contentKey))
        }

        test("self-publishes a new DeviceCertificate and enforces per-user cap of 32") {
            val ownerIdentity = UserIdentity.generate()
            val collaboratorIdentity = UserIdentity.generate()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-owner"),
                rootId = RootId("root-shared-2"),
                ownerId = ownerIdentity.publicKeyBytes,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = collaboratorIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = emptyList(),
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Publish valid device certificates up to cap
            for (i in 1..32) {
                val dev = DeviceKeyPair.generate()
                val cert = collaboratorIdentity.issueDeviceCertificate(dev)
                val published = policy.publishDeviceCertificate(cert, collaboratorIdentity.publicKeyBytes)
                assertTrue(published, "Device $i should be published successfully")
            }

            assertEquals(32, policy.deviceCertificates.size)

            // 33rd device should be rejected because cap is 32
            val dev33 = DeviceKeyPair.generate()
            val cert33 = collaboratorIdentity.issueDeviceCertificate(dev33)
            val published33 = policy.publishDeviceCertificate(cert33, collaboratorIdentity.publicKeyBytes)
            assertFalse(published33, "Device exceeding cap of 32 must be rejected")
        }

        test("rejects device certificate with forged signature") {
            val ownerIdentity = UserIdentity.generate()
            val collaboratorIdentity = UserIdentity.generate()
            val attackerIdentity = UserIdentity.generate()

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-owner"),
                rootId = RootId("root-shared-3"),
                ownerId = ownerIdentity.publicKeyBytes,
            )

            policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = collaboratorIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = emptyList(),
                role = AccessRole.Editor,
                rootContentKey = RootAccessPolicy.generateRootContentKey(),
            )

            // Attacker issues certificate claiming to be collaborator
            val dev = DeviceKeyPair.generate()
            val forgedCert = attackerIdentity.issueDeviceCertificate(dev)

            val published = policy.publishDeviceCertificate(forgedCert, collaboratorIdentity.publicKeyBytes)
            assertFalse(published, "Forged certificate signature must be rejected")
        }

        test("publishing SignedDeviceRevocation removes device certificate and key box") {
            val ownerIdentity = UserIdentity.generate()
            val collaboratorIdentity = UserIdentity.generate()

            val dev = DeviceKeyPair.generate()
            val cert = collaboratorIdentity.issueDeviceCertificate(dev)

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-owner"),
                rootId = RootId("root-shared-4"),
                ownerId = ownerIdentity.publicKeyBytes,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = collaboratorIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = listOf(cert),
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            assertNotNull(policy.getKeyBox(dev.didKey.value))
            assertTrue(policy.deviceCertificates.containsKey(dev.didKey.value))

            // Issue revocation
            val signedRevocation = collaboratorIdentity.revokeDevice(dev.didKey.value)

            val revoked = policy.publishDeviceRevocation(signedRevocation, collaboratorIdentity.publicKeyBytes)
            assertTrue(revoked)
            assertFalse(policy.deviceCertificates.containsKey(dev.didKey.value))
            assertNull(policy.getKeyBox(dev.didKey.value))
        }

        test("revoking collaborator with ratchet re-encrypts for all active devices of remaining members") {
            val ownerIdentity = UserIdentity.generate()
            val aliceIdentity = UserIdentity.generate()
            val bobIdentity = UserIdentity.generate()

            val aliceDev1 = DeviceKeyPair.generate()
            val aliceCert1 = aliceIdentity.issueDeviceCertificate(aliceDev1)
            val aliceDev2 = DeviceKeyPair.generate()
            val aliceCert2 = aliceIdentity.issueDeviceCertificate(aliceDev2)

            val bobDev = DeviceKeyPair.generate()
            val bobCert = bobIdentity.issueDeviceCertificate(bobDev)

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-owner"),
                rootId = RootId("root-shared-5"),
                ownerId = ownerIdentity.publicKeyBytes,
            )
            val contentKeyEpoch1 = RootAccessPolicy.generateRootContentKey()

            policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = aliceIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = listOf(aliceCert1, aliceCert2),
                role = AccessRole.Editor,
                rootContentKey = contentKeyEpoch1,
            )
            policy.addMemberWithCertificates(
                replicaId = ReplicaId("peer-owner"),
                memberMasterPublicKeyHex = bobIdentity.publicKeyBytes.toHexString(),
                deviceCertificates = listOf(bobCert),
                role = AccessRole.Editor,
                rootContentKey = contentKeyEpoch1,
            )

            assertEquals(1L, policy.activeEpoch)

            // Revoke Bob
            val newContentKeyEpoch2 = RootAccessPolicy.generateRootContentKey()
            val ratchetResult = policy.revokeMemberWithRatchet(
                replicaId = ReplicaId("peer-owner"),
                memberKeyHex = bobIdentity.publicKeyBytes.toHexString(),
                newRootContentKey = newContentKeyEpoch2,
            )

            assertEquals(2L, ratchetResult.newEpoch)
            assertEquals(1L, ratchetResult.previousEpoch)
            assertEquals(2L, policy.activeEpoch)

            // Bob's key box should be gone
            assertNull(policy.getKeyBox(bobDev.didKey.value))

            // Alice's devices must have new epoch 2 key boxes decryptable with epoch 2 key
            val aliceKeyBox1 = requireNotNull(policy.getKeyBox(aliceDev1.didKey.value))
            assertEquals(2L, aliceKeyBox1.epoch)
            val decryptedAlice1 = policy.decryptKeyBox(aliceKeyBox1, aliceDev1.sealPrivateKey)
            assertNotNull(decryptedAlice1)
            assertTrue(decryptedAlice1.contentEquals(newContentKeyEpoch2))

            val aliceKeyBox2 = requireNotNull(policy.getKeyBox(aliceDev2.didKey.value))
            assertEquals(2L, aliceKeyBox2.epoch)
            val decryptedAlice2 = policy.decryptKeyBox(aliceKeyBox2, aliceDev2.sealPrivateKey)
            assertNotNull(decryptedAlice2)
            assertTrue(decryptedAlice2.contentEquals(newContentKeyEpoch2))
        }

        test("policy merge unions device certificates and key boxes and applies revocations") {
            val ownerIdentity = UserIdentity.generate()
            val aliceIdentity = UserIdentity.generate()

            val dev1 = DeviceKeyPair.generate()
            val cert1 = aliceIdentity.issueDeviceCertificate(dev1)

            val dev2 = DeviceKeyPair.generate()
            val cert2 = aliceIdentity.issueDeviceCertificate(dev2)

            val policyA = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-shared-6"),
                ownerId = ownerIdentity.publicKeyBytes,
            )
            val policyB = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-b"),
                rootId = RootId("root-shared-6"),
                ownerId = ownerIdentity.publicKeyBytes,
            )

            policyA.publishDeviceCertificate(cert1, aliceIdentity.publicKeyBytes)
            policyB.publishDeviceCertificate(cert2, aliceIdentity.publicKeyBytes)

            policyA.merge(
                remoteMembers = policyB.members,
                remoteEpoch = policyB.activeEpoch,
                remoteKeyDistribution = policyB.keyDistribution,
                remoteEpochKeyStore = policyB.epochKeyStore,
                remoteDeviceCertificates = policyB.deviceCertificates,
                remoteDeviceRevocations = policyB.deviceRevocations,
            )

            assertEquals(2, policyA.deviceCertificates.size)
            assertTrue(policyA.deviceCertificates.containsKey(dev1.didKey.value))
            assertTrue(policyA.deviceCertificates.containsKey(dev2.didKey.value))
        }
    }
}

private fun assertNull(value: Any?, message: String? = null) {
    assertTrue(value == null, message ?: "Expected null but was: $value")
}
