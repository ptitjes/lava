package io.github.ptitjes.lava.keyring

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.ui.contracts.formatFingerprint
import io.github.ptitjes.lava.ui.contracts.generateContactCardUri
import io.github.ptitjes.lava.ui.contracts.parseContactCardUri
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore

val ContactCardUriTest by testSuite {
    testSuite("Contact Card URI parsing and generation") {
        test("generates and parses contact card URIs deterministically.") {
            val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
            val persona = personaStore.mint(random = kotlin.random.Random(7))
            val inception = checkNotNull(personaStore.graph(persona.id))
                .statements
                .filterIsInstance<Inception>()
                .first()
            val sealKey = SealPrivateKey.generate().publicKey
            val announcement =
                DeviceSealAnnouncement.create(
                    deviceKey = persona.key,
                    personaId = persona.id,
                    sealPublicKey = sealKey,
                    friendlyName = "Alice Laptop",
                )

            val uri =
                generateContactCardUri(
                    personaId = persona.id,
                    inception = inception,
                    displayName = "Alice Wonderland",
                    activeDeviceSealAnnouncements = listOf(announcement),
                    rendezvousHint = "ws://192.168.1.1:8080",
                )

            val parsed = parseContactCardUri(uri)
            assertNotNull(parsed)
            assertEquals(persona.id.value, parsed.personaId)
            assertEquals("Alice Wonderland", parsed.displayName)
            assertEquals(inception.wire.toHexString(), parsed.compactInceptionHex)
            assertEquals(listOf(announcement), parsed.activeDeviceSealAnnouncements)
            assertEquals("ws://192.168.1.1:8080", parsed.rendezvousHint)

            // Invalid URI parsing returns null
            assertNull(parseContactCardUri("invalid:uri"))
            assertNull(parseContactCardUri("lava:other?id=123"))

            // Fingerprint formatting
            assertEquals(
                "0102-0304-0506-0708",
                formatFingerprint("0102030405060708090a0b0c0d0e0f10"),
            )
            assertEquals(
                "0102-0304-0506-0708",
                formatFingerprint("persona:0102030405060708090a0b0c0d0e0f10"),
            )
            assertEquals("0000-0000-0000-0000", formatFingerprint(""))
        }
    }
}
