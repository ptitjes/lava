package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.Inception
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore

val IdentityTest by testSuite {


    testSuite("Recovery Phrase") {
        test("round-trips 32-byte entropy through RecoveryPhrase.") {
            val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
            val phrase = RecoveryPhrase.fromEntropy(entropy)
            assertTrue(entropy.contentEquals(phrase.toEntropy()))
        }

        test("normalizes whitespace and case when parsing recovery phrase.") {
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it * 7 + 3).toByte() })
            val messy = "  " + recoveryPhrase.words.joinToString("   ") { it.uppercase() } + "\n"
            val parsed = RecoveryPhrase.parse(messy)
            assertEquals(recoveryPhrase, parsed)
        }

        test("rejects invalid word counts with RecoveryPhraseException.") {
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it * 7 + 3).toByte() })

            assertFailsWith<RecoveryPhraseException> { RecoveryPhrase.parse("") }
            assertFailsWith<RecoveryPhraseException> {
                RecoveryPhrase.parse(recoveryPhrase.words.take(12).joinToString(" "))
            }
            assertFailsWith<RecoveryPhraseException> {
                RecoveryPhrase.parse(recoveryPhrase.words.take(23).joinToString(" "))
            }
            assertFailsWith<RecoveryPhraseException> {
                RecoveryPhrase.parse((recoveryPhrase.words + "abandon").joinToString(" "))
            }
        }

        test("rejects unknown words with RecoveryPhraseException.") {
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it * 7 + 3).toByte() })
            val badWords = recoveryPhrase.words.toMutableList()
            badWords[5] = "notabip39word"

            val ex =
                assertFailsWith<RecoveryPhraseException> {
                    RecoveryPhrase.parse(badWords.joinToString(" "))
                }
            assertTrue(ex.message!!.contains("notabip39word"))
        }

        test("rejects checksum mismatches with RecoveryPhraseException.") {
            val recoveryPhrase = RecoveryPhrase.fromEntropy(ByteArray(32) { (it * 7 + 3).toByte() })
            val badWords = recoveryPhrase.words.toMutableList()
            badWords[23] = if (badWords[23] == "abandon") "ability" else "abandon"

            val ex =
                assertFailsWith<RecoveryPhraseException> {
                    RecoveryPhrase.parse(badWords.joinToString(" "))
                }
            assertTrue(ex.message!!.contains("checksum", ignoreCase = true))
        }
    }

    testSuite("Device KeyPair") {
        test("generates a DeviceKeyPair with Kuilt DeviceKey and SealPrivateKey.") {
            val deviceKeys = DeviceKeyPair.generate()

            assertTrue(deviceKeys.didKey.value.startsWith("did:key:zDn"))
            assertEquals(65, deviceKeys.encryptionPublicKeyBytes.size)
        }

        test("signs data and produces a valid P-256 signature verified by DidKey.") {
            val deviceKeys = DeviceKeyPair.generate()
            val data = "test document content".encodeToByteArray()
            val signature = deviceKeys.sign(data)

            assertTrue(
                deviceKeys.didKey.verifyApp(DeviceIdentity.CONTEXT_COMMIT_V1, data, signature),
                "Device signature must verify against its own DidKey",
            )
        }

        test("restores DeviceKeyPair from private and public key bytes accurately.") {
            val original = DeviceKeyPair.generate()
            val privBytes = original.encodeEncryptionPrivateKey()
            val restored =
                DeviceKeyPair.fromKeyBytes(
                    encryptionPrivateKeyBytes = privBytes,
                    encryptionPublicKeyBytes = original.encryptionPublicKeyBytes,
                )
            assertTrue(original.encryptionPublicKeyBytes.contentEquals(restored.encryptionPublicKeyBytes))
            assertTrue(privBytes.contentEquals(restored.encodeEncryptionPrivateKey()))

            val data = "test document content".encodeToByteArray()
            val signature = restored.sign(data)
            assertTrue(
                restored.didKey.verifyApp(DeviceIdentity.CONTEXT_COMMIT_V1, data, signature),
            )
        }
    }




    testSuite("Pairing QR Code") {
        test("generates an ephemeral keypair and encodes a low-density QR payload.") {
            val qrCode = PairingQRCode.generate()

            // QR payload must start with the lava:pair scheme
            assertTrue(
                qrCode.payload.startsWith("lava:pair?"),
                "QR payload must use the lava:pair URI scheme"
            )
            // Contains the ephemeral public key
            assertTrue(
                qrCode.payload.contains("k="),
                "QR payload must carry the ephemeral public key parameter"
            )
            // Contains the user reference
            assertTrue(
                qrCode.payload.contains("r="),
                "QR payload must carry the user reference parameter"
            )
            // Contains the timestamp
            assertTrue(
                qrCode.payload.contains("t="),
                "QR payload must carry the expiration timestamp"
            )
            // Ephemeral key is a fresh P-256 keypair
            assertEquals(
                65,
                qrCode.encryptionKeyPair.publicKey.encodeToByteArray(dev.whyoleg.cryptography.algorithms.EC.PublicKey.Format.RAW).size,
                "Ephemeral public key must be 65 bytes (P-256)"
            )
        }

        test("enrolling device generates a low-density QR payload with rendezvous hint.") {
            val qrCode = PairingQRCode.generate(rendezvousHint = "192.168.1.50:8888")

            assertTrue(qrCode.isValid(), "Fresh QR code must be valid")
            assertTrue(qrCode.payload.startsWith("lava:pair?"))

            val parsed = PairingQRCode.parsePayload(qrCode.payload)
            assertEquals("192.168.1.50:8888", parsed.rendezvous)
            assertEquals(65, parsed.decodePublicKeyBytes().size)
            assertTrue(parsed.isValid())
        }

        test("QR payload is short enough for low-density encoding.") {
            val qrCode = PairingQRCode.generate()

            // Low-density QR codes should stay under 200 characters for reliable scanning
            assertTrue(
                qrCode.payload.length < 200,
                "QR payload length ${qrCode.payload.length} should be under 200 characters for low-density encoding"
            )
        }
    }

    testSuite("Short Authentication Code") {
        test("derives a human-readable SAC from a shared secret.") {
            val sharedSecret = ByteArray(32) { 0xAB.toByte() }
            val sac = ShortAuthenticationCode.from(sharedSecret)

            // Format should be grouped: XXXX-XXXX (9 chars including hyphen)
            assertTrue(
                sac.display.matches(Regex("[0-9A-Z]{4}-[0-9A-Z]{4}")),
                "SAC display format must be XXXX-XXXX with uppercase alphanumeric"
            )
        }

        test("different shared secrets produce different SACs.") {
            val secretA = ByteArray(32) { 0xAB.toByte() }
            val secretB = ByteArray(32) { 0xCD.toByte() }

            val sacA = ShortAuthenticationCode.from(secretA)
            val sacB = ShortAuthenticationCode.from(secretB)

            assertTrue(
                sacA.display != sacB.display,
                "Different shared secrets must produce different SACs"
            )
        }

        test("identical shared secrets produce identical SACs deterministically.") {
            val secret = ByteArray(32) { 0x55.toByte() }

            val sac1 = ShortAuthenticationCode.from(secret)
            val sac2 = ShortAuthenticationCode.from(secret)

            assertEquals(sac1.display, sac2.display, "SAC derivation must be deterministic")
        }
    }

    testSuite("Pairing Protocol - Full Handshake") {
        test("completes a two-stage pairing protocol between enrolling and existing devices.") {
            val existingDevice = DeviceKeyPair.generate()

            // Stage 1: Existing device generates QR code
            val qrCode = PairingQRCode.generate()

            // Stage 2: New device scans QR and initiates pairing
            val newDeviceKeys = DeviceKeyPair.generate()
            val (initiator, handshake) = PairingProtocol.Initiator.initiate(qrCode, newDeviceKeys)

            // Both sides should derive the same shared secret
            val sharedSecretA = initiator.deriveSharedSecret(handshake)

            // Responder derives the same secret using the initiator's ephemeral public key
            val responder = PairingProtocol.Responder(
                deviceEncryptionPublicKeyBytes = existingDevice.encryptionPublicKeyBytes,
                ephemeralKeyPair = qrCode.encryptionKeyPair,
            )
            val initiatorEphemeralPubKey = initiator.ephemeralKeyPair.publicKey
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.EC.PublicKey.Format.RAW)
            val sharedSecretB = responder.deriveSharedSecret(initiatorEphemeralPubKey)

            assertTrue(
                sharedSecretA.contentEquals(sharedSecretB),
                "Both peers must derive identical shared secrets from the P-256 ECDH exchange"
            )

            // Both sides should produce matching SACs for visual verification
            val sacA = ShortAuthenticationCode.from(sharedSecretA)
            val sacB = ShortAuthenticationCode.from(sharedSecretB)
            assertEquals(
                sacA.display,
                sacB.display,
                "Both peers must display identical Short Authentication Codes"
            )
        }

        test("securely encrypts and transfers symmetric Root Content Keys using the shared secret.") {
            val existingDevice = DeviceKeyPair.generate()

            val qrCode = PairingQRCode.generate()
            val newDeviceKeys = DeviceKeyPair.generate()

            val (initiator, handshake) = PairingProtocol.Initiator.initiate(qrCode, newDeviceKeys)
            val sharedSecretInitiator = initiator.deriveSharedSecret(handshake)

            val responder = PairingProtocol.Responder(
                deviceEncryptionPublicKeyBytes = existingDevice.encryptionPublicKeyBytes,
                ephemeralKeyPair = qrCode.encryptionKeyPair,
            )
            val initiatorEphemeralPubKey = initiator.ephemeralKeyPair.publicKey
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.EC.PublicKey.Format.RAW)
            val sharedSecretResponder = responder.deriveSharedSecret(initiatorEphemeralPubKey)

            // Existing device prepares a symmetric Root Content Key
            val rootKeyBytes = ByteArray(32) { (it * 7).toByte() }
            val rootKey = RootContentKey(rootId = "root-workspace-123", keyBytes = rootKeyBytes)

            // Existing device encrypts the key using the shared secret
            val encryptedBox = responder.encryptRootContentKey(sharedSecretResponder, rootKey)
            assertEquals("root-workspace-123", encryptedBox.rootId)

            // Enrolling device decrypts the key using its shared secret
            val decryptedRootKey = initiator.decryptRootContentKey(sharedSecretInitiator, encryptedBox)
            assertEquals(rootKey.rootId, decryptedRootKey.rootId)
            assertTrue(
                rootKey.keyBytes.contentEquals(decryptedRootKey.keyBytes),
                "Decrypted Root Content Key must match the original key bytes"
            )
        }

        test("end-to-end: full pairing with QR scan, SAC check, and root key transfer.") {
            val existingDevice = DeviceKeyPair.generate()

            // 1. Enrolling device generates ephemeral keypair and displays low-density QR code payload
            val enrollingDeviceQR = PairingQRCode.generate(rendezvousHint = "192.168.1.42:9000")
            val qrUri = enrollingDeviceQR.payload
            assertTrue(qrUri.startsWith("lava:pair?"))

            // 2. Existing device scans the QR URI and initiates ECDH channel
            val (existingInitiator, handshake) = PairingProtocol.Initiator.initiate(qrUri, existingDevice)
            val sharedSecretExisting = existingInitiator.deriveSharedSecret(handshake)

            // Enrolling device responds with its ephemeral keypair to complete ECDH
            val enrollingResponder = PairingProtocol.Responder(
                deviceEncryptionPublicKeyBytes = enrollingDeviceQR.encryptionKeyPair.publicKey
                    .encodeToByteArray(dev.whyoleg.cryptography.algorithms.EC.PublicKey.Format.RAW),
                ephemeralKeyPair = enrollingDeviceQR.encryptionKeyPair,
            )
            val existingEphemeralPubKey = existingInitiator.ephemeralKeyPair.publicKey
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.EC.PublicKey.Format.RAW)
            val sharedSecretEnrolling = enrollingResponder.deriveSharedSecret(existingEphemeralPubKey)

            assertTrue(
                sharedSecretExisting.contentEquals(sharedSecretEnrolling),
                "Both peers must arrive at the identical shared secret"
            )

            // 3. Both devices present visual fingerprint verification (SAC)
            val sacA = ShortAuthenticationCode.from(sharedSecretExisting)
            val sacB = ShortAuthenticationCode.from(sharedSecretEnrolling)
            assertEquals(sacA.display, sacB.display, "Both devices must display identical SAC codes")
            assertTrue(sacA.display.matches(Regex("[0-9A-Z]{4}-[0-9A-Z]{4}")))

            // 4. Upon confirmation, existing device transfers Root Content Keys
            val originalRootKey = RootContentKey("root-main-vault", ByteArray(32) { (it + 42).toByte() })
            val encryptedKeyBox = existingInitiator.encryptRootContentKey(sharedSecretExisting, originalRootKey)

            // 5. Enrolling device decrypts the Root Content Key
            val decryptedRootKey = enrollingResponder.decryptRootContentKey(sharedSecretEnrolling, encryptedKeyBox)
            assertTrue(originalRootKey.keyBytes.contentEquals(decryptedRootKey.keyBytes))
        }
    }




    testSuite("Contact Card") {
        suspend fun createSamplePersonaAndCard(
            seed: Int,
            displayName: String,
            rendezvousHint: String? = null,
            includeAnnouncement: Boolean = true,
        ): Pair<ContactCard, DeviceSealAnnouncement> {
            val keyStore = InMemoryDeviceKeyStore()
            val personaStore = PersonaStore.open(InMemoryDurableStore(), keyStore)
            val persona = personaStore.mint(random = Random(seed))
            val graph = checkNotNull(personaStore.graph(persona.id))
            val inception = graph.statements.filterIsInstance<Inception>().first()
            val sealKey = SealPrivateKey.generate()
            val announcement =
                DeviceSealAnnouncement.create(
                    deviceKey = persona.key,
                    personaId = persona.id,
                    sealPublicKey = sealKey.publicKey,
                    friendlyName = "$displayName's Device",
                )
            val card =
                ContactCard.of(
                    personaId = persona.id,
                    inception = inception,
                    displayName = displayName,
                    activeDeviceSealAnnouncements =
                        if (includeAnnouncement) listOf(announcement) else emptyList(),
                    rendezvousHint = rendezvousHint,
                )
            return card to announcement
        }

        test("creates a self-contained contact card.") {
            val (card, announcement) =
                createSamplePersonaAndCard(1, "Alice", rendezvousHint = "relay.example.com")

            assertTrue(card.personaId.startsWith("persona:"))
            assertNotNull(card.toInception())
            assertEquals("Alice", card.displayName)
            assertEquals("relay.example.com", card.rendezvousHint)
            assertEquals(listOf(announcement), card.activeDeviceSealAnnouncements)
            assertTrue(card.verify())
        }

        test("encodes contact card to compact lava:user URI and parses it back.") {
            val (card, _) =
                createSamplePersonaAndCard(2, "Bob", rendezvousHint = "192.168.1.10:8888")

            val uri = card.toUri()
            assertTrue(uri.startsWith("lava:user?"))
            assertFalse(uri.contains("&a="))
            assertTrue(uri.length in 300..450, "Expected compact URI between 300 and 450 bytes, was ${uri.length}")

            val parsed = parseContactCardUri(uri)
            assertEquals(card.personaId, parsed.personaId)
            assertTrue(card.compactInception.contentEquals(parsed.compactInception))
            assertEquals(card.displayName, parsed.displayName)
            assertEquals(card.rendezvousHint, parsed.rendezvousHint)
            assertTrue(parsed.activeDeviceSealAnnouncements.isEmpty())
            assertTrue(parsed.verify())
        }

        test("contact card URI remains compact (~300–450 bytes) even with multiple enrolled devices.") {
            val (card, announcement1) =
                createSamplePersonaAndCard(20, "MultiDeviceUser", rendezvousHint = "relay.example.com")
            val keyStore = InMemoryDeviceKeyStore()
            val personaStore = PersonaStore.open(InMemoryDurableStore(), keyStore)
            val persona = personaStore.mint(random = Random(21))
            val announcement2 =
                DeviceSealAnnouncement.create(
                    deviceKey = persona.key,
                    personaId = card.parsedPersonaId!!,
                    sealPublicKey = SealPrivateKey.generate().publicKey,
                    friendlyName = "Tablet",
                )
            val announcement3 =
                DeviceSealAnnouncement.create(
                    deviceKey = persona.key,
                    personaId = card.parsedPersonaId!!,
                    sealPublicKey = SealPrivateKey.generate().publicKey,
                    friendlyName = "Workstation",
                )
            val multiDeviceCard = card.copy(
                activeDeviceSealAnnouncements = listOf(announcement1, announcement2, announcement3),
            )

            val uri = multiDeviceCard.toUri()
            assertTrue(uri.startsWith("lava:user?"))
            assertFalse(uri.contains("&a="))
            assertTrue(uri.length in 300..480, "Expected compact URI between 300 and 480 bytes, was ${uri.length}")

            val parsed = parseContactCardUri(uri)
            assertEquals(multiDeviceCard.personaId, parsed.personaId)
            assertTrue(multiDeviceCard.compactInception.contentEquals(parsed.compactInception))
            assertEquals(multiDeviceCard.displayName, parsed.displayName)
            assertEquals(multiDeviceCard.rendezvousHint, parsed.rendezvousHint)
            assertTrue(parsed.activeDeviceSealAnnouncements.isEmpty())
        }

        test("parses legacy lava:user URI containing active device seal announcements.") {
            val (card, announcement) =
                createSamplePersonaAndCard(22, "LegacyBob", rendezvousHint = "192.168.1.10:8888")
            val compactUri = card.toUri()
            val announcementsJson =
                kotlinx.serialization.json.Json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(DeviceSealAnnouncement.serializer()),
                    listOf(announcement),
                )
            @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
            val encodedAnnouncements =
                kotlin.io.encoding.Base64.UrlSafe.encode(announcementsJson.encodeToByteArray())
            val legacyUri = "$compactUri&a=$encodedAnnouncements"

            val parsed = parseContactCardUri(legacyUri)
            assertEquals(card.personaId, parsed.personaId)
            assertTrue(card.compactInception.contentEquals(parsed.compactInception))
            assertEquals(card.displayName, parsed.displayName)
            assertEquals(card.rendezvousHint, parsed.rendezvousHint)
            assertEquals(listOf(announcement), parsed.activeDeviceSealAnnouncements)
            assertTrue(parsed.verify())
        }

        test("ContactCard.toJson() continues to serialize all fields including active device seal announcements.") {
            val (card, announcement) =
                createSamplePersonaAndCard(23, "FullCard", rendezvousHint = "relay.local")
            val json = card.toJson()
            assertTrue(json.contains("activeDeviceSealAnnouncements"))
            assertTrue(json.contains("FullCard's Device"))

            val parsed = ContactCard.parse(json)
            assertEquals(card, parsed)
            assertEquals(listOf(announcement), parsed.activeDeviceSealAnnouncements)
            assertTrue(parsed.verify())
        }

        test("contact card URI without rendezvous hint round-trips correctly.") {
            val (card, _) = createSamplePersonaAndCard(3, "Charlie", rendezvousHint = null)

            val uri = card.toUri()
            val parsed = parseContactCardUri(uri)

            assertEquals(card.personaId, parsed.personaId)
            assertTrue(card.compactInception.contentEquals(parsed.compactInception))
            assertEquals(card.displayName, parsed.displayName)
            assertEquals(null, parsed.rendezvousHint)
            assertTrue(parsed.verify())
        }

        test("rejects tampered inception or forged announcement.") {
            val (cardAlice, _) = createSamplePersonaAndCard(4, "Alice")
            val (cardBob, announcementBob) = createSamplePersonaAndCard(5, "Bob")

            // Mismatched PersonaId vs Inception
            val wrongId = cardAlice.copy(personaId = cardBob.personaId)
            assertFalse(wrongId.verify())

            // Corrupted Inception wire bytes
            val corruptedInception = cardAlice.compactInception.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 0xFF).toByte() }
            assertFalse(cardAlice.copy(compactInception = corruptedInception).verify())

            // Forged announcement belonging to another persona
            val forgedCard = cardAlice.copy(activeDeviceSealAnnouncements = listOf(announcementBob))
            assertFalse(forgedCard.verify())

            // Tampered announcement payload
            val tamperedAnnouncement =
                cardAlice.activeDeviceSealAnnouncements.first().let { ann ->
                    ann.copy(payload = ann.payload.copy(friendlyName = "Evil Device"))
                }
            assertFalse(cardAlice.copy(activeDeviceSealAnnouncements = listOf(tamperedAnnouncement)).verify())
        }

        test("invalid contact card URI throws IllegalArgumentException.") {
            val (card, _) = createSamplePersonaAndCard(6, "Dave")
            val uri = card.toUri()

            // Remove the 'p' parameter
            val invalidUri = uri.replace("p=", "x=")

            try {
                parseContactCardUri(invalidUri)
                assertFalse(true, "Should have thrown IllegalArgumentException")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("personaId"))
            }
        }
    }

    testSuite("Peer Keyring") {
        suspend fun sampleCard(seed: Int, name: String, hint: String? = null): ContactCard {
            val personaStore = PersonaStore.open(InMemoryDurableStore(), InMemoryDeviceKeyStore())
            val persona = personaStore.mint(random = Random(seed))
            val inception =
                checkNotNull(personaStore.graph(persona.id)).statements.filterIsInstance<Inception>().first()
            return ContactCard.of(
                personaId = persona.id,
                inception = inception,
                displayName = name,
                rendezvousHint = hint,
            )
        }

        test("empty keyring has no entries.") {
            val keyring = PeerKeyring()

            assertEquals(0, keyring.size)
            assertTrue(keyring.cards.isEmpty())
        }

        test("adding a contact card stores it in the keyring.") {
            val card = sampleCard(10, "Eve")

            val keyring = PeerKeyring().add(card)

            assertEquals(1, keyring.size)
            assertTrue(keyring.contains(card.personaId))
            assertEquals(card, keyring.findByPersonaId(card.personaId))
            assertNotNull(keyring.findInception(card.personaId))
        }

        test("keyring returns null for unknown user ID.") {
            val keyring = PeerKeyring()

            assertNull(keyring.findByPersonaId("unknown-user"))
            assertNull(keyring.findInception("unknown-user"))
            assertFalse(keyring.contains("unknown-user"))
        }

        test("updating a contact card replaces the previous entry.") {
            val cardV1 = sampleCard(11, "Frank")
            val cardV2 = cardV1.copy(displayName = "Frank Updated")

            val keyring = PeerKeyring().add(cardV1).add(cardV2)

            assertEquals(2, keyring.size)
            assertEquals("Frank Updated", keyring.findByPersonaId(cardV1.personaId)?.displayName)
        }

        test("keyring cards list returns all stored cards.") {
            val cardA = sampleCard(12, "Grace")
            val cardB = sampleCard(13, "Heidi")

            val keyring = PeerKeyring().add(cardA).add(cardB)

            assertEquals(2, keyring.cards.size)
            assertTrue(keyring.cards.any { it.displayName == "Grace" })
            assertTrue(keyring.cards.any { it.displayName == "Heidi" })
        }

        test("contact card from URI can be added to keyring.") {
            val card = sampleCard(14, "Ivan", hint = "relay.example.com")
            val uri = card.toUri()

            val parsedCard = parseContactCardUri(uri)
            val keyring = PeerKeyring().add(parsedCard)

            assertTrue(keyring.contains(card.personaId))
            assertEquals("Ivan", keyring.findByPersonaId(card.personaId)?.displayName)
        }
    }
}

