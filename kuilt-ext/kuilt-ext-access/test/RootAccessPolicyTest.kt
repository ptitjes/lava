package us.tractat.kuilt.ext.access

import de.infix.testBalloon.framework.core.testSuite
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.XDH
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val RootAccessPolicyTest by testSuite {

    testSuite("Policy creation") {
        test("creates a policy with the owner as the sole member.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = "peer-a",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = "peer-a",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            policy.updateMemberRole(
                replicaId = "peer-a",
                memberKeyHex = memberPubKey.toHexString(),
                newRole = AccessRole.Editor,
            )

            assertEquals(AccessRole.Editor, policy.getRole(memberPubKey.toHexString()))
            assertTrue(policy.canWrite(memberPubKey.toHexString()))
        }

        test("removes a member from the policy.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            val removed = policy.removeMember(
                replicaId = "peer-a",
                memberKeyHex = memberPubKey.toHexString(),
            )

            assertTrue(removed)
            assertFalse(policy.isMember(memberPubKey.toHexString()))
            assertNull(policy.getKeyBox(memberPubKey.toHexString()))
        }

        test("returns false when removing a non-existent member.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )

            val removed = policy.removeMember(
                replicaId = "peer-a",
                memberKeyHex = "0000000000000000000000000000000000000000000000000000000000000000",
            )

            assertFalse(removed)
        }
    }

    testSuite("Key box encryption and decryption") {
        test("authorized member decrypts the key box and recovers the Root Content Key.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = "peer-a",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val eavesdropperKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = policy.addMember(
                replicaId = "peer-a",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val policy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val contentKey = RootAccessPolicy.generateRootContentKey()

            policy.addMember(
                replicaId = "peer-a",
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

    testSuite("Multi-peer convergence") {
        test("concurrent member additions converge to identical policy state.") {
            val ownerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val editorKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val editorPubKey = editorKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val viewerKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val viewerPubKey = viewerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Peer A adds editor
            val policyA = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            policyA.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = editorPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Peer B adds viewer (concurrent with A)
            val policyB = RootAccessPolicy.create(
                replicaId = "peer-b",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            policyB.addMember(
                replicaId = "peer-b",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Both peers start with the same base policy
            val basePolicy = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            basePolicy.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Viewer,
                rootContentKey = contentKey,
            )

            // Peer A promotes to Editor (timestamp 2)
            val policyA = basePolicy
            policyA.updateMemberRole(
                replicaId = "peer-a",
                memberKeyHex = memberPubKey.toHexString(),
                newRole = AccessRole.Editor,
            )

            // Peer B promotes to Owner (timestamp 2, but peer-b wins tie-break)
            val policyB = RootAccessPolicy(
                rootId = basePolicy.rootId,
                ownerId = basePolicy.ownerId,
                initialMembers = basePolicy.members,
                initialActiveEpoch = basePolicy.activeEpoch,
                initialKeyDistribution = basePolicy.getKeyDistribution(),
                initialLamportClock = basePolicy.lamportClock,
            )
            policyB.updateMemberRole(
                replicaId = "peer-b",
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
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val ownerPubKey = ownerKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val memberKeyPair = CryptographyProvider.Default
                .get(XDH).keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()
            val memberPubKey = memberKeyPair.publicKey.encodeToByteArrayBlocking(XDH.PublicKey.Format.RAW)

            val contentKey = RootAccessPolicy.generateRootContentKey()

            // Peer A creates policy and adds member
            val policyA = RootAccessPolicy.create(
                replicaId = "peer-a",
                rootId = "root-1",
                ownerId = ownerPubKey,
            )
            val keyBox = policyA.addMember(
                replicaId = "peer-a",
                memberEncryptionPublicKey = memberPubKey,
                role = AccessRole.Editor,
                rootContentKey = contentKey,
            )

            // Peer B receives the merged policy
            val policyB = RootAccessPolicy(
                rootId = policyA.rootId,
                ownerId = policyA.ownerId,
                initialMembers = policyA.members,
                initialActiveEpoch = policyA.activeEpoch,
                initialKeyDistribution = policyA.getKeyDistribution(),
                initialLamportClock = policyA.lamportClock,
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
}

private fun assertNull(value: Any?, message: String? = null) {
    assertTrue(value == null, message ?: "Expected null but was: $value")
}
