package io.github.ptitjes.lava.core.identity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.asStatementSigner
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp

class P256RecoveryTest {

    @Test
    fun derivesDeterministicP256KeyFromPhraseAndSalt() = kotlinx.coroutines.test.runTest {
        val phrase = RecoveryPhrase.generate()
        val salt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)

        val key1 = phrase.deriveP256DeviceKey(salt)
        val key2 = phrase.deriveP256DeviceKey(salt)

        assertEquals(key1.id, key2.id)

        val recovery1 = phrase.deriveRecordedRecovery(salt)
        val recovery2 = phrase.deriveRecordedRecovery(salt)
        assertEquals(recovery1.method, recovery2.method)
        assertEquals(key1.id, recovery1.method)

        // Verify that signing and app verification works with the derived key
        val payload = "test-recovery-payload".encodeToByteArray()
        val signature = key1.signApp("lava.recovery.v1", payload)
        assertTrue(key1.id.verifyApp("lava.recovery.v1", payload, signature))

        // Different salt yields different key
        val differentSalt = byteArrayOf(16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1)
        val key3 = phrase.deriveP256DeviceKey(differentSalt)
        assertNotEquals(key1.id, key3.id)
    }
}
