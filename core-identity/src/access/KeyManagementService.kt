package io.github.ptitjes.lava.core.access

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.StoreKey
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ByteArraySerializer
import us.tractat.kuilt.seal.SealPrivateKey
import us.tractat.kuilt.seal.SealPublicKey
import us.tractat.kuilt.seal.SealedBox

public interface KeyManagementService {
    public suspend fun generateAndStoreRootContentKey(rootId: RootId, epoch: Long = 1L): ByteArray

    public suspend fun getOrCreateRootContentKey(rootId: RootId, epoch: Long = 1L): ByteArray

    public suspend fun getRootContentKey(rootId: RootId, epoch: Long? = null): ByteArray?

    public suspend fun storeRootContentKey(rootId: RootId, epoch: Long, key: ByteArray)

    public suspend fun sealKeyBox(
        rootId: RootId,
        rootContentKey: ByteArray,
        epoch: Long,
        recipientEncryptionPublicKey: ByteArray,
    ): EncryptedKeyBox

    public suspend fun unsealKeyBox(
        rootId: RootId,
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: ByteArray? = null,
    ): ByteArray?
}

public fun KeyManagementService(
    store: DurableStore,
    identityStore: IdentityStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): KeyManagementService = LavaKeyManagementService(store, identityStore, dispatcher)

public fun KeyManagementService(
    store: DurableStore,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): KeyManagementService =
    LavaKeyManagementService(store, LavaIdentityStore(store, dispatcher), dispatcher)

@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<KeyManagementService>())
@Inject
public class LavaKeyManagementService(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : KeyManagementService {

    private val mutex = Mutex()

    private fun contentKeyStoreKey(rootId: RootId): StoreKey<ByteArray> =
        DurableStoreKeys.rootContentKey(rootId)

    private fun epochKeyStoreKey(rootId: RootId, epoch: Long): StoreKey<ByteArray> =
        StoreKey("keys/roots/${rootId.value}/epoch-$epoch.key", ByteArraySerializer())

    override suspend fun generateAndStoreRootContentKey(rootId: RootId, epoch: Long): ByteArray =
        withContext(dispatcher) {
            mutex.withLock {
                val key = RootAccessPolicy.generateRootContentKey()
                store.write(contentKeyStoreKey(rootId), key)
                store.write(epochKeyStoreKey(rootId, epoch), key)
                key
            }
        }

    override suspend fun getOrCreateRootContentKey(rootId: RootId, epoch: Long): ByteArray =
        withContext(dispatcher) {
            mutex.withLock {
                val existing = store.read(contentKeyStoreKey(rootId))
                if (existing != null && existing.size == 32 && existing.any { it != 0.toByte() }) {
                    return@withLock existing
                }
                val key = RootAccessPolicy.generateRootContentKey()
                store.write(contentKeyStoreKey(rootId), key)
                store.write(epochKeyStoreKey(rootId, epoch), key)
                key
            }
        }

    override suspend fun getRootContentKey(rootId: RootId, epoch: Long?): ByteArray? =
        withContext(dispatcher) {
            mutex.withLock {
                if (epoch != null) {
                    store.read(epochKeyStoreKey(rootId, epoch))
                        ?: store.read(contentKeyStoreKey(rootId))
                } else {
                    store.read(contentKeyStoreKey(rootId))
                }
            }
        }

    override suspend fun storeRootContentKey(rootId: RootId, epoch: Long, key: ByteArray): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                store.write(contentKeyStoreKey(rootId), key)
                store.write(epochKeyStoreKey(rootId, epoch), key)
            }
        }

    override suspend fun sealKeyBox(
        rootId: RootId,
        rootContentKey: ByteArray,
        epoch: Long,
        recipientEncryptionPublicKey: ByteArray,
    ): EncryptedKeyBox =
        withContext(dispatcher) {
            val recipientPublicKey = SealPublicKey.decode(recipientEncryptionPublicKey)
            val associatedData = "lava:root-key:${rootId.value}:$epoch".encodeToByteArray()
            val sealedBytes = SealedBox.seal(recipientPublicKey, rootContentKey, associatedData)
            EncryptedKeyBox(
                epoch = epoch,
                sealedBytes = sealedBytes,
            )
        }

    override suspend fun unsealKeyBox(
        rootId: RootId,
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: ByteArray?,
    ): ByteArray? =
        withContext(dispatcher) {
            runCatching {
                val privateKeyBytes =
                    recipientPrivateKey
                        ?: identityStore.getLocalDeviceKeyPair().encryptionPrivateKeyBytes

                val sealPrivateKey = SealPrivateKey.decodePkcs8(privateKeyBytes)
                val associatedData =
                    "lava:root-key:${rootId.value}:${keyBox.epoch}".encodeToByteArray()
                SealedBox.open(sealPrivateKey, keyBox.sealedBytes, associatedData)
            }
                .getOrNull()
        }
}
