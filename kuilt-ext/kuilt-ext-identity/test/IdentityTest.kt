package us.tractat.kuilt.ext.identity

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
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
            val sameIdentity = UserIdentity(identity.keyPair)
            assertEquals(identity.userId, sameIdentity.userId)
            assertTrue(identity.publicKeyBytes.contentEquals(sameIdentity.publicKeyBytes))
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
                deviceKeys.signingKeyPair.publicKey.signatureVerifier().tryVerifySignatureBlocking(data, signature),
                "Device signature must verify against its own public key"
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
                qrCode.encryptionKeyPair.publicKey.encodeToByteArrayBlocking(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW).size,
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
                .encodeToByteArrayBlocking(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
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
                .encodeToByteArrayBlocking(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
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
                    .encodeToByteArrayBlocking(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW),
                ephemeralKeyPair = enrollingDeviceQR.encryptionKeyPair,
            )
            val existingEphemeralPubKey = existingInitiator.ephemeralKeyPair.publicKey
                .encodeToByteArrayBlocking(dev.whyoleg.cryptography.algorithms.XDH.PublicKey.Format.RAW)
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
}
