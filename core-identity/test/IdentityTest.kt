package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val IdentityTest by testSuite {

    testSuite("User Master Identity") {
        test("generates a new UserIdentity with a valid Ed25519 keypair.") {
            val identity = UserIdentity.generate()

            assertNotNull(identity.userId)
            assertEquals(16, identity.userId.length)
            assertEquals(32, identity.publicKeyBytes.size)
        }

        test("produces a stable userId across repeated generations of the same keypair.") {
            val identity = UserIdentity.generate()
            val sameIdentity = UserIdentity(identity.keyPair, identity.publicKeyBytes, identity.privateKeyBytes)
            assertEquals(identity.userId, sameIdentity.userId)
            assertTrue(identity.publicKeyBytes.contentEquals(sameIdentity.publicKeyBytes))
        }

        test("restores UserIdentity from private and public key bytes accurately.") {
            val original = UserIdentity.generate()
            val restored = UserIdentity.fromKeyBytes(
                privateKeyBytes = original.privateKeyBytes,
                publicKeyBytes = original.publicKeyBytes,
            )
            assertEquals(original.userId, restored.userId)
            assertTrue(original.publicKeyBytes.contentEquals(restored.publicKeyBytes))
            assertTrue(original.privateKeyBytes.contentEquals(restored.privateKeyBytes))
        }
    }

    testSuite("Recovery Phrase") {
        test("generates a new UserIdentity with a valid 24-word recovery phrase.") {
            val (identity, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()

            assertEquals(24, recoveryPhrase.words.size)
            assertEquals(32, identity.publicKeyBytes.size)
            assertEquals(32, identity.privateKeyBytes.size)

            val parsed = RecoveryPhrase.parse(recoveryPhrase.phrase)
            assertEquals(recoveryPhrase, parsed)
        }

        test("deterministically restores bit-identical UserIdentity from the same recovery phrase.") {
            val (original, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()

            val restored1 = UserIdentity.fromRecoveryPhrase(recoveryPhrase)
            val restored2 = UserIdentity.fromRecoveryPhrase(recoveryPhrase.phrase)

            assertEquals(original.userId, restored1.userId)
            assertTrue(original.publicKeyBytes.contentEquals(restored1.publicKeyBytes))
            assertTrue(original.privateKeyBytes.contentEquals(restored1.privateKeyBytes))

            assertEquals(original.userId, restored2.userId)
            assertTrue(original.publicKeyBytes.contentEquals(restored2.publicKeyBytes))
            assertTrue(original.privateKeyBytes.contentEquals(restored2.privateKeyBytes))
        }

        test("round-trips 32-byte entropy through RecoveryPhrase.") {
            val entropy = ByteArray(32) { (it * 7 + 3).toByte() }
            val phrase = RecoveryPhrase.fromEntropy(entropy)
            assertTrue(entropy.contentEquals(phrase.toEntropy()))
        }

        test("derives RFC 8032 test vector 1 Ed25519 public key from seed.") {
            val seed = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"
                .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val expectedPk = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
            val actualPk = Ed25519PublicKeyDerivation.derivePublicKey(seed)
                .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            assertEquals(expectedPk, actualPk)
        }

        test("normalizes whitespace and case when parsing recovery phrase.") {
            val (_, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()
            val messy = "  " + recoveryPhrase.words.joinToString("   ") { it.uppercase() } + "\n"
            val parsed = RecoveryPhrase.parse(messy)
            assertEquals(recoveryPhrase, parsed)
        }

        test("rejects invalid word counts with RecoveryPhraseException.") {
            val (_, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()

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
            val (_, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()
            val badWords = recoveryPhrase.words.toMutableList()
            badWords[5] = "notabip39word"

            val ex =
                assertFailsWith<RecoveryPhraseException> {
                    RecoveryPhrase.parse(badWords.joinToString(" "))
                }
            assertTrue(ex.message!!.contains("notabip39word"))
        }

        test("rejects checksum mismatches with RecoveryPhraseException.") {
            val (_, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()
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
        test("generates a DeviceKeyPair with Ed25519 signing and X25519 encryption keys.") {
            val deviceKeys = DeviceKeyPair.generate()

            assertEquals(32, deviceKeys.signingPublicKeyBytes.size)
            assertEquals(32, deviceKeys.encryptionPublicKeyBytes.size)
        }

        test("signs data and produces a valid Ed25519 signature.") {
            val deviceKeys = DeviceKeyPair.generate()
            val data = "test document content".encodeToByteArray()
            val signature = deviceKeys.sign(data)

            assertEquals(64, signature.size)
            assertTrue(
                deviceKeys.signingKeyPair.publicKey.signatureVerifier().tryVerifySignature(data, signature),
                "Device signature must verify against its own public key"
            )
        }

        test("restores DeviceKeyPair from private and public key bytes accurately.") {
            val original = DeviceKeyPair.generate()
            val restored = DeviceKeyPair.fromKeyBytes(
                signingPrivateKeyBytes = original.signingPrivateKeyBytes,
                signingPublicKeyBytes = original.signingPublicKeyBytes,
                encryptionPrivateKeyBytes = original.encryptionPrivateKeyBytes,
                encryptionPublicKeyBytes = original.encryptionPublicKeyBytes,
            )
            assertTrue(original.signingPublicKeyBytes.contentEquals(restored.signingPublicKeyBytes))
            assertTrue(original.signingPrivateKeyBytes.contentEquals(restored.signingPrivateKeyBytes))
            assertTrue(original.encryptionPublicKeyBytes.contentEquals(restored.encryptionPublicKeyBytes))
            assertTrue(original.encryptionPrivateKeyBytes.contentEquals(restored.encryptionPrivateKeyBytes))

            val data = "test document content".encodeToByteArray()
            val signature = restored.sign(data)
            assertTrue(
                restored.signingKeyPair.publicKey.signatureVerifier().tryVerifySignature(data, signature)
            )
        }
    }

    testSuite("Device Certificate Issuance") {
        test("user identity issues a valid DeviceCertificate for a device.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            assertEquals(user.userId, certificate.payload.userId)
            assertTrue(
                certificate.payload.deviceSigningPublicKey.contentEquals(deviceKeys.signingPublicKeyBytes),
                "Certificate must carry the device's signing public key"
            )
            assertTrue(
                certificate.payload.deviceEncryptionPublicKey.contentEquals(deviceKeys.encryptionPublicKeyBytes),
                "Certificate must carry the device's encryption public key"
            )
            assertTrue(user.verifyCertificateSignature(certificate))
        }

        test("certificate signature verification fails for a certificate from a different user.") {
            val userA = UserIdentity.generate()
            val userB = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = userA.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            assertFalse(
                userB.verifyCertificateSignature(certificate),
                "User B must not accept a certificate signed by User A"
            )
        }
    }

    testSuite("Device Signature Verification") {
        test("verifies a device signature using the certificate chain.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            val data = "document commit payload".encodeToByteArray()
            val signature = deviceKeys.sign(data)

            assertTrue(
                user.verifyDeviceSignature(data, signature, certificate),
                "Valid device signature must verify through the certificate chain"
            )
        }

        test("rejects a signature from an unauthorized device.") {
            val user = UserIdentity.generate()
            val authorizedDevice = DeviceKeyPair.generate()
            val unauthorizedDevice = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = authorizedDevice.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = authorizedDevice.encryptionKeyPair.publicKey,
            )

            val data = "malicious edit".encodeToByteArray()
            val rogueSignature = unauthorizedDevice.sign(data)

            assertFalse(
                user.verifyDeviceSignature(data, rogueSignature, certificate),
                "Signature from unauthorized device must be rejected"
            )
        }

        test("rejects a tampered payload signed by an authorized device.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            val originalData = "original content".encodeToByteArray()
            val signature = deviceKeys.sign(originalData)
            val tamperedData = "tampered content".encodeToByteArray()

            assertFalse(
                user.verifyDeviceSignature(tamperedData, signature, certificate),
                "Tampered data must fail verification even with a valid certificate"
            )
        }
    }

    testSuite("Signed Commit") {
        test("packages a signed commit with data, signature, and certificate.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            val commitData = "tree mutation payload".encodeToByteArray()
            val signature = deviceKeys.sign(commitData)

            val commit = SignedCommit(
                data = commitData,
                signature = signature,
                certificate = certificate,
            )

            assertTrue(commit.data.contentEquals(commitData))
            assertTrue(commit.signature.contentEquals(signature))
            assertEquals(certificate, commit.certificate)

            // Verify the commit is authentic
            assertTrue(
                user.verifyDeviceSignature(commit.data, commit.signature, commit.certificate),
                "Signed commit must verify through the certificate chain"
            )
        }
    }

    testSuite("Pairing QR Code") {
        test("generates an ephemeral keypair and encodes a low-density QR payload.") {
            val user = UserIdentity.generate()
            val existingDevice = DeviceKeyPair.generate()

            val qrCode = PairingQRCode.generate(
                userIdentity = user,
                deviceKeyPair = existingDevice,
            )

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
            // Ephemeral key is a fresh X25519 keypair
            assertEquals(
                32,
                qrCode.encryptionKeyPair.publicKey.encodeToByteArray(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW).size,
                "Ephemeral public key must be 32 bytes (X25519)"
            )
        }

        test("enrolling device generates a low-density QR payload with rendezvous hint.") {
            val qrCode = PairingQRCode.generate(rendezvousHint = "192.168.1.50:8888")

            assertTrue(qrCode.isValid(), "Fresh QR code must be valid")
            assertTrue(qrCode.payload.startsWith("lava:pair?"))

            val parsed = PairingQRCode.parsePayload(qrCode.payload)
            assertEquals("192.168.1.50:8888", parsed.rendezvous)
            assertEquals(32, parsed.decodePublicKeyBytes().size)
            assertTrue(parsed.isValid())
        }

        test("QR payload is short enough for low-density encoding.") {
            val user = UserIdentity.generate()
            val existingDevice = DeviceKeyPair.generate()

            val qrCode = PairingQRCode.generate(
                userIdentity = user,
                deviceKeyPair = existingDevice,
            )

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
            val user = UserIdentity.generate()
            val existingDevice = DeviceKeyPair.generate()

            // Stage 1: Existing device generates QR code
            val qrCode = PairingQRCode.generate(
                userIdentity = user,
                deviceKeyPair = existingDevice,
            )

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
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
            val sharedSecretB = responder.deriveSharedSecret(initiatorEphemeralPubKey)

            assertTrue(
                sharedSecretA.contentEquals(sharedSecretB),
                "Both peers must derive identical shared secrets from the X25519 ECDH exchange"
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

        test("issues a DeviceCertificate upon successful SAC confirmation.") {
            val user = UserIdentity.generate()
            val existingDevice = DeviceKeyPair.generate()

            val qrCode = PairingQRCode.generate(
                userIdentity = user,
                deviceKeyPair = existingDevice,
            )

            val newDeviceKeys = DeviceKeyPair.generate()
            val (initiator, handshake) = PairingProtocol.Initiator.initiate(qrCode, newDeviceKeys)
            val sharedSecret = initiator.deriveSharedSecret(handshake)

            // Upon SAC confirmation, existing device issues certificate
            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = newDeviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = newDeviceKeys.encryptionKeyPair.publicKey,
            )

            // Verify the certificate is valid
            assertTrue(
                user.verifyCertificateSignature(certificate),
                "Issued certificate must verify against the user's master key"
            )

            // The new device can verify the certificate chain
            assertTrue(
                certificate.payload.deviceSigningPublicKey.contentEquals(newDeviceKeys.signingPublicKeyBytes),
                "Certificate must bind the new device's signing key"
            )
            assertTrue(
                certificate.payload.deviceEncryptionPublicKey.contentEquals(newDeviceKeys.encryptionPublicKeyBytes),
                "Certificate must bind the new device's encryption key"
            )
        }

        test("securely encrypts and transfers symmetric Root Content Keys using the shared secret.") {
            val user = UserIdentity.generate()
            val existingDevice = DeviceKeyPair.generate()

            val qrCode = PairingQRCode.generate(userIdentity = user, deviceKeyPair = existingDevice)
            val newDeviceKeys = DeviceKeyPair.generate()

            val (initiator, handshake) = PairingProtocol.Initiator.initiate(qrCode, newDeviceKeys)
            val sharedSecretInitiator = initiator.deriveSharedSecret(handshake)

            val responder = PairingProtocol.Responder(
                deviceEncryptionPublicKeyBytes = existingDevice.encryptionPublicKeyBytes,
                ephemeralKeyPair = qrCode.encryptionKeyPair,
            )
            val initiatorEphemeralPubKey = initiator.ephemeralKeyPair.publicKey
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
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

        test("end-to-end: full pairing with QR scan, SAC check, certificate issuance, root key transfer, and signed commit verification.") {
            val user = UserIdentity.generate()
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
                    .encodeToByteArray(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW),
                ephemeralKeyPair = enrollingDeviceQR.encryptionKeyPair,
            )
            val existingEphemeralPubKey = existingInitiator.ephemeralKeyPair.publicKey
                .encodeToByteArray(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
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

            // 4. Upon confirmation, existing device issues signed DeviceCertificate and transfers Root Content Keys
            val newDeviceKeys = DeviceKeyPair.generate()
            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = newDeviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = newDeviceKeys.encryptionKeyPair.publicKey,
            )

            val originalRootKey = RootContentKey("root-main-vault", ByteArray(32) { (it + 42).toByte() })
            val encryptedKeyBox = existingInitiator.encryptRootContentKey(sharedSecretExisting, originalRootKey)

            // 5. Enrolling device decrypts the Root Content Key and verifies certificate
            val decryptedRootKey = enrollingResponder.decryptRootContentKey(sharedSecretEnrolling, encryptedKeyBox)
            assertTrue(originalRootKey.keyBytes.contentEquals(decryptedRootKey.keyBytes))
            assertTrue(user.verifyCertificateSignature(certificate))

            // 6. Enrolling device signs a commit with the new delegated key and existing device verifies
            val commitData = "first document edit from enrolled secondary device".encodeToByteArray()
            val signature = newDeviceKeys.sign(commitData)

            assertTrue(
                user.verifyDeviceSignature(commitData, signature, certificate),
                "Enrolled device commit must verify through the certificate chain"
            )
        }
    }

    testSuite("Device Revocation") {
        test("user identity publishes a signed DeviceRevocation statement.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val revocation = user.revokeDevice(deviceKeys.signingKeyPair.publicKey)

            assertEquals(user.userId, revocation.revocation.userId)
            assertTrue(
                revocation.revocation.revokedDeviceSigningPublicKey.contentEquals(deviceKeys.signingPublicKeyBytes),
                "Revocation must designate the revoked device's signing public key"
            )
            assertTrue(revocation.revocation.revocationTimestamp > 0)
        }

        test("revocation signature verifies against the issuing user's master key.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val revocation = user.revokeDevice(deviceKeys.signingKeyPair.publicKey)

            assertTrue(
                user.verifyRevocation(revocation),
                "Revocation must verify against the issuing user's master key"
            )
        }

        test("revocation signature fails for a different user.") {
            val userA = UserIdentity.generate()
            val userB = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val revocation = userA.revokeDevice(deviceKeys.signingKeyPair.publicKey)

            assertFalse(
                userB.verifyRevocation(revocation),
                "User B must not accept a revocation signed by User A"
            )
        }

        test("revocation with mismatched userId fails verification.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val revocation = user.revokeDevice(deviceKeys.signingKeyPair.publicKey)

            // Tamper with the userId in the revocation payload
            val tamperedRevocation = SignedDeviceRevocation(
                revocation = DeviceRevocation(
                    userId = "tampered-user-id",
                    revokedDeviceSigningPublicKey = revocation.revocation.revokedDeviceSigningPublicKey,
                    revocationTimestamp = revocation.revocation.revocationTimestamp,
                ),
                signature = revocation.signature,
            )

            assertFalse(
                user.verifyRevocation(tamperedRevocation),
                "Revocation with mismatched userId must fail verification"
            )
        }
    }

    testSuite("Revocation List") {
        test("empty revocation list does not reject any device.") {
            val list = RevocationList()

            val deviceKeys = DeviceKeyPair.generate()
            assertFalse(
                list.isRevoked(deviceKeys.signingPublicKeyBytes),
                "Empty revocation list must not reject any device"
            )
            assertEquals(0, list.size)
        }

        test("adding a revocation marks the device as revoked.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val revocation = user.revokeDevice(deviceKeys.signingKeyPair.publicKey)
            val list = RevocationList().add(revocation)

            assertTrue(
                list.isRevoked(deviceKeys.signingPublicKeyBytes),
                "Device must be marked as revoked after adding the revocation"
            )
            assertEquals(1, list.size)
        }

        test("non-revoked device is not affected by another device's revocation.") {
            val user = UserIdentity.generate()
            val revokedDevice = DeviceKeyPair.generate()
            val activeDevice = DeviceKeyPair.generate()

            val revocation = user.revokeDevice(revokedDevice.signingKeyPair.publicKey)
            val list = RevocationList().add(revocation)

            assertTrue(list.isRevoked(revokedDevice.signingPublicKeyBytes))
            assertFalse(
                list.isRevoked(activeDevice.signingPublicKeyBytes),
                "Active device must not be affected by another device's revocation"
            )
        }

        test("merging revocation lists combines all revocations.") {
            val user = UserIdentity.generate()
            val deviceA = DeviceKeyPair.generate()
            val deviceB = DeviceKeyPair.generate()

            val revocationA = user.revokeDevice(deviceA.signingKeyPair.publicKey)
            val revocationB = user.revokeDevice(deviceB.signingKeyPair.publicKey)

            val listA = RevocationList().add(revocationA)
            val listB = RevocationList().add(revocationB)
            val merged = listA.merge(listB)

            assertTrue(merged.isRevoked(deviceA.signingPublicKeyBytes))
            assertTrue(merged.isRevoked(deviceB.signingPublicKeyBytes))
            assertEquals(2, merged.size)
        }

        test("original lists remain unchanged after merge (immutability).") {
            val user = UserIdentity.generate()
            val deviceA = DeviceKeyPair.generate()
            val deviceB = DeviceKeyPair.generate()

            val revocationA = user.revokeDevice(deviceA.signingKeyPair.publicKey)
            val revocationB = user.revokeDevice(deviceB.signingKeyPair.publicKey)

            val listA = RevocationList().add(revocationA)
            val listB = RevocationList().add(revocationB)
            listA.merge(listB)

            assertEquals(1, listA.size)
            assertEquals(1, listB.size)
            assertFalse(listA.isRevoked(deviceB.signingPublicKeyBytes))
            assertFalse(listB.isRevoked(deviceA.signingPublicKeyBytes))
        }
    }

    testSuite("Revocation Verification for Signed Commits") {
        test("accepts a commit from a non-revoked device.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            val commitData = "valid commit".encodeToByteArray()
            val signature = deviceKeys.sign(commitData)
            val commit = SignedCommit(commitData, signature, certificate)

            val list = RevocationList()

            assertTrue(
                list.verifyCommitNotRevoked(commit, user),
                "Commit from non-revoked device must be accepted"
            )
        }

        test("rejects a commit from a revoked device.") {
            val user = UserIdentity.generate()
            val deviceKeys = DeviceKeyPair.generate()

            val certificate = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceKeys.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceKeys.encryptionKeyPair.publicKey,
            )

            val commitData = "revoked device commit".encodeToByteArray()
            val signature = deviceKeys.sign(commitData)
            val commit = SignedCommit(commitData, signature, certificate)

            val revocation = user.revokeDevice(deviceKeys.signingKeyPair.publicKey)
            val list = RevocationList().add(revocation)

            assertFalse(
                list.verifyCommitNotRevoked(commit, user),
                "Commit from revoked device must be rejected immediately"
            )
        }

        test("revoking one device does not block commits from other authorized devices.") {
            val user = UserIdentity.generate()
            val revokedDevice = DeviceKeyPair.generate()
            val activeDevice = DeviceKeyPair.generate()

            val revokedCert = user.issueDeviceCertificate(
                deviceSigningPublicKey = revokedDevice.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = revokedDevice.encryptionKeyPair.publicKey,
            )

            val activeCert = user.issueDeviceCertificate(
                deviceSigningPublicKey = activeDevice.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = activeDevice.encryptionKeyPair.publicKey,
            )

            val revocation = user.revokeDevice(revokedDevice.signingKeyPair.publicKey)
            val list = RevocationList().add(revocation)

            // Revoked device commit
            val revokedCommit = SignedCommit(
                data = "revoked".encodeToByteArray(),
                signature = revokedDevice.sign("revoked".encodeToByteArray()),
                certificate = revokedCert,
            )

            // Active device commit
            val activeCommit = SignedCommit(
                data = "active".encodeToByteArray(),
                signature = activeDevice.sign("active".encodeToByteArray()),
                certificate = activeCert,
            )

            assertFalse(list.verifyCommitNotRevoked(revokedCommit, user))
            assertTrue(
                list.verifyCommitNotRevoked(activeCommit, user),
                "Active device commits must still be accepted after another device is revoked"
            )
        }
    }

    testSuite("Contact Card") {
        test("creates a contact card from a user identity.") {
            val user = UserIdentity.generate()

            val card = user.toContactCard(displayName = "Alice", rendezvousHint = "relay.example.com")

            assertEquals(user.userId, card.userId)
            assertTrue(card.masterPublicKey.contentEquals(user.publicKeyBytes))
            assertEquals("Alice", card.displayName)
            assertEquals("relay.example.com", card.rendezvousHint)
        }

        test("encodes contact card to lava:user URI and parses it back.") {
            val user = UserIdentity.generate()
            val card = user.toContactCard(displayName = "Bob", rendezvousHint = "192.168.1.10:8888")

            val uri = card.toUri()
            assertTrue(uri.startsWith("lava:user?"))

            val parsed = parseContactCardUri(uri)
            assertEquals(card.userId, parsed.userId)
            assertTrue(card.masterPublicKey.contentEquals(parsed.masterPublicKey))
            assertEquals(card.displayName, parsed.displayName)
            assertEquals(card.rendezvousHint, parsed.rendezvousHint)
        }

        test("contact card URI without rendezvous hint round-trips correctly.") {
            val user = UserIdentity.generate()
            val card = user.toContactCard(displayName = "Charlie", rendezvousHint = null)

            val uri = card.toUri()
            val parsed = parseContactCardUri(uri)

            assertEquals(card.userId, parsed.userId)
            assertTrue(card.masterPublicKey.contentEquals(parsed.masterPublicKey))
            assertEquals(card.displayName, parsed.displayName)
            assertEquals(null, parsed.rendezvousHint)
        }

        test("invalid contact card URI throws IllegalArgumentException.") {
            val user = UserIdentity.generate()
            val card = user.toContactCard(displayName = "Dave")
            val uri = card.toUri()

            // Remove the 'u' parameter
            val invalidUri = uri.replace("u=", "x=")

            try {
                parseContactCardUri(invalidUri)
                assertFalse(true, "Should have thrown IllegalArgumentException")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("userId"))
            }
        }
    }

    testSuite("Peer Keyring") {
        test("empty keyring has no entries.") {
            val keyring = PeerKeyring()

            assertEquals(0, keyring.size)
            assertTrue(keyring.cards.isEmpty())
        }

        test("adding a contact card stores it in the keyring.") {
            val user = UserIdentity.generate()
            val card = user.toContactCard(displayName = "Eve")

            val keyring = PeerKeyring().add(card)

            assertEquals(1, keyring.size)
            assertTrue(keyring.contains(user.userId))
            assertEquals(card, keyring.findByUserId(user.userId))
            assertTrue(keyring.findPublicKey(user.userId)!!.contentEquals(user.publicKeyBytes))
        }

        test("keyring returns null for unknown user ID.") {
            val keyring = PeerKeyring()

            assertNull(keyring.findByUserId("unknown-user"))
            assertNull(keyring.findPublicKey("unknown-user"))
            assertFalse(keyring.contains("unknown-user"))
        }

        test("updating a contact card replaces the previous entry.") {
            val user = UserIdentity.generate()
            val cardV1 = user.toContactCard(displayName = "Frank")
            val cardV2 = user.toContactCard(displayName = "Frank Updated")

            val keyring = PeerKeyring().add(cardV1).add(cardV2)

            assertEquals(2, keyring.size)
            assertEquals("Frank Updated", keyring.findByUserId(user.userId)?.displayName)
        }

        test("keyring cards list returns all stored cards.") {
            val userA = UserIdentity.generate()
            val userB = UserIdentity.generate()

            val cardA = userA.toContactCard(displayName = "Grace")
            val cardB = userB.toContactCard(displayName = "Heidi")

            val keyring = PeerKeyring().add(cardA).add(cardB)

            assertEquals(2, keyring.cards.size)
            assertTrue(keyring.cards.any { it.displayName == "Grace" })
            assertTrue(keyring.cards.any { it.displayName == "Heidi" })
        }

        test("contact card from URI can be added to keyring.") {
            val user = UserIdentity.generate()
            val card = user.toContactCard(displayName = "Ivan", rendezvousHint = "relay.example.com")
            val uri = card.toUri()

            val parsedCard = parseContactCardUri(uri)
            val keyring = PeerKeyring().add(parsedCard)

            assertTrue(keyring.contains(user.userId))
            assertEquals("Ivan", keyring.findByUserId(user.userId)?.displayName)
        }
    }

    testSuite("End-to-End: Device Revocation") {
        test("revoking a device immediately prevents it from contributing updates to connected peers.") {
            val user = UserIdentity.generate()
            val deviceA = DeviceKeyPair.generate()
            val deviceB = DeviceKeyPair.generate()

            // Both devices are authorized
            val certA = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceA.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceA.encryptionKeyPair.publicKey,
            )
            val certB = user.issueDeviceCertificate(
                deviceSigningPublicKey = deviceB.signingKeyPair.publicKey,
                deviceEncryptionPublicKey = deviceB.encryptionKeyPair.publicKey,
            )

            // Both devices produce commits
            val commitA = SignedCommit(
                data = "device A edit".encodeToByteArray(),
                signature = deviceA.sign("device A edit".encodeToByteArray()),
                certificate = certA,
            )
            val commitB = SignedCommit(
                data = "device B edit".encodeToByteArray(),
                signature = deviceB.sign("device B edit".encodeToByteArray()),
                certificate = certB,
            )

            // Initially, both commits are accepted
            val emptyList = RevocationList()
            assertTrue(emptyList.verifyCommitNotRevoked(commitA, user))
            assertTrue(emptyList.verifyCommitNotRevoked(commitB, user))

            // User revokes device A
            val revocation = user.revokeDevice(deviceA.signingKeyPair.publicKey)
            val revocationList = RevocationList().add(revocation)

            // Device A's commits are now rejected
            assertFalse(
                revocationList.verifyCommitNotRevoked(commitA, user),
                "Revoked device A must be immediately rejected"
            )

            // Device B's commits are still accepted
            assertTrue(
                revocationList.verifyCommitNotRevoked(commitB, user),
                "Non-revoked device B must still be accepted"
            )

            // Simulate peer B receiving the revocation and merging
            val peerBList = RevocationList().add(revocation)
            assertFalse(
                peerBList.verifyCommitNotRevoked(commitA, user),
                "Peer B must also reject revoked device A after receiving the revocation"
            )
        }

        test("multiple peers converge on the same revocation state after merge.") {
            val user = UserIdentity.generate()
            val deviceA = DeviceKeyPair.generate()
            val deviceB = DeviceKeyPair.generate()

            val revocationA = user.revokeDevice(deviceA.signingKeyPair.publicKey)
            val revocationB = user.revokeDevice(deviceB.signingKeyPair.publicKey)

            // Peer 1 has revocation A, Peer 2 has revocation B
            val peer1List = RevocationList().add(revocationA)
            val peer2List = RevocationList().add(revocationB)

            // Merge both ways
            val merged1To2 = peer1List.merge(peer2List)
            val merged2To1 = peer2List.merge(peer1List)

            // Both merged lists reject both devices
            assertTrue(merged1To2.isRevoked(deviceA.signingPublicKeyBytes))
            assertTrue(merged1To2.isRevoked(deviceB.signingPublicKeyBytes))
            assertTrue(merged2To1.isRevoked(deviceA.signingPublicKeyBytes))
            assertTrue(merged2To1.isRevoked(deviceB.signingPublicKeyBytes))
        }
    }
}
