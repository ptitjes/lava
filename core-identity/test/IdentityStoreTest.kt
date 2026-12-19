package io.github.ptitjes.lava.core.identity

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.read
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.store.InMemoryDurableStore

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
            assertNotNull(identityState.masterPublicKeyHex)
            assertNotNull(identityState.deviceSigningPublicKeyHex)
            assertNotNull(identityState.deviceEncryptionPublicKeyHex)

            val peerId = identityStore.getPeerId()
            assertTrue(peerId.startsWith("peer-${identityState.userId.take(8)}"))

            // Verify written to durable store
            val self = store.read(LavaIdentityStore.Companion.SelfIdentityKey)
            assertNotNull(self)

            identityStore.close()
        }

        test("reloads existing identity and certificate across store restart") {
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
            assertEquals(state1.masterPublicKeyHex, state2.masterPublicKeyHex)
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
            assertEquals(restoredState.masterPublicKeyHex, persistedState.masterPublicKeyHex)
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
