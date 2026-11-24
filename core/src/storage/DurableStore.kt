package io.github.ptitjes.lava.core.storage

import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import kotlin.jvm.JvmInline
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
@JvmInline
public value class StoreKey(public val path: String) {
    init {
        require(path.isNotBlank()) { "StoreKey path cannot be blank" }
        require(!path.startsWith("/")) { "StoreKey path must be relative: $path" }
    }

    override fun toString(): String = path
}

/** Standardized deterministic store key conventions across Lava. */
public object DurableStoreKeys {
    public const val ROOT_SYNC_METADATA_PREFIX: String = "sync/roots/"

    public fun rootManifest(rootId: RootId): StoreKey =
        StoreKey("roots/${rootId.value}/manifest.json")

    public fun rootTree(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/tree.crdt")

    public fun rootNodeMeta(rootId: RootId): StoreKey =
        StoreKey("roots/${rootId.value}/node-meta.crdt")

    public fun rootKinds(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/kinds.json")

    public fun rootClock(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/clock.meta")

    public fun rootPolicy(rootId: RootId): StoreKey = StoreKey("roots/${rootId.value}/policy.crdt")

    public fun rootSyncMetadata(rootId: RootId): StoreKey =
        StoreKey("${ROOT_SYNC_METADATA_PREFIX}${rootId.value}.json")

    public fun rootContentKey(rootId: RootId): StoreKey = StoreKey("keys/roots/${rootId.value}.bin")

    public fun docContent(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/content.crdt")

    public fun docText(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/content.txt")

    public fun docFrontier(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/frontier.clock")

    public fun docMeta(docId: DocId): StoreKey = StoreKey("docs/${docId.value}/meta.json")

    public fun docSyncSummary(docId: DocId): StoreKey =
        StoreKey("docs/${docId.value}/sync-summary.cbor")

    public fun identityDeviceKey(): StoreKey = StoreKey("identity/device-key.enc")

    public fun keyringContacts(): StoreKey = StoreKey("keyring/contacts.crdt")
}

public interface DurableStore : AutoCloseable {
    public suspend fun read(key: StoreKey): ByteArray?

    public suspend fun write(key: StoreKey, bytes: ByteArray)

    public suspend fun delete(key: StoreKey)

    public suspend fun list(prefix: String = ""): List<StoreKey>

    override fun close() {}
}

public class InMemoryDurableStore : DurableStore {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val data = mutableMapOf<String, ByteArray>()

    override suspend fun read(key: StoreKey): ByteArray? = mutex.withLock {
        data[key.path]?.copyOf()
    }

    override suspend fun write(key: StoreKey, bytes: ByteArray): Unit = mutex.withLock {
        data[key.path] = bytes.copyOf()
    }

    override suspend fun delete(key: StoreKey): Unit = mutex.withLock {
        data.remove(key.path)
    }

    override suspend fun list(prefix: String): List<StoreKey> = mutex.withLock {
        data.keys.filter { it.startsWith(prefix) }.sorted().map { StoreKey(it) }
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

    override suspend fun read(key: StoreKey): ByteArray? {
        check(!isKilled) { "Process is dead from simulated crash" }
        return delegate.read(key)
    }

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        check(!isKilled) { "Process is dead from simulated crash" }
        val failOffset = failNextWriteAtOffset
        if (failOffset != null) {
            failNextWriteAtOffset = null
            simulateProcessKill()
            error("Simulated process crash during write to ${key.path} at byte offset $failOffset")
        }
        delegate.write(key, bytes)
    }

    override suspend fun delete(key: StoreKey) {
        check(!isKilled) { "Process is dead from simulated crash" }
        delegate.delete(key)
    }

    override suspend fun list(prefix: String): List<StoreKey> {
        check(!isKilled) { "Process is dead from simulated crash" }
        return delegate.list(prefix).filter { !it.path.startsWith("staging/") }
    }

    override fun close() {
        delegate.close()
    }
}
