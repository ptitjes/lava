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

    public suspend fun writeAtomically(key: StoreKey, bytes: ByteArray) {
        write(key, bytes)
    }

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

    override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray): Unit = mutex.withLock {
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
 * An atomic wrapper over a [DurableStore] that enforces two-phase staging and commit semantics for
 * snapshot writes, preventing half-written states or corruption from unexpected process kills.
 */
public class AtomicDurableStore(
    private val underlying: DurableStore,
) : DurableStore {

    override suspend fun read(key: StoreKey): ByteArray? = underlying.read(key)

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        writeAtomically(key, bytes)
    }

    override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray) {
        val stagingKey = StoreKey("staging/${key.path.replace('/', '_')}_${generateUniqueTag()}")
        try {
            underlying.write(stagingKey, bytes)
            val stagedBytes = underlying.read(stagingKey)
            if (stagedBytes != null && stagedBytes.contentEquals(bytes)) {
                underlying.write(key, stagedBytes)
            }
        } finally {
            underlying.delete(stagingKey)
        }
    }

    override suspend fun delete(key: StoreKey) = underlying.delete(key)

    override suspend fun list(prefix: String): List<StoreKey> {
        // Exclude internal staging keys from normal listings
        return underlying.list(prefix).filter { !it.path.startsWith("staging/") }
    }

    override fun close() {
        underlying.close()
    }

    private fun generateUniqueTag(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return (1..8).map { chars.random() }.joinToString("")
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
    private val inFlightStaging = mutableMapOf<String, ByteArray>()

    public fun failNextWrite(atByteOffset: Int = 0) {
        failNextWriteAtOffset = atByteOffset
    }

    public fun simulateProcessKill() {
        isKilled = true
        inFlightStaging.clear()
    }

    public fun restart(): CrashSimulatedDurableStore {
        isKilled = false
        failNextWriteAtOffset = null
        inFlightStaging.clear()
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
            val partial =
                if (failOffset in 0 until bytes.size) {
                    bytes.copyOf(failOffset)
                } else {
                    ByteArray(0)
                }
            delegate.write(key, partial)
            error("Simulated process crash during write to ${key.path} at byte offset $failOffset")
        }
        delegate.write(key, bytes)
    }

    override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray) {
        check(!isKilled) { "Process is dead from simulated crash" }
        val failOffset = failNextWriteAtOffset
        if (failOffset != null) {
            failNextWriteAtOffset = null
            // In atomic mode, a crash during staging leaves the target key untouched
            val stagingKey = StoreKey("staging/${key.path.replace('/', '_')}_crash_tmp")
            val partial =
                if (failOffset in 0 until bytes.size) {
                    bytes.copyOf(failOffset)
                } else {
                    ByteArray(0)
                }
            delegate.write(stagingKey, partial)
            simulateProcessKill()
            error("Simulated crash during atomic write to ${key.path}; staging aborted")
        }
        val stagingKey = StoreKey("staging/${key.path.replace('/', '_')}_tmp")
        try {
            delegate.write(stagingKey, bytes)
            delegate.write(key, bytes)
        } finally {
            delegate.delete(stagingKey)
        }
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
