package io.github.ptitjes.lava.core.foundation.storage

import kotlinx.serialization.builtins.ByteArraySerializer
import us.tractat.kuilt.store.DurableStore as KuiltDurableStore
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

/** An adapter bridging Lava's [DurableStore] to Kuilt's [KuiltDurableStore] contract. */
public class KuiltDurableStoreAdapter(
    private val delegate: DurableStore,
    private val prefix: String = DEFAULT_PREFIX,
) : KuiltDurableStore {
    public companion object {
        public const val DEFAULT_PREFIX: String = "kuilt/"
    }

    private fun resolveKey(key: KuiltStoreKey): StoreKey<ByteArray> {
        val path = if (prefix.isEmpty()) key.name else "$prefix${key.name}"
        return StoreKey(path, ByteArraySerializer())
    }

    override suspend fun read(key: KuiltStoreKey): ByteArray? {
        return delegate.read(resolveKey(key))
    }

    override suspend fun write(key: KuiltStoreKey, bytes: ByteArray) {
        delegate.write(resolveKey(key), bytes)
    }

    override suspend fun delete(key: KuiltStoreKey) {
        delegate.delete(resolveKey(key))
    }
}

public typealias SqliteKuiltDurableStoreAdapter = KuiltDurableStoreAdapter

/** Bridges this Lava [DurableStore] to Kuilt's [KuiltDurableStore] interface. */
public fun DurableStore.asKuiltDurableStore(
    prefix: String = KuiltDurableStoreAdapter.DEFAULT_PREFIX,
): KuiltDurableStore = KuiltDurableStoreAdapter(this, prefix)
