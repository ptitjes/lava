package io.github.ptitjes.lava.core.foundation.storage

import io.github.ptitjes.lava.core.foundation.LavaCbor
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

/** A typed key wrapping Kuilt's [StoreKey] and a [KSerializer] for CBOR serialization. */
public open class TypedStoreKey<T : Any>(
    public val path: String,
    public val serializer: KSerializer<T>,
) {
    public val key: StoreKey
        get() = StoreKey(path)

    init {
        require(path.isNotBlank()) { "TypedStoreKey path cannot be blank" }
        require(!path.startsWith("/")) { "TypedStoreKey path must be relative: $path" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TypedStoreKey<*>) return false
        return path == other.path
    }

    override fun hashCode(): Int = path.hashCode()

    override fun toString(): String = path

    public companion object {
        public operator fun <T : Any> invoke(
            key: StoreKey,
            serializer: KSerializer<T>,
        ): TypedStoreKey<T> = TypedStoreKey(key.name, serializer)
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal fun <T : Any> TypedStoreKey<T>.encode(value: T): ByteArray =
    LavaCbor.encodeToByteArray(serializer, value)

@OptIn(ExperimentalSerializationApi::class)
internal fun <T : Any> TypedStoreKey<T>.decode(bytes: ByteArray): T =
    LavaCbor.decodeFromByteArray(serializer, bytes)

/** Reads and CBOR-decodes the value stored at [key], or returns `null` if absent. */
public suspend fun <T : Any> DurableStore.read(key: TypedStoreKey<T>): T? =
    read(key.key)?.let { key.decode(it) }

/** CBOR-encodes [value] and writes it to [key]. */
public suspend fun <T : Any> DurableStore.write(key: TypedStoreKey<T>, value: T) {
    write(key.key, key.encode(value))
}

/** Deletes the entry at [key] if present. */
public suspend fun DurableStore.delete(key: TypedStoreKey<*>) {
    delete(key.key)
}
