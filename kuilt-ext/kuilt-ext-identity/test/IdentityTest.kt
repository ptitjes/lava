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
}
