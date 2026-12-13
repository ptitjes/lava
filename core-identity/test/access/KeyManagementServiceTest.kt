package io.github.ptitjes.lava.core.access

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.store.StoreKey
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val KeyManagementServiceTest by testSuite {
    testSuite("Key generation, epoch persistence, and sealing") {
        test("generates and persists 32-byte content key across epochs") {
            val store = InMemoryDurableStore()
            val identityStore = IdentityStore(store, Dispatchers.Default)
            val kms = KeyManagementService(store, identityStore, Dispatchers.Default)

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

            // Verify raw byte storage without CBOR double-encoding envelope
            val rawContentKey = store.read(DurableStoreKeys.rootContentKey(rootId))
            assertNotNull(rawContentKey)
            assertEquals(32, rawContentKey.size)
            assertTrue(keyEpoch2.contentEquals(rawContentKey))

            val rawEpoch1Key = store.read(StoreKey("keys/roots/${rootId.value}/epoch-1.key"))
            assertNotNull(rawEpoch1Key)
            assertEquals(32, rawEpoch1Key.size)
            assertTrue(keyEpoch1.contentEquals(rawEpoch1Key))
        }

        test("seals and unseals key box with kuilt-seal and AAD") {
            val store = InMemoryDurableStore()
            val identityStore = IdentityStore(store, Dispatchers.Default)
            val kms = KeyManagementService(store, identityStore, Dispatchers.Default)

            val rootId = RootId("root-test-kms")
            val recipientPrivateKey = SealPrivateKey.generate()
            val contentKey = RootAccessPolicy.generateRootContentKey()

            val keyBox = kms.sealKeyBox(
                rootId = rootId,
                rootContentKey = contentKey,
                epoch = 1L,
                recipientEncryptionPublicKey = recipientPrivateKey.publicKey.encoded(),
            )

            assertEquals(1L, keyBox.epoch)
            assertTrue(keyBox.sealedBytes.isNotEmpty())

            val unsealed = kms.unsealKeyBox(
                rootId = rootId,
                keyBox = keyBox,
                recipientPrivateKey = recipientPrivateKey.encodePkcs8(),
            )

            assertNotNull(unsealed)
            assertTrue(contentKey.contentEquals(unsealed))

            // Mismatched rootId must fail unsealing
            val unsealedWrongRoot = kms.unsealKeyBox(
                rootId = RootId("different-root"),
                keyBox = keyBox,
                recipientPrivateKey = recipientPrivateKey.encodePkcs8(),
            )
            assertNull(unsealedWrongRoot)
        }
    }
}
