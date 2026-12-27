package io.github.ptitjes.lava.core.foundation.storage

import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

/**
 * A decorating [DurableStore] that namespaces all [StoreKey] names with [prefix].
 *
 * Raw byte payloads are passed through directly to [delegate] without CBOR serialization or
 * wrapping.
 */
public open class PrefixedDurableStore(
    private val delegate: DurableStore,
    private val prefix: String = DEFAULT_PREFIX,
) : DurableStore {
    public companion object {
        public const val DEFAULT_PREFIX: String = "kuilt/"
    }

    private fun resolveKey(key: StoreKey): StoreKey =
        if (prefix.isEmpty()) key else StoreKey("$prefix${key.name}")

    override suspend fun read(key: StoreKey): ByteArray? = delegate.read(resolveKey(key))

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        delegate.write(resolveKey(key), bytes)
    }

    override suspend fun delete(key: StoreKey) {
        delegate.delete(resolveKey(key))
    }
}

/** Decorates this [DurableStore] with [PrefixedDurableStore] using [prefix]. */
internal fun DurableStore.prefixed(
    prefix: String = PrefixedDurableStore.DEFAULT_PREFIX,
): PrefixedDurableStore = PrefixedDurableStore(this, prefix)
