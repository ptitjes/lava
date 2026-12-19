package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.test.FakeKeyScheme
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.identity.test.fakeKeyStore
import us.tractat.kuilt.identity.test.fakePersonaCache
import us.tractat.kuilt.identity.test.fakePersonaKeyStore
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(TestOnlyKeyScheme::class)
val DeviceSealAnnouncementTest by testSuite {

    test("signs and verifies DeviceSealAnnouncement against PersonaGraph and PersonaCache.") {
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val durableStore = InMemoryDurableStore()
        val personaStore = PersonaStore.open(durableStore, deviceKeyStore)

        val phrase = RecoveryPhrase.generate()
        val recoverySource = RecoveryKeySource { salt -> phrase.deriveRecordedRecovery(salt) }

        val persona =
            personaStore.mint(
                random = Random(42),
                recovery = listOf(recoverySource),
            )

        val sealPrivateKey = SealPrivateKey.generate()

        val announcement =
            DeviceSealAnnouncement.create(
                deviceKey = persona.key,
                personaId = persona.id,
                sealPublicKey = sealPrivateKey.publicKey,
                friendlyName = "Didier's Laptop",
            )

        val graph = personaStore.graph(persona.id)
        assertNotNull(graph)
        val cache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
        cache.merge(
            persona = persona.id,
            statements = graph.statements,
            presenterAdmitted = true,
            now = 0L,
        )

        assertTrue(announcement.verify(graph = graph))
        assertTrue(announcement.verify(cache = cache))
        assertFalse(
            announcement.verify(),
            "Verify must fail closed when neither graph nor cache is supplied",
        )

        // Tampered payload fails verification
        val tampered =
            announcement.copy(
                payload = announcement.payload.copy(friendlyName = "Hacker's Device"),
            )
        assertFalse(tampered.verify(graph = graph))

        // Inception Bundle export and parse (toJson, toText, toQrString)
        val inceptionStatement = graph.statements.filterIsInstance<Inception>().first()
        val bundle = InceptionBundle.of(inceptionStatement)
        val parsedFromJson = InceptionBundle.parse(bundle.toJson())
        assertEquals(bundle.personaId, parsedFromJson.personaId)
        assertEquals(bundle.wireHex, parsedFromJson.wireHex)
        assertEquals(inceptionStatement.salt.toHexString(), parsedFromJson.salt.toHexString())

        val parsedBundle = InceptionBundle.parse(bundle.toText())
        assertEquals(bundle.personaId, parsedBundle.personaId)

        val qrBundle = InceptionBundle.parse(bundle.toQrString())
        assertEquals(bundle.personaId, qrBundle.personaId)
        assertEquals(bundle.wireHex, qrBundle.wireHex)
    }

    test("rejects signature created under a wrong domain context.") {
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val personaStore = PersonaStore.open(InMemoryDurableStore(), deviceKeyStore)
        val persona = personaStore.mint(random = Random(77))
        val sealPrivateKey = SealPrivateKey.generate()

        val payload =
            DeviceSealAnnouncementPayload(
                personaId = persona.id.value,
                deviceDidKey = persona.key.id.value,
                sealPublicKeyHex = sealPrivateKey.publicKey.encoded().toHexString(),
                friendlyName = "Context-Checked Laptop",
                issuedAtMillis = 123456L,
            )
        val wrongContextSig = persona.key.signApp("lava.wrong-context.v1", payload.toSignedBytes())
        val wrongContextAnnouncement =
            DeviceSealAnnouncement(
                payload = payload,
                signatureHex = wrongContextSig.toHexString(),
            )

        val graph = assertNotNull(personaStore.graph(persona.id))
        val cache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
        cache.merge(
            persona = persona.id,
            statements = graph.statements,
            presenterAdmitted = true,
            now = 0L,
        )

        assertFalse(
            wrongContextAnnouncement.verify(graph = graph),
            "Signature signed under wrong domain context must fail against PersonaGraph",
        )
        assertFalse(
            wrongContextAnnouncement.verify(cache = cache),
            "Signature signed under wrong domain context must fail against PersonaCache",
        )
    }

    test("supports kuilt-identity-test fakes for PersonaStore/PersonaCache graph lifecycle and fails closed on non-P256 seal verification.") {
        val scheme = FakeKeyScheme(Random(99))
        val primaryKeyStore = fakePersonaKeyStore(scheme)
        val secondaryKeyStore = fakeKeyStore(1, scheme)
        val personaStore = PersonaStore.open(InMemoryDurableStore(), primaryKeyStore)
        val cache = fakePersonaCache(bound = 64, scheme = scheme)

        val persona = personaStore.mint(random = Random(99))
        val secKey = secondaryKeyStore.newPersonaKey()
        personaStore.endorse(
            persona = persona.id,
            by = persona.key,
            key = secKey.id,
            sealingKey = PersonaSealingKey(secKey.sealingKey.compressedPoint()),
            rank = DeviceRank.Trusted,
        )
        val graph = assertNotNull(personaStore.graph(persona.id))
        val merge =
            assertNotNull(
                cache.merge(
                    persona = persona.id,
                    statements = graph.statements,
                    presenterAdmitted = true,
                    now = 1L,
                ),
            )
        assertTrue(merge.refused.isEmpty())
        assertTrue(assertNotNull(cache.graph(persona.id)).isValid(secKey.id))

        val fullBundle = InceptionBundle.of(graph)
        val parsedFull = InceptionBundle.parse(fullBundle.toQrString())
        assertEquals(graph.statements.size, parsedFull.toStatements().size)

        val fakeAnnouncement =
            DeviceSealAnnouncement.create(
                deviceKey = secKey,
                personaId = persona.id,
                sealPublicKey = SealPrivateKey.generate().publicKey,
                friendlyName = "Fake Device",
            )
        assertFalse(
            fakeAnnouncement.verify(graph = graph, cache = cache),
            "DeviceSealAnnouncement.verify enforces real P-256 curve/ECDSA verification",
        )
    }
}
