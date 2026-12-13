package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.seal.SealedBox

val KuiltIdentityIntegrationTest by testSuite {
    test("Kuilt identity InMemoryDeviceKeyStore generates device keys") {
        val keyStore = InMemoryDeviceKeyStore()
        val deviceKey = keyStore.deviceKey()
        assertNotNull(deviceKey.id.value)
        assertEquals(deviceKey.id, keyStore.deviceKey().id)

        val data = "test-payload".encodeToByteArray()
        val sig = deviceKey.signApp("lava.commit.v1", data)
        kotlin.test.assertTrue(deviceKey.id.verifyApp("lava.commit.v1", data, sig))
        val didKey = deviceKey.id
        val parsedDidKey = DidKey.parse(didKey.value)
        assertEquals(didKey, parsedDidKey)

        val hasher = dev.whyoleg.cryptography.CryptographyProvider.Default.get(dev.whyoleg.cryptography.algorithms.SHA256).hasher()
        val hash = hasher.hash(didKey.value.encodeToByteArray())
        val replicaId = us.tractat.kuilt.crdt.ReplicaId(hash.toHexString().take(16).lowercase())
        assertEquals(16, replicaId.value.length)
    }

    test("Kuilt seal SealedBox seals and opens payloads") {
        val recipient = SealPrivateKey.generate()
        val pkcs8 = recipient.encodePkcs8()
        val decodedPriv = SealPrivateKey.decodePkcs8(pkcs8)
        val pubBytes = recipient.publicKey.encoded()
        val decodedPub = SealPublicKey.decode(pubBytes)
        assertEquals(recipient.publicKey, decodedPub)

        val payload = "hello-lava-identity".encodeToByteArray()
        val ad = byteArrayOf(1, 2, 3)
        val sealed = SealedBox.seal(decodedPub, payload, ad)
        val opened = SealedBox.open(decodedPriv, sealed, ad)
        assertEquals("hello-lava-identity", opened.decodeToString())
    }

    test("Kuilt RevocationList handles in-memory revocations") {
        val revocations = RevocationList.inMemory()
        assertNotNull(revocations)
        val keyStore = InMemoryDeviceKeyStore()
        val didKey = keyStore.deviceKey().id
        revocations.revoke(didKey, 1000L)
        assertEquals(1000L, revocations.notBefore(didKey))
    }
}
