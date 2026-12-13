package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealedBox

val KuiltIdentityIntegrationTest by testSuite {
    test("Kuilt identity InMemoryDeviceKeyStore generates device keys") {
        val keyStore = InMemoryDeviceKeyStore()
        val deviceKey = keyStore.deviceKey()
        assertNotNull(deviceKey.id.value)
        assertEquals(deviceKey.id, keyStore.deviceKey().id)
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
    }
}
