package io.github.ptitjes.lava.core.foundation.storage

import us.tractat.kuilt.store.DurableStore as KuiltDurableStore

/** An adapter bridging Lava's [DurableStore] to Kuilt's [KuiltDurableStore] contract. */
public class KuiltDurableStoreAdapter(
    delegate: KuiltDurableStore,
    prefix: String = DEFAULT_PREFIX,
) : PrefixedDurableStore(delegate, prefix) {
    public companion object {
        public const val DEFAULT_PREFIX: String = PrefixedDurableStore.DEFAULT_PREFIX
    }
}

public typealias SqliteKuiltDurableStoreAdapter = KuiltDurableStoreAdapter

/** Bridges this Lava [DurableStore] to Kuilt's [KuiltDurableStore] interface. */
public fun KuiltDurableStore.asKuiltDurableStore(
    prefix: String = KuiltDurableStoreAdapter.DEFAULT_PREFIX,
): KuiltDurableStore = KuiltDurableStoreAdapter(this, prefix)
