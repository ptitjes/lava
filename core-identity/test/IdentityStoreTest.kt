package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaDeviceKey
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.identity.PersonaWrite
import us.tractat.kuilt.identity.SignatureKind
import us.tractat.kuilt.identity.SignedNext
import us.tractat.kuilt.identity.StatementHash
import us.tractat.kuilt.identity.StatementSignature
import us.tractat.kuilt.identity.endorse
import us.tractat.kuilt.identity.revoke
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey

val IdentityStoreTest by testSuite {

    testSuite("IdentityStore initialization and bootstrapping") {
        test("reports no persisted identity on a fresh store without bootstrapping one.") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)

            assertFalse(identityStore.hasPersistedIdentity())
            assertFalse(IdentityStore.hasPersistedIdentity(store))
            assertEquals(null, identityStore.identityState.value)

            identityStore.getOrCreateIdentity()
            assertTrue(identityStore.hasPersistedIdentity())
            assertTrue(IdentityStore.hasPersistedIdentity(store))

            identityStore.close()
        }

        test("generates and persists fresh identity and device keys on first access") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)

            val identityState = identityStore.getOrCreateIdentity()
            assertNotNull(identityState.userId)
            assertTrue(identityState.userId.startsWith("persona:"))
            assertNotNull(identityState.deviceSigningPublicKeyHex)
            assertNotNull(identityState.deviceEncryptionPublicKeyHex)

            val peerId = identityStore.getPeerId()
            assertTrue(peerId.startsWith("peer-${identityState.userId.take(8)}"))

            // Verify written to durable store
            val self = store.read(LavaIdentityStore.Companion.SelfIdentityKey)
            assertNotNull(self)

            identityStore.close()
        }

        test("reloads existing Persona identity and sync secret across store restart") {
            val store = InMemoryDurableStore()
            val deviceKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val identityStore1 = LavaIdentityStore(store, deviceKeyStore)
            val state1 = identityStore1.getOrCreateIdentity()
            val peerId1 = identityStore1.getPeerId()
            val secret1 = identityStore1.getPersonalSyncSecret()
            assertEquals(32, secret1.size)
            identityStore1.close()

            val identityStore2 = LavaIdentityStore(store, deviceKeyStore)
            val state2 = identityStore2.getOrCreateIdentity()
            val peerId2 = identityStore2.getPeerId()
            val secret2 = identityStore2.getPersonalSyncSecret()

            assertEquals(state1.userId, state2.userId)
            assertEquals(state1.deviceSigningPublicKeyHex, state2.deviceSigningPublicKeyHex)
            assertEquals(peerId1, peerId2)
            assertTrue(secret1.contentEquals(secret2))

            identityStore2.close()
        }
    }

    testSuite("Personal sync secret") {
        test("sets and gets personal sync secret") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)

            val customSecret = ByteArray(32) { (it + 7).toByte() }
            identityStore.setPersonalSyncSecret(customSecret)

            val readSecret = identityStore.getPersonalSyncSecret()
            assertTrue(customSecret.contentEquals(readSecret))

            identityStore.close()
        }
    }

    testSuite("Recovery phrase restoration") {
        test("restores exact Persona with fresh DeviceKey and persists across restart") {
            val originalStore = InMemoryDurableStore()
            val originalIdentityStore = LavaIdentityStore(originalStore)
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 1).toByte() })
            originalIdentityStore.mintPersona(recoveryPhrase)
            val originalState = originalIdentityStore.getOrCreateIdentity()
            originalIdentityStore.close()

            val store = InMemoryDurableStore()
            val deviceKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val identityStore1 = LavaIdentityStore(store, deviceKeyStore)
            val initialState = identityStore1.getOrCreateIdentity()

            val restoredState = identityStore1.restoreFromRecoveryPhrase(recoveryPhrase.phrase)

            assertTrue(restoredState.userId.startsWith("persona:"))
            assertEquals(initialState.deviceSigningPublicKeyHex, restoredState.deviceSigningPublicKeyHex)
            assertNotEquals(initialState.deviceEncryptionPublicKeyHex, restoredState.deviceEncryptionPublicKeyHex)
            identityStore1.close()

            // Reopen store and verify restored identity state persists
            val identityStore2 = LavaIdentityStore(store, deviceKeyStore)
            val persistedState = identityStore2.getOrCreateIdentity()
            assertEquals(restoredState.userId, persistedState.userId)
            assertEquals(restoredState.deviceSigningPublicKeyHex, persistedState.deviceSigningPublicKeyHex)
            assertEquals(restoredState.deviceEncryptionPublicKeyHex, persistedState.deviceEncryptionPublicKeyHex)
            identityStore2.close()
        }

        test("rejects invalid recovery phrase without modifying stored identity") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val originalState = identityStore.getOrCreateIdentity()

            assertFailsWith<RecoveryPhraseException> {
                identityStore.restoreFromRecoveryPhrase("invalid phrase with wrong word count")
            }

            val currentState = identityStore.getOrCreateIdentity()
            assertEquals(originalState, currentState)
            identityStore.close()
        }
    }

    testSuite("PersonaGraph merge and anomaly persistence") {
        test("detects unexpected endorsement, persists across restart, and supports acknowledgement.") {
            val store1 = InMemoryDurableStore()
            val keyStore1 = InMemoryDeviceKeyStore()
            val idStore1 = LavaIdentityStore(store1, keyStore1)
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 11).toByte() })
            val (persona1, _) = idStore1.mintPersona(recoveryPhrase, "Device One")

            // Endorse Device 2 from Device 1
            val store2 = InMemoryDurableStore()
            val keyStore2 = InMemoryDeviceKeyStore()
            val idStore2 = LavaIdentityStore(store2, keyStore2)
            val dev2Key = idStore2.getOrCreatePairingDeviceKey()
            val dev2Seal = us.tractat.kuilt.seal.SealPrivateKey.generate()
            val endorse2 =
                idStore1.getPersonaStore().endorse(
                    persona = persona1.id,
                    by = persona1.key,
                    key = dev2Key.id,
                    sealingKey = dev2Key.sealingKey,
                    rank = DeviceRank.Trusted,
                )
            assertIs<PersonaWrite.Written<*>>(endorse2)

            val wiresHex = idStore1.exportLocalPersonaStatements().map { it.toHexString() }
            assertTrue(
                idStore2.adoptPairedPersona(
                    personaKey = dev2Key,
                    statementsWireHex = wiresHex,
                    sealPrivateKey = dev2Seal,
                    friendlyName = "Device Two",
                    personalSyncSecret = ByteArray(32) { 1 },
                ),
            )
            // Adopting paired persona should not create an unexpected-endorsement alert on Device 2
            assertTrue(idStore2.personaAnomalies.value.isEmpty())

            // Device 2 endorses Device 3
            val keyStore3 = InMemoryDeviceKeyStore()
            val dev3Key = keyStore3.newPersonaKey()
            val endorse3 =
                idStore2.getPersonaStore().endorse(
                    persona = persona1.id,
                    by = dev2Key,
                    key = dev3Key.id,
                    sealingKey = dev3Key.sealingKey,
                    rank = DeviceRank.Trusted,
                )
            assertIs<PersonaWrite.Written<*>>(endorse3)

            // Device 1 merges statements exported by Device 2 -> detects UNEXPECTED_ENDORSEMENT
            val fromDevice2 = idStore2.exportLocalPersonaStatements()
            val mergeResult = idStore1.mergePersonaStatements(fromDevice2)
            assertNotNull(mergeResult)
            assertTrue(mergeResult.graph.isValid(dev3Key.id))

            val anomalies = idStore1.personaAnomalies.value
            assertEquals(1, anomalies.size)
            val anomaly = anomalies.first()
            assertEquals(PersonaAnomalyKind.UNEXPECTED_ENDORSEMENT, anomaly.kind)
            assertEquals(dev3Key.id.value, anomaly.deviceDidKey)
            assertEquals(dev2Key.id.value, anomaly.proposerDidKey)
            assertFalse(anomaly.acknowledged)

            // Re-merging same statements does not duplicate anomaly
            idStore1.mergePersonaStatements(fromDevice2)
            assertEquals(1, idStore1.personaAnomalies.value.size)

            idStore1.close()

            // Reopen store1 and confirm anomaly persisted across restart
            val idStore1Reopened = LavaIdentityStore(store1, keyStore1)
            val reloadedAnomalies = idStore1Reopened.personaAnomalies.first { it.isNotEmpty() }
            assertEquals(1, reloadedAnomalies.size)
            assertEquals(anomaly.id, reloadedAnomalies.first().id)

            // Acknowledge anomaly and verify it disappears from active anomalies across restart
            idStore1Reopened.acknowledgePersonaAnomaly(anomaly.id)
            assertTrue(idStore1Reopened.personaAnomalies.value.isEmpty())
            idStore1Reopened.close()

            val idStore1AfterAck = LavaIdentityStore(store1, keyStore1)
            idStore1AfterAck.getOrCreateIdentity()
            assertTrue(idStore1AfterAck.personaAnomalies.value.isEmpty())

            idStore1AfterAck.close()
            idStore2.close()
        }

        @OptIn(IdentityInternalApi::class)
        test("detects concurrent chain fork, persists across restart, and auto-resolves on revocation.") {
            val store1 = InMemoryDurableStore()
            val keyStore1 = InMemoryDeviceKeyStore()
            val idStore1 = LavaIdentityStore(store1, keyStore1)
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 21).toByte() })
            val (persona1, _) = idStore1.mintPersona(recoveryPhrase, "Primary")

            val keyStore2 = InMemoryDeviceKeyStore()
            val dev2Key = keyStore2.newPersonaKey()
            val endorse2 =
                idStore1.getPersonaStore().endorse(
                    persona = persona1.id,
                    by = persona1.key,
                    key = dev2Key.id,
                    sealingKey = dev2Key.sealingKey,
                    rank = DeviceRank.Trusted,
                )
            assertIs<PersonaWrite.Written<*>>(endorse2)
            val baseGraph = checkNotNull(idStore1.getPersonaStore().graph(persona1.id))

            // Sign two conflicting statements with dev2Key at the same dot (seq = 1, prev = null):
            // one endorses a new device, while the conflicting branch attempts to revoke primary.
            val rogueKeyA = InMemoryDeviceKeyStore().newPersonaKey()

            val forkKeyA = ForkingTestPersonaKey(dev2Key)
            val forkKeyB = ForkingTestPersonaKey(dev2Key)

            val writeA =
                baseGraph.endorse(
                    by = forkKeyA,
                    key = rogueKeyA.id,
                    sealingKey = PersonaSealingKey(rogueKeyA.sealingKey.compressedPoint()),
                    rank = DeviceRank.Trusted,
                    recoveryIndex = emptyList(),
                )
            val writeB =
                baseGraph.revoke(
                    by = forkKeyB,
                    key = persona1.key.id,
                )
            assertIs<PersonaWrite.Written<*>>(writeA)
            assertIs<PersonaWrite.Written<*>>(writeB)

            val merge = idStore1.mergePersonaStatements(listOf(writeA.statement.wire, writeB.statement.wire))
            assertNotNull(merge)
            assertEquals(1, merge.newForks.size)

            val activeAnomalies = idStore1.personaAnomalies.value
            assertTrue(activeAnomalies.any { it.kind == PersonaAnomalyKind.FORK && it.deviceDidKey == dev2Key.id.value })

            idStore1.close()

            // Reopen and verify fork alert survives restart
            val idStore1Reopened = LavaIdentityStore(store1, keyStore1)
            val reloaded = idStore1Reopened.personaAnomalies.first { it.isNotEmpty() }
            assertTrue(reloaded.any { it.kind == PersonaAnomalyKind.FORK && it.deviceDidKey == dev2Key.id.value })

            // Revoking the forked device key auto-resolves the anomalies associated with it
            val revokeResult = idStore1Reopened.revokeDeviceWithOutcome(dev2Key.id.value)
            assertIs<DeviceRevocationResult.Revoked>(revokeResult)
            assertTrue(
                idStore1Reopened.personaAnomalies.value.none {
                    it.deviceDidKey == dev2Key.id.value || it.proposerDidKey == dev2Key.id.value
                },
            )
            val graphAfterRevoke = checkNotNull(idStore1Reopened.personaGraph.value)
            assertFalse(graphAfterRevoke.isValid(dev2Key.id))

            idStore1Reopened.close()
        }
    }

    testSuite("Legacy 0.7.8 and invalid stored identity handling") {
        test("treats legacy 0.7.8 self.json payload as absent and bootstraps cleanly") {
            val store = InMemoryDurableStore()
            val legacyJson =
                """
                {
                  "peerId": "peer-legacy",
                  "masterPrivateKeyHex": "aa",
                  "masterPublicKeyHex": "bb",
                  "deviceSigningPrivateKeyHex": "cc",
                  "deviceSigningPublicKeyHex": "dd",
                  "deviceEncryptionPrivateKeyHex": "ee",
                  "deviceEncryptionPublicKeyHex": "ff"
                }
                """.trimIndent()
            store.write(StoreKey("identity/self.json"), legacyJson.encodeToByteArray())

            assertFalse(IdentityStore.hasPersistedIdentity(store))
            assertNull(IdentityStore.getPersistedPeerId(store))

            val identityStore = LavaIdentityStore(store)
            assertFalse(identityStore.hasPersistedIdentity())
            assertNull(identityStore.getActivePersonaOrNull())

            val state = identityStore.getOrCreateIdentity()
            assertTrue(state.userId.startsWith("persona:"))
            assertNotNull(identityStore.getActivePersonaOrNull())
            assertTrue(IdentityStore.hasPersistedIdentity(store))
            assertNotNull(IdentityStore.getPersistedPeerId(store))

            identityStore.close()
        }

        test("treats corrupt self.json bytes as absent and allows adoptPairedPersona") {
            val hostStore = InMemoryDurableStore()
            val hostKeyStore = InMemoryDeviceKeyStore()
            val hostIdentity = LavaIdentityStore(hostStore, hostKeyStore)
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 31).toByte() })
            val (hostPersona, _) = hostIdentity.mintPersona(recoveryPhrase, "Host")

            val targetStore = InMemoryDurableStore()
            targetStore.write(StoreKey("identity/self.json"), "{not-valid-json".encodeToByteArray())

            assertFalse(IdentityStore.hasPersistedIdentity(targetStore))
            assertNull(IdentityStore.getPersistedPeerId(targetStore))

            val targetKeyStore = InMemoryDeviceKeyStore()
            val targetIdentity = LavaIdentityStore(targetStore, targetKeyStore)
            val pairingKey = targetIdentity.getOrCreatePairingDeviceKey()
            val sealPriv = us.tractat.kuilt.seal.SealPrivateKey.generate()
            val endorse =
                hostIdentity.getPersonaStore().endorse(
                    persona = hostPersona.id,
                    by = hostPersona.key,
                    key = pairingKey.id,
                    sealingKey = pairingKey.sealingKey,
                    rank = DeviceRank.Trusted,
                )
            assertIs<PersonaWrite.Written<*>>(endorse)

            val wiresHex = hostIdentity.exportLocalPersonaStatements().map { it.toHexString() }
            assertTrue(
                targetIdentity.adoptPairedPersona(
                    personaKey = pairingKey,
                    statementsWireHex = wiresHex,
                    sealPrivateKey = sealPriv,
                    friendlyName = "Adopted Device",
                    personalSyncSecret = ByteArray(32) { 9 },
                ),
            )
            assertEquals(hostPersona.id.value, targetIdentity.getOrCreateIdentity().userId)
            assertEquals(hostPersona.id, targetIdentity.getActivePersonaOrNull()?.id)

            targetIdentity.close()
            hostIdentity.close()
        }

        test("rejects StoredProfileIdentity with invalid personaId or missing PersonaStore entry") {
            val invalidPersonaStore = InMemoryDurableStore()
            invalidPersonaStore.write(
                LavaIdentityStore.Companion.SelfIdentityKey,
                StoredProfileIdentity(
                    peerId = ReplicaId("peer-invalid"),
                    personaId = "not-a-persona-id",
                    inceptionWireHex = "00",
                    deviceDidKey = "did:key:zDnInvalid",
                    deviceEncryptionPrivateKeyHex = "04",
                    deviceEncryptionPublicKeyHex = "05",
                ),
            )
            val invalidStore = LavaIdentityStore(invalidPersonaStore)
            assertNull(invalidStore.getActivePersonaOrNull())
            assertNull(invalidStore.identityState.value)
            assertFailsWith<IllegalStateException> {
                invalidStore.getOrCreateIdentity()
            }
            assertNull(invalidStore.identityState.value)
            invalidStore.close()

            // Also verify valid PersonaId format that is absent from PersonaStore is rejected
            val seedStore = InMemoryDurableStore()
            val seedIdentity = LavaIdentityStore(seedStore)
            seedIdentity.getOrCreateIdentity()
            val validStored = checkNotNull(seedStore.read(LavaIdentityStore.Companion.SelfIdentityKey))
            seedIdentity.close()

            val missingPersonaStore = InMemoryDurableStore()
            missingPersonaStore.write(LavaIdentityStore.Companion.SelfIdentityKey, validStored)
            val missingStore = LavaIdentityStore(missingPersonaStore)
            assertNull(missingStore.getActivePersonaOrNull())
            assertNull(missingStore.identityState.value)
            assertFailsWith<IllegalStateException> {
                missingStore.getOrCreateIdentity()
            }
            assertNull(missingStore.identityState.value)
            missingStore.close()
        }
    }
}

@OptIn(IdentityInternalApi::class)
private class ForkingTestPersonaKey(
    private val delegate: PersonaDeviceKey,
) : PersonaDeviceKey by delegate {
    private var lastSignedWire: ByteArray? = null

    override suspend fun lastSigned(): ByteArray? = lastSignedWire

    override suspend fun signNext(
        compose: suspend (seq: Long, prev: StatementHash?) -> ByteArray,
        wire: (layout: ByteArray, signature: StatementSignature) -> ByteArray,
    ): SignedNext {
        val layout = compose(1L, null)
        val signature = StatementSignature(delegate.id, SignatureKind.P256, delegate.sign(layout))
        lastSignedWire = wire(layout, signature)
        return SignedNext(layout, signature)
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun ByteArray.toHexString(): String =
    joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

private fun String.hexToByteArray(): ByteArray {
    val result = ByteArray(length / 2)
    for (i in result.indices) {
        val index = i * 2
        result[i] = substring(index, index + 2).toInt(16).toByte()
    }
    return result
}
