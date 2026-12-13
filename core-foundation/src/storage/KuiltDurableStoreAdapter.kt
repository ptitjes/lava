package io.github.ptitjes.lava.core.foundation.storage

import kotlinx.serialization.builtins.ByteArraySerializer
import us.tractat.kuilt.store.DurableStore as KuiltDurableStore
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

/** An adapter bridging Lava's [DurableStore] to Kuilt's [KuiltDurableStore] contract. */
public class KuiltDurableStoreAdapter(
    private val delegate: DurableStore,
) : KuiltDurableStore {
    override suspend fun read(key: KuiltStoreKey): ByteArray? {
        return delegate.read(StoreKey(key.name, ByteArraySerializer()))
    }

    override suspend fun write(key: KuiltStoreKey, bytes: ByteArray) {
        delegate.write(StoreKey(key.name, ByteArraySerializer()), bytes)
    }

    override suspend fun delete(key: KuiltStoreKey) {
        delegate.delete(StoreKey(key.name, ByteArraySerializer()))
    }
}

public typealias SqliteKuiltDurableStoreAdapter = KuiltDurableStoreAdapter

/** Bridges this Lava [DurableStore] to Kuilt's [KuiltDurableStore] interface. */
public fun DurableStore.asKuiltDurableStore(): KuiltDurableStore = KuiltDurableStoreAdapter(this)
