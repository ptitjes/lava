package io.github.ptitjes.lava.core.foundation.storage

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.store.DurableStore as KuiltDurableStore
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

public open class StoreKey<T : Any>(
    public val path: String,
    public val serializer: KSerializer<T>,
) {
    init {
        require(path.isNotBlank()) { "StoreKey path cannot be blank" }
        require(!path.startsWith("/")) { "StoreKey path must be relative: $path" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StoreKey<*>) return false
        return path == other.path
    }

    override fun hashCode(): Int = path.hashCode()

    override fun toString(): String = path
}

@OptIn(ExperimentalSerializationApi::class)
internal val StoreCbor: Cbor = Cbor { ignoreUnknownKeys = true }

@OptIn(ExperimentalSerializationApi::class)
public fun <T : Any> StoreKey<T>.encode(value: T): ByteArray =
    StoreCbor.encodeToByteArray(serializer, value)

@OptIn(ExperimentalSerializationApi::class)
public fun <T : Any> StoreKey<T>.decode(bytes: ByteArray): T =
    StoreCbor.decodeFromByteArray(serializer, bytes)

/** Standardized deterministic store key conventions across Lava. */
@Suppress("TooManyFunctions")
public object DurableStoreKeys {
    public const val ROOT_SYNC_METADATA_PREFIX: String = "sync/roots/"

    public object IdentityDeviceKey :
        StoreKey<ByteArray>("identity/device-key.enc", ByteArraySerializer())

    public object KeyringContacts :
        StoreKey<ByteArray>("keyring/contacts.crdt", ByteArraySerializer())

    public fun rootTree(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("roots/${rootId.value}/tree.crdt", ByteArraySerializer())

    public fun rootNodeMeta(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("roots/${rootId.value}/node-meta.crdt", ByteArraySerializer())

    public fun rootKinds(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("roots/${rootId.value}/kinds.json", ByteArraySerializer())

    public fun rootClock(rootId: RootId): StoreKey<Long> =
        StoreKey("roots/${rootId.value}/clock.meta", Long.serializer())

    public fun rootPolicy(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("roots/${rootId.value}/policy.crdt", ByteArraySerializer())

    public fun rootSyncMetadata(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("${ROOT_SYNC_METADATA_PREFIX}${rootId.value}.json", ByteArraySerializer())

    public fun rootContentKey(rootId: RootId): StoreKey<ByteArray> =
        StoreKey("keys/roots/${rootId.value}.bin", ByteArraySerializer())

    public fun docContent(docId: DocId): StoreKey<ByteArray> =
        StoreKey("docs/${docId.value}/content.crdt", ByteArraySerializer())

    public fun docText(docId: DocId): StoreKey<String> =
        StoreKey("docs/${docId.value}/content.txt", String.serializer())

    public fun docFrontier(docId: DocId): StoreKey<ByteArray> =
        StoreKey("docs/${docId.value}/frontier.clock", ByteArraySerializer())

    public fun identityDeviceKey(): StoreKey<ByteArray> = IdentityDeviceKey

    public fun keyringContacts(): StoreKey<ByteArray> = KeyringContacts
}

public interface DurableStore : KuiltDurableStore, AutoCloseable {
    public suspend fun <T : Any> read(key: StoreKey<T>): T? =
        read(KuiltStoreKey(key.path))?.let { key.decode(it) }

    public suspend fun <T : Any> write(key: StoreKey<T>, value: T) {
        write(KuiltStoreKey(key.path), key.encode(value))
    }

    public suspend fun delete(key: StoreKey<*>) {
        delete(KuiltStoreKey(key.path))
    }

    public suspend fun list(prefix: String = ""): List<String>

    override fun close() {}
}

public class InMemoryDurableStore : DurableStore {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val data = mutableMapOf<String, ByteArray>()

    override suspend fun read(key: KuiltStoreKey): ByteArray? = mutex.withLock {
        data[key.name]?.copyOf()
    }

    override suspend fun write(key: KuiltStoreKey, bytes: ByteArray): Unit = mutex.withLock {
        data[key.name] = bytes.copyOf()
    }

    override suspend fun delete(key: KuiltStoreKey): Unit = mutex.withLock {
        data.remove(key.name)
    }

    override suspend fun list(prefix: String): List<String> = mutex.withLock {
        data.keys.filter { it.startsWith(prefix) }.sorted()
    }

    override fun close() {
        // Intentionally no-op to preserve persistent data across engine close/restart cycles
    }
}
