package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.foundation.storage.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val IdentityStoreTest by testSuite {

    testSuite("IdentityStore initialization and bootstrapping") {
        test("generates and persists fresh identity and device keys on first access") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)

            val identityState = identityStore.getOrCreateIdentity()
            assertNotNull(identityState.userId)
            assertEquals(16, identityState.userId.length)
            assertNotNull(identityState.masterPublicKeyHex)
            assertNotNull(identityState.deviceSigningPublicKeyHex)
            assertNotNull(identityState.deviceEncryptionPublicKeyHex)

            val peerId = identityStore.getPeerId()
            assertTrue(peerId.startsWith("peer-${identityState.userId.take(8)}"))

            val cert = identityStore.getDeviceCertificate()
            assertNotNull(cert)
            assertEquals(identityState.userId, cert.payload.userId)

            // Verify written to durable store
            val self = store.read(LavaIdentityStore.Companion.SelfIdentityKey)
            assertNotNull(self)

            identityStore.close()
        }

        test("reloads existing identity and certificate across store restart") {
            val store = InMemoryDurableStore()
            val identityStore1 = LavaIdentityStore(store)
            val state1 = identityStore1.getOrCreateIdentity()
            val peerId1 = identityStore1.getPeerId()
            val secret1 = identityStore1.getPersonalSyncSecret()
            assertEquals(32, secret1.size)
            identityStore1.close()

            val identityStore2 = LavaIdentityStore(store)
            val state2 = identityStore2.getOrCreateIdentity()
            val peerId2 = identityStore2.getPeerId()
            val secret2 = identityStore2.getPersonalSyncSecret()

            assertEquals(state1.userId, state2.userId)
            assertEquals(state1.masterPublicKeyHex, state2.masterPublicKeyHex)
            assertEquals(state1.deviceSigningPublicKeyHex, state2.deviceSigningPublicKeyHex)
            assertEquals(peerId1, peerId2)
            assertTrue(secret1.contentEquals(secret2))

            identityStore2.close()
        }
    }

    testSuite("Certificate issuance and delegated identity import") {
        test("issues valid DeviceCertificate for a remote device") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store)
            val state = identityStore.getOrCreateIdentity()

            val remoteDeviceKeys = DeviceKeyPair.generate()
            val signingHex = remoteDeviceKeys.signingPublicKeyBytes.toHexString()
            val encryptionHex = remoteDeviceKeys.encryptionPublicKeyBytes.toHexString()

            val cert = identityStore.issueCertificateForDevice(signingHex, encryptionHex)
            assertEquals(state.userId, cert.payload.userId)
            assertTrue(cert.payload.deviceSigningPublicKey.contentEquals(remoteDeviceKeys.signingPublicKeyBytes))
            assertTrue(cert.payload.deviceEncryptionPublicKey.contentEquals(remoteDeviceKeys.encryptionPublicKeyBytes))

            // Verify certificate signature against master public key
            val masterPubKeyBytes = state.masterPublicKeyHex.hexToByteArray()
            assertTrue(UserIdentity.verifyCertificateSignature(masterPubKeyBytes, cert))

            identityStore.close()
        }

        test("imports delegated identity and updates identityState and certificate") {
            val primaryStore = InMemoryDurableStore()
            val primaryIdentityStore = LavaIdentityStore(primaryStore)
            val primaryState = primaryIdentityStore.getOrCreateIdentity()

            val secondaryStore = InMemoryDurableStore()
            val secondaryIdentityStore = LavaIdentityStore(secondaryStore)
            val secondaryState = secondaryIdentityStore.getOrCreateIdentity()

            val cert = primaryIdentityStore.issueCertificateForDevice(
                signingPubKeyHex = secondaryState.deviceSigningPublicKeyHex!!,
                encryptionPubKeyHex = secondaryState.deviceEncryptionPublicKeyHex!!,
            )

            val imported = secondaryIdentityStore.importDelegatedIdentity(
                masterPublicKeyHex = primaryState.masterPublicKeyHex,
                deviceCertificate = cert,
            )
            assertTrue(imported)

            val updatedSecondaryState = secondaryIdentityStore.getOrCreateIdentity()
            assertEquals(primaryState.userId, updatedSecondaryState.userId)
            assertEquals(primaryState.masterPublicKeyHex, updatedSecondaryState.masterPublicKeyHex)
            assertEquals(secondaryState.deviceSigningPublicKeyHex, updatedSecondaryState.deviceSigningPublicKeyHex)

            primaryIdentityStore.close()
            secondaryIdentityStore.close()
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
        test("restores exact UserMasterIdentity with fresh DeviceKey and DeviceCertificate and persists across restart") {
            val (originalUser, recoveryPhrase) = UserIdentity.generateWithRecoveryPhrase()

            val store = InMemoryDurableStore()
            val identityStore1 = LavaIdentityStore(store)
            val initialState = identityStore1.getOrCreateIdentity()

            val restoredState = identityStore1.restoreFromRecoveryPhrase(recoveryPhrase.phrase)

            assertEquals(originalUser.userId, restoredState.userId)
            assertEquals(originalUser.publicKeyBytes.toHexString(), restoredState.masterPublicKeyHex)
            assertNotEquals(initialState.deviceSigningPublicKeyHex, restoredState.deviceSigningPublicKeyHex)
            assertNotEquals(initialState.deviceEncryptionPublicKeyHex, restoredState.deviceEncryptionPublicKeyHex)

            val (loadedUser, loadedDevice) = identityStore1.getOrLoadIdentity()
            assertTrue(originalUser.publicKeyBytes.contentEquals(loadedUser.publicKeyBytes))
            assertTrue(originalUser.privateKeyBytes.contentEquals(loadedUser.privateKeyBytes))

            val cert = identityStore1.getDeviceCertificate()
            assertNotNull(cert)
            assertEquals(originalUser.userId, cert.payload.userId)
            assertTrue(originalUser.verifyCertificateSignature(cert))
            assertTrue(cert.payload.deviceSigningPublicKey.contentEquals(loadedDevice.signingPublicKeyBytes))
            identityStore1.close()

            // Reopen store and verify restored identity state persists
            val identityStore2 = LavaIdentityStore(store)
            val persistedState = identityStore2.getOrCreateIdentity()
            assertEquals(restoredState.userId, persistedState.userId)
            assertEquals(restoredState.masterPublicKeyHex, persistedState.masterPublicKeyHex)
            assertEquals(restoredState.deviceSigningPublicKeyHex, persistedState.deviceSigningPublicKeyHex)
            assertEquals(restoredState.deviceEncryptionPublicKeyHex, persistedState.deviceEncryptionPublicKeyHex)

            val (reloadedUser, _) = identityStore2.getOrLoadIdentity()
            assertTrue(originalUser.privateKeyBytes.contentEquals(reloadedUser.privateKeyBytes))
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
