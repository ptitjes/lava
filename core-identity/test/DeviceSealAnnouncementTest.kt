package io.github.ptitjes.lava.core.identity

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakeKeyStore
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(TestOnlyKeyScheme::class)
class DeviceSealAnnouncementTest {

    @Test
    fun signsAndVerifiesDeviceSealAnnouncement() = kotlinx.coroutines.test.runTest {
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val durableStore = InMemoryDurableStore()
        val personaStore = PersonaStore.open(durableStore, deviceKeyStore)

        val phrase = RecoveryPhrase.generate()
        val recoverySource = RecoveryKeySource { salt ->
            phrase.deriveRecordedRecovery(salt)
        }

        val persona = personaStore.mint(
            random = Random(42),
            recovery = listOf(recoverySource),
        )

        val sealPrivateKey = SealPrivateKey.generate()

        val announcement = DeviceSealAnnouncement.create(
            deviceKey = persona.key,
            personaId = persona.id,
            sealPublicKey = sealPrivateKey.publicKey,
            friendlyName = "Didier's Laptop",
        )

        val graph = personaStore.graph(persona.id)
        assertNotNull(graph)
        val cache = fakePersonaCache()
        cache.merge(persona = persona.id, statements = graph.statements, presenterAdmitted = true, now = 0L)

        assertTrue(announcement.verify(graph = graph))
        assertTrue(announcement.verify(cache = cache))

        // Tampered payload fails verification
        val tampered = announcement.copy(
            payload = announcement.payload.copy(friendlyName = "Hacker's Device"),
        )
        assertFalse(tampered.verify(graph = graph))

        // Inception Bundle export and parse
        val inceptionStatement = graph.statements.filterIsInstance<us.tractat.kuilt.identity.Inception>().first()
        val bundle = InceptionBundle.of(inceptionStatement)
        val parsedBundle = InceptionBundle.parse(bundle.toText())
        assertEquals(bundle.personaId, parsedBundle.personaId)
        assertEquals(bundle.wireHex, parsedBundle.wireHex)
        assertEquals(inceptionStatement.salt.toHexString(), parsedBundle.salt.toHexString())

        val qrBundle = InceptionBundle.parse(bundle.toQrString())
        assertEquals(bundle.personaId, qrBundle.personaId)
        assertEquals(bundle.wireHex, qrBundle.wireHex)
    }
}
