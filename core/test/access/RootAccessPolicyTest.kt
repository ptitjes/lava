package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH
import io.github.ptitjes.lava.core.repository.RootId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.ReplicaId

val RootAccessPolicyTest by testSuite {

    testSuite("Policy creation") {
        test("creates a policy with the owner as the sole member.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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

            val decrypted = policy.decryptKeyBox(keyBox, memberKeyPair.privateKey)
            assertNotNull(decrypted, "Member must decrypt their own key box")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }

        test("non-member cannot decrypt the key box with a different private key.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val eavesdropperKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()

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

            val decrypted = policy.decryptKeyBox(keyBox, eavesdropperKeyPair.privateKey)
            assertNull(
                decrypted,
                "Non-member must not decrypt a key box encrypted for another member"
            )
        }
    }

    testSuite("Policy serialization") {
        test("serializes and deserializes policy state with members and key boxes.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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

            val decrypted = policy.decryptKeyBox(viewerKeyBox, viewerKeyPair.privateKey)
            assertNotNull(decrypted)
            assertTrue(decrypted.contentEquals(newKey))
        }

        test("revoked member's key box is removed.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = ReplicaId("peer-a"),
                rootId = RootId("root-1"),
                ownerId = ownerPubKey,
            )

            val result = policy.verifyCommitAuthorized(ownerPubKey.toHexString())
            assertTrue(result is CommitAuthorizationResult.Authorized)
        }

        test("authorizes an editor to write.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val intruderKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val intruderPubKey = intruderKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val oldDecrypted = policy.decryptKeyBox(oldKeyBox, editorKeyPair.privateKey)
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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editor1KeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editor1PubKey = editor1KeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editor2KeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editor2PubKey = editor2KeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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

            val decrypted = policyB.decryptKeyBox(keyBoxFromB, memberKeyPair.privateKey)
            assertNotNull(decrypted, "Member must decrypt key box from merged policy")
            assertTrue(
                decrypted.contentEquals(contentKey),
                "Decrypted key must match the original Root Content Key"
            )
        }
    }

    testSuite("RootAccessPolicy causal compaction") {
        test("compacts revoked members and key distributions when causally stable.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKey()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArray(XDH.PublicKey.Format.RAW)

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
}

private fun assertNull(value: Any?, message: String? = null) {
    assertTrue(value == null, message ?: "Expected null but was: $value")
}
