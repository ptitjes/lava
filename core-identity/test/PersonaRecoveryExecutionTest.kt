package io.github.ptitjes.lava.core.identity

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.KeyScheme
import us.tractat.kuilt.identity.PersonaGraph
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.identity.asStatementSigner
import us.tractat.kuilt.identity.endorseAsRecovery
import us.tractat.kuilt.identity.merge
import us.tractat.kuilt.identity.test.TestOnlyKeyScheme
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(TestOnlyKeyScheme::class, IdentityInternalApi::class)
class PersonaRecoveryExecutionTest {

    @Test
    fun recoversPersonaOntoReplacementDeviceWithPhraseAndBundle() = kotlinx.coroutines.test.runTest {
        // Step 1: Mint Persona on primary device
        val primaryKeyStore = InMemoryDeviceKeyStore()
        val primaryDurableStore = InMemoryDurableStore()
        val primaryPersonaStore = PersonaStore.open(primaryDurableStore, primaryKeyStore)

        val recoveryPhrase = RecoveryPhrase.generate()
        val recoverySource = RecoveryKeySource { salt ->
            recoveryPhrase.deriveRecordedRecovery(salt)
        }

        val primaryPersona = primaryPersonaStore.mint(
            random = Random(12345),
            recovery = listOf(recoverySource),
        )

        val primaryGraph = primaryPersonaStore.graph(primaryPersona.id)
        assertNotNull(primaryGraph)
        assertTrue(primaryGraph.isValid(primaryPersona.key.id))

        // Export non-secret Inception Bundle
        val inceptionStatement = primaryGraph.statements.filterIsInstance<Inception>().first()
        val bundle = InceptionBundle.of(inceptionStatement)

        // Step 2: Loss of primary device -> Replacement device recovery
        val replacementKeyStore = InMemoryDeviceKeyStore()
        val replacementDurableStore = InMemoryDurableStore()
        val replacementPersonaStore = PersonaStore.open(replacementDurableStore, replacementKeyStore)

        // Parse Inception Bundle
        val parsedBundle = InceptionBundle.parse(bundle.toText())
        val recoveredInception = parsedBundle.toInception()
        val personaId = recoveredInception.persona
        assertEquals(primaryPersona.id, personaId)

        // Build base graph from inception
        val baseGraph = checkNotNull(PersonaGraph.of(recoveredInception, KeyScheme.P256))

        // Derive P-256 recovery key from 24-word phrase and inception salt
        val recoveryKey = recoveryPhrase.deriveP256DeviceKey(parsedBundle.salt)
        val recoverySigner = recoveryKey.asStatementSigner()

        // Create new replacement device key
        val replacementDeviceKey = replacementKeyStore.newPersonaKey()
        val replacementSealingKey = PersonaSealingKey(replacementKeyStore.deviceKey().id.compressedPoint())

        // Endorse replacement device key via recovery
        val endorsementWrite = baseGraph.endorseAsRecovery(
            by = recoverySigner,
            key = replacementDeviceKey.id,
            sealingKey = replacementSealingKey,
            rank = DeviceRank.Trusted,
            recoveryIndex = emptyList(),
        )

        assertTrue(endorsementWrite is PersonaWrite.Written<*>)
        val endorsedGraph = baseGraph.merge(listOf(endorsementWrite.statement), KeyScheme.P256).graph

        // Adopt replacement device key into replacement store
        val stored = replacementPersonaStore.adopt(replacementDeviceKey, endorsedGraph)
        assertNotNull(stored)

        val recoveredGraph = replacementPersonaStore.graph(personaId)
        assertNotNull(recoveredGraph)
        assertTrue(recoveredGraph.isValid(replacementDeviceKey.id))
        assertEquals(personaId, recoveredGraph.persona)

        // Step 3: Revoke old primary device key via recovery
        val revokeWrite = replacementPersonaStore.revokeAsRecovery(
            persona = personaId,
            by = recoverySigner,
            key = primaryPersona.key.id,
        )
        assertTrue(revokeWrite is us.tractat.kuilt.identity.RevocationOutcome.Revoked)

        val graphAfterRevocation = replacementPersonaStore.graph(personaId)
        assertNotNull(graphAfterRevocation)
        assertFalse(graphAfterRevocation.isValid(primaryPersona.key.id))
        assertTrue(graphAfterRevocation.isValid(replacementDeviceKey.id))

        // Step 4: Retire Persona via recovery
        val retireWrite = replacementPersonaStore.retireAsRecovery(
            persona = personaId,
            by = recoverySigner,
        )
        assertTrue(retireWrite is us.tractat.kuilt.identity.RetirementOutcome.Retired)

        val finalGraph = replacementPersonaStore.graph(personaId)
        assertNotNull(finalGraph)
        assertTrue(finalGraph.isRetired)
        assertFalse(finalGraph.isValid(replacementDeviceKey.id))
    }

    @Test
    fun collaboratorExportsPublicPersonaFromPersonaCacheToRescueReplacementDevice() =
        kotlinx.coroutines.test.runTest {
            // Alice mints her Persona with a 24-word RecoveryPhrase and shares her ContactCard with Bob
            val aliceStore = InMemoryDurableStore()
            val aliceIdentityStore = LavaIdentityStore(aliceStore)
            val alicePhrase = RecoveryPhrase.generate()
            val (alicePersona, aliceBundle) = aliceIdentityStore.mintPersona(alicePhrase)
            val aliceAnnouncement = checkNotNull(aliceIdentityStore.getDeviceSealAnnouncement())
            val aliceCard =
                ContactCard.of(
                    personaId = alicePersona.id,
                    inception = aliceBundle.toInception(),
                    displayName = "Alice",
                    activeDeviceSealAnnouncements = listOf(aliceAnnouncement),
                )

            // Bob imports Alice's ContactCard into his ContactStore (pre-seeding Bob's PersonaCache)
            val bobStore = InMemoryDurableStore()
            val bobIdentityStore = LavaIdentityStore(bobStore)
            val bobContactStore = LavaContactStore(bobStore, bobIdentityStore)
            bobContactStore.addContact(aliceCard)

            // Bob executes "Export Contact's Public Persona" backed by PersonaCache
            val exportedBundle = bobContactStore.exportContactPublicPersona(aliceCard.personaId)
            assertNotNull(exportedBundle)
            assertEquals(alicePersona.id.value, exportedBundle.personaId)

            // Alice loses her Inception bundle and only has her 24-word RecoveryPhrase + Bob's export
            val replacementStore = InMemoryDurableStore()
            val replacementIdentityStore = LavaIdentityStore(replacementStore)
            val parsedFromQr = InceptionBundle.parse(exportedBundle.toQrString())
            val recoveredPersona =
                replacementIdentityStore.restorePersona(
                    recoveryPhrase = alicePhrase,
                    inceptionBundle = parsedFromQr,
                    deviceName = "Alice's Replacement Phone",
                )

            assertEquals(alicePersona.id, recoveredPersona.id)
            val recoveredGraph =
                replacementIdentityStore.getPersonaStore().graph(recoveredPersona.id)
            assertNotNull(recoveredGraph)
            assertTrue(recoveredGraph.isValid(recoveredPersona.key.id))

            aliceIdentityStore.close()
            bobContactStore.close()
            bobIdentityStore.close()
            replacementIdentityStore.close()
        }
}
