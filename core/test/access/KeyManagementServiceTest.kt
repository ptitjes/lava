package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.DeviceKeyPair
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlinx.coroutines.Dispatchers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val KeyManagementServiceTest by testSuite {
    testSuite("Key generation, epoch persistence, and sealing") {
        test("generates and persists 32-byte content key across epochs") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store, Dispatchers.Default)
            val kms = LavaKeyManagementService(store, identityStore, Dispatchers.Default)

            val rootId = RootId("root-test-kms")
            val keyEpoch1 = kms.generateAndStoreRootContentKey(rootId, epoch = 1L)
            assertEquals(32, keyEpoch1.size)

            val retrieved1 = kms.getRootContentKey(rootId, epoch = 1L)
            assertNotNull(retrieved1)
            assertTrue(keyEpoch1.contentEquals(retrieved1))

            val keyEpoch2 = kms.generateAndStoreRootContentKey(rootId, epoch = 2L)
            assertEquals(32, keyEpoch2.size)

            val retrievedEpoch1 = kms.getRootContentKey(rootId, epoch = 1L)
            assertNotNull(retrievedEpoch1)
            assertTrue(keyEpoch1.contentEquals(retrievedEpoch1))

            val retrievedEpoch2 = kms.getRootContentKey(rootId, epoch = 2L)
            assertNotNull(retrievedEpoch2)
            assertTrue(keyEpoch2.contentEquals(retrievedEpoch2))
        }

        test("seals and unseals key box with X25519 and AEAD") {
            val store = InMemoryDurableStore()
            val identityStore = LavaIdentityStore(store, Dispatchers.Default)
            val kms = LavaKeyManagementService(store, identityStore, Dispatchers.Default)

            val recipientKeyPair = DeviceKeyPair.generate()
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = kms.sealKeyBox(
                rootContentKey = contentKey,
                epoch = 1L,
                recipientEncryptionPublicKey = recipientKeyPair.encryptionPublicKeyBytes,
            )

            assertEquals(1L, keyBox.epoch)
            assertEquals(32, keyBox.ephemeralSenderPubKey.size)
            assertEquals(12, keyBox.nonce.size)

            val unsealed = kms.unsealKeyBox(
                keyBox = keyBox,
                recipientPrivateKey = recipientKeyPair.encryptionPrivateKeyBytes,
            )

            assertNotNull(unsealed)
            assertTrue(contentKey.contentEquals(unsealed))
        }
    }
}
