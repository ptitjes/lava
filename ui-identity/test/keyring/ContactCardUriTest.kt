package io.github.ptitjes.lava.keyring

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.contracts.generateContactCardUri
import io.github.ptitjes.lava.ui.contracts.parseContactCardUri
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val ContactCardUriTest by testSuite {
    testSuite("Contact Card URI parsing and generation") {
        test("generates and parses contact card URIs deterministically.") {
            val uri =
                generateContactCardUri(
                    userId = "user-alice",
                    displayName = "Alice Wonderland",
                    masterPublicKeyHex = "0102030405060708090a0b0c0d0e0f10",
                    encryptionPublicKeyHex = "1122334455667788",
                    rendezvousHint = "ws://192.168.1.1:8080",
                )

            assertEquals(
                "lava:user?id=user-alice&name=Alice%20Wonderland&key=0102030405060708090a0b0c0d0e0f10&enc=1122334455667788&rendezvous=ws://192.168.1.1:8080",
                uri,
            )

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals("user-alice", parsed.userId)
            assertEquals("Alice Wonderland", parsed.displayName)
            assertEquals("0102030405060708090a0b0c0d0e0f10", parsed.masterPublicKeyHex)
            assertEquals("1122334455667788", parsed.encryptionPublicKeyHex)
            assertEquals("ws://192.168.1.1:8080", parsed.rendezvousHint)

            // Invalid URI parsing returns null
            assertNull(parseContactCardUri("invalid:uri"))
            assertNull(parseContactCardUri("lava:other?id=123"))

            // Fingerprint formatting
            assertEquals(
                "0102-0304-0506-0708",
                formatFingerprint("0102030405060708090a0b0c0d0e0f10"),
            )
            assertEquals("0000-0000-0000-0000", formatFingerprint(""))
        }
    }
}
