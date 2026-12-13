package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealedBox

val KuiltIdentityIntegrationTest by testSuite {
    test("Kuilt identity InMemoryDeviceKeyStore generates device keys") {
        val keyStore = InMemoryDeviceKeyStore()
        val deviceKey = keyStore.deviceKey()
        assertNotNull(deviceKey.id.value)
        assertTrue(deviceKey.id.value.startsWith("did:key:"))
        assertEquals(deviceKey.id, keyStore.deviceKey().id)

        @OptIn(IdentityInternalApi::class)
        val data = "test data".encodeToByteArray()
        @OptIn(IdentityInternalApi::class)
        val signature = deviceKey.sign(data)
        val verified = deviceKey.id.verify(data, signature)
        assertTrue(verified)

        val wrongData = "wrong data".encodeToByteArray()
        val wrongVerified = deviceKey.id.verify(wrongData, signature)
        assertFalse(wrongVerified)

        val point = deviceKey.id.compressedPoint()
        assertNotNull(point)
        assertTrue(point.isNotEmpty())
    }

    test("Kuilt seal SealedBox seals and opens payloads") {
        val recipient = SealPrivateKey.generate()
        val payload = "hello-lava-identity".encodeToByteArray()
        val ad = byteArrayOf(1, 2, 3)
        val sealed = SealedBox.seal(recipient.publicKey, payload, ad)
        val opened = SealedBox.open(recipient, sealed, ad)
        assertEquals("hello-lava-identity", opened.decodeToString())
    }

    test("Kuilt RevocationList handles in-memory revocations") {
        val revocations = RevocationList.inMemory()
        assertNotNull(revocations)

        val keyStore = InMemoryDeviceKeyStore()
        val deviceKey = keyStore.deviceKey()

        assertNull(revocations.notBefore(deviceKey.id))

        val revokeTime = 1_700_000_000_000L
        revocations.revoke(deviceKey.id, revokeTime)

        assertEquals(revokeTime, revocations.notBefore(deviceKey.id))
    }
}
