package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.read
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.IdentityInternalApi
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.RecoveryKeySource
import us.tractat.kuilt.store.InMemoryDurableStore

@OptIn(IdentityInternalApi::class)
val HubInceptionLookupTest by testSuite {
    testSuite("URL derivation") {
        test("converts wss and ws Hub URLs to https and http origins with kuilt-persona endpoint.") {
            assertEquals(
                "https://hub.example.com/kuilt-persona/inceptions",
                HubInceptionUrl.deriveInceptionsUrl("wss://hub.example.com/ws"),
            )
            assertEquals(
                "https://hub.example.com:8443/kuilt-persona/inceptions",
                HubInceptionUrl.deriveInceptionsUrl("wss://hub.example.com:8443/relay/ws?v=2"),
            )
            assertEquals(
                "http://127.0.0.1:9000/kuilt-persona/inceptions",
                HubInceptionUrl.deriveInceptionsUrl("ws://127.0.0.1:9000/ws"),
            )
            assertEquals(
                "https://hub.example.com/kuilt-persona/inceptions",
                HubInceptionUrl.deriveInceptionsUrl("https://hub.example.com"),
            )
            assertEquals(
                "http://localhost:8080/kuilt-persona/inceptions",
                HubInceptionUrl.deriveInceptionsUrl("http://localhost:8080/"),
            )
        }

        test("appends URL-encoded personaId query parameter when supplied.") {
            assertEquals(
                "https://hub.example.com/kuilt-persona/inceptions?personaId=persona%3Aabc%2B123",
                HubInceptionUrl.deriveInceptionsUrl(
                    "wss://hub.example.com/ws",
                    personaId = "persona:abc+123",
                ),
            )
        }

        test("rejects blank, missing host, or unsupported URL schemes.") {
            assertFailsWith<HubInceptionLookupException.InvalidHubUrl> {
                HubInceptionUrl.deriveInceptionsUrl("   ")
            }
            assertFailsWith<HubInceptionLookupException.InvalidHubUrl> {
                HubInceptionUrl.deriveInceptionsUrl("hub.example.com/ws")
            }
            assertFailsWith<HubInceptionLookupException.InvalidHubUrl> {
                HubInceptionUrl.deriveInceptionsUrl("ftp://hub.example.com/ws")
            }
            assertFailsWith<HubInceptionLookupException.InvalidHubUrl> {
                HubInceptionUrl.deriveInceptionsUrl("wss:///ws")
            }
        }
    }

    testSuite("JSON payload decoding") {
        test("decodes HubPersonaRecord arrays, InceptionBundle wireHex records, and wrapper objects.") {
            val standard =
                """
                [
                  {
                    "personaId": "persona:1",
                    "inceptionWireHex": "aa01",
                    "statementWiresHex": ["aa01", "bb02"]
                  }
                ]
                """
                    .trimIndent()
            val decodedStandard = HubInceptionVerifier.decodeRecordsJson(standard)
            assertEquals(1, decodedStandard.size)
            assertEquals("persona:1", decodedStandard[0].personaId)
            assertEquals("aa01", decodedStandard[0].inceptionWireHex)
            assertEquals(listOf("aa01", "bb02"), decodedStandard[0].statementWiresHex)

            val bundleStyle =
                """
                {
                  "inceptions": [
                    {
                      "personaId": "persona:2",
                      "wireHex": "cc03"
                    }
                  ]
                }
                """
                    .trimIndent()
            val decodedBundle = HubInceptionVerifier.decodeRecordsJson(bundleStyle)
            assertEquals(1, decodedBundle.size)
            assertEquals("persona:2", decodedBundle[0].personaId)
            assertEquals("cc03", decodedBundle[0].inceptionWireHex)
            assertTrue(decodedBundle[0].statementWiresHex.isEmpty())
        }

        test("throws InvalidResponse on empty or malformed JSON payloads.") {
            assertFailsWith<HubInceptionLookupException.InvalidResponse> {
                HubInceptionVerifier.decodeRecordsJson("")
            }
            assertFailsWith<HubInceptionLookupException.InvalidResponse> {
                HubInceptionVerifier.decodeRecordsJson("{not-json")
            }
            assertFailsWith<HubInceptionLookupException.InvalidResponse> {
                HubInceptionVerifier.decodeRecordsJson("[{\"personaId\":\"persona:1\"}]")
            }
        }
    }

    testSuite("Cryptographic verification and atomic restore") {
        test("findMatchingPersona selects the Inception whose RecordedRecovery.P256 matches the phrase.") {
            val phraseA = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 1).toByte() })
            val phraseB = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 2).toByte() })

            val storeA = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
            val personaA =
                storeA.mint(
                    random = Random(1),
                    recovery = listOf(RecoveryKeySource { phraseA.deriveRecordedRecovery(it) }),
                )
            val graphA = checkNotNull(storeA.graph(personaA.id))
            val inceptionA = graphA.statements.filterIsInstance<Inception>().first()

            val storeB = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
            val personaB =
                storeB.mint(
                    random = Random(2),
                    recovery = listOf(RecoveryKeySource { phraseB.deriveRecordedRecovery(it) }),
                )
            val graphB = checkNotNull(storeB.graph(personaB.id))
            val inceptionB = graphB.statements.filterIsInstance<Inception>().first()

            val records =
                listOf(
                    HubPersonaRecord(
                        personaId = personaA.id.value,
                        inceptionWireHex = inceptionA.wire.toHexString(),
                        statementWiresHex = graphA.statements.map { it.wire.toHexString() },
                    ),
                    HubPersonaRecord(
                        personaId = personaB.id.value,
                        inceptionWireHex = inceptionB.wire.toHexString(),
                        statementWiresHex = graphB.statements.map { it.wire.toHexString() },
                    ),
                )

            val matchB = HubInceptionVerifier.findMatchingPersona(phraseB, records)
            assertNotNull(matchB)
            assertEquals(personaB.id.value, matchB.bundle.personaId)
            assertTrue(HubInceptionVerifier.verifyRecoveryCommitment(phraseB, inceptionB))
            assertFalse(HubInceptionVerifier.verifyRecoveryCommitment(phraseA, inceptionB))

            val wrongPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 99).toByte() })
            assertNull(HubInceptionVerifier.findMatchingPersona(wrongPhrase, records))
        }

        test("IdentityStore.restorePersona rejects mismatched Inception cleanly with zero durable mutation.") {
            val realPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 11).toByte() })
            val wrongPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 22).toByte() })

            val originStore = InMemoryDurableStore()
            val originIdentity = LavaIdentityStore(originStore)
            val (_, bundle) = originIdentity.mintPersona(realPhrase, "Origin Device")
            originIdentity.close()

            val targetStore = InMemoryDurableStore()
            val targetKeyStore = InMemoryDeviceKeyStore()
            val targetIdentity = LavaIdentityStore(targetStore, targetKeyStore)

            assertFailsWith<RecoveryKeyMismatchException> {
                targetIdentity.restorePersona(wrongPhrase, bundle, "Replacement")
            }

            assertFalse(targetIdentity.hasPersistedIdentity())
            assertNull(targetStore.read(IdentityStore.Companion.SelfIdentityKey))
            assertTrue(targetIdentity.getPersonaStore().personas().isEmpty())
            assertEquals(0, targetKeyStore.personaKeyHandles().size)
            targetIdentity.close()
        }

        test("IdentityStore.restorePersona adopts accompanying PersonaStatements alongside Inception.") {
            val phrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it + 33).toByte() })

            val originStore = InMemoryDurableStore()
            val originKeyStore = InMemoryDeviceKeyStore()
            val originIdentity = LavaIdentityStore(originStore, originKeyStore)
            val (originPersona, bundle) = originIdentity.mintPersona(phrase, "Origin Device")

            // Endorse a second device on the origin PersonaStore so there is an accompanying statement
            val personaStore = originIdentity.getPersonaStore()
            val secondKey = originKeyStore.newPersonaKey()
            personaStore.endorse(
                persona = originPersona.id,
                by = originPersona.key,
                key = secondKey.id,
                sealingKey =
                    us.tractat.kuilt.identity.PersonaSealingKey(secondKey.id.compressedPoint()),
                rank = DeviceRank.Trusted,
            )
            val fullGraph = checkNotNull(personaStore.graph(originPersona.id))
            val statementWiresHex = fullGraph.statements.map { it.wire.toHexString() }
            assertTrue(statementWiresHex.size >= 2)
            originIdentity.close()

            val targetStore = InMemoryDurableStore()
            val targetIdentity = LavaIdentityStore(targetStore, InMemoryDeviceKeyStore())
            val restored =
                targetIdentity.restorePersona(
                    recoveryPhrase = phrase,
                    inceptionBundle = bundle,
                    deviceName = "Replacement",
                    accompanyingStatementWiresHex = statementWiresHex,
                )

            assertEquals(originPersona.id, restored.id)
            val restoredGraph = checkNotNull(targetIdentity.getPersonaStore().graph(restored.id))
            assertTrue(restoredGraph.isValid(originPersona.key.id))
            assertTrue(restoredGraph.isValid(secondKey.id))
            assertTrue(restoredGraph.isValid(restored.key.id))
            targetIdentity.close()
        }
    }
}
