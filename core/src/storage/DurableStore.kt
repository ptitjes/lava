package io.github.ptitjes.lava.core.storage

import io.github.ptitjes.lava.core.document.DocSyncSummary
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.tree.RootManifest
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ByteArraySerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.cbor.Cbor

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
private val StoreCbor: Cbor = Cbor { ignoreUnknownKeys = true }

@OptIn(ExperimentalSerializationApi::class)
public fun <T : Any> StoreKey<T>.encode(value: T): ByteArray =
    StoreCbor.encodeToByteArray(serializer, value)

@OptIn(ExperimentalSerializationApi::class)
public fun <T : Any> StoreKey<T>.decode(bytes: ByteArray): T =
    StoreCbor.decodeFromByteArray(serializer, bytes)

/** Standardized deterministic store key conventions across Lava. */
public object DurableStoreKeys {
    public const val ROOT_SYNC_METADATA_PREFIX: String = "sync/roots/"

    public object IdentityDeviceKey :
        StoreKey<ByteArray>("identity/device-key.enc", ByteArraySerializer())

    public object KeyringContacts :
        StoreKey<ByteArray>("keyring/contacts.crdt", ByteArraySerializer())

    public fun rootManifest(rootId: RootId): StoreKey<RootManifest> =
        StoreKey("roots/${rootId.value}/manifest.json", RootManifest.serializer())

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

    public fun docMeta(docId: DocId): StoreKey<DocumentMetadata> =
        StoreKey("docs/${docId.value}/meta.json", DocumentMetadata.serializer())

    public fun docSyncSummary(docId: DocId): StoreKey<DocSyncSummary> =
        StoreKey("docs/${docId.value}/sync-summary.cbor", DocSyncSummary.serializer())

    public fun identityDeviceKey(): StoreKey<ByteArray> = IdentityDeviceKey

    public fun keyringContacts(): StoreKey<ByteArray> = KeyringContacts
}

public interface DurableStore : AutoCloseable {
    public suspend fun <T : Any> read(key: StoreKey<T>): T?

    public suspend fun <T : Any> write(key: StoreKey<T>, value: T)

    public suspend fun delete(key: StoreKey<*>)

    public suspend fun list(prefix: String = ""): List<String>

    override fun close() {}
}

public class InMemoryDurableStore : DurableStore {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val data = mutableMapOf<String, ByteArray>()

    override suspend fun <T : Any> read(key: StoreKey<T>): T? = mutex.withLock {
        data[key.path]?.let { key.decode(it) }
    }

    override suspend fun <T : Any> write(key: StoreKey<T>, value: T): Unit = mutex.withLock {
        data[key.path] = key.encode(value)
    }

    override suspend fun delete(key: StoreKey<*>): Unit = mutex.withLock {
        data.remove(key.path)
    }

    override suspend fun list(prefix: String): List<String> = mutex.withLock {
        data.keys.filter { it.startsWith(prefix) }.sorted()
    }

    override fun close() {
        // Intentionally no-op to preserve persistent data across engine close/restart cycles
    }
}

/**
 * A crash-simulating durable store wrapper for verifying recovery after sudden process kills and
 * partial write failures.
 */
public class CrashSimulatedDurableStore(
    private val delegate: DurableStore = InMemoryDurableStore(),
) : DurableStore {
    private var failNextWriteAtOffset: Int? = null
    private var isKilled: Boolean = false

    public fun failNextWrite(atByteOffset: Int = 0) {
        failNextWriteAtOffset = atByteOffset
    }

    public fun simulateProcessKill() {
        isKilled = true
    }

    public fun restart(): CrashSimulatedDurableStore {
        isKilled = false
        failNextWriteAtOffset = null
        return this
    }

    override suspend fun <T : Any> read(key: StoreKey<T>): T? {
        check(!isKilled) { "Process is dead from simulated crash" }
        return delegate.read(key)
    }

    override suspend fun <T : Any> write(key: StoreKey<T>, value: T) {
        check(!isKilled) { "Process is dead from simulated crash" }
        val failOffset = failNextWriteAtOffset
        if (failOffset != null) {
            failNextWriteAtOffset = null
            simulateProcessKill()
            error("Simulated process crash during write to ${key.path} at byte offset $failOffset")
        }
        delegate.write(key, value)
    }

    override suspend fun delete(key: StoreKey<*>) {
        check(!isKilled) { "Process is dead from simulated crash" }
        delegate.delete(key)
    }

    override suspend fun list(prefix: String): List<String> {
        check(!isKilled) { "Process is dead from simulated crash" }
        return delegate.list(prefix).filter { !it.startsWith("staging/") }
    }

    override fun close() {
        delegate.close()
    }
}
