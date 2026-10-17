package us.tractat.kuilt.ext.tree

import kotlin.jvm.JvmInline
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

public interface DurableStore : AutoCloseable {
    public suspend fun read(key: StoreKey): ByteArray?
    public suspend fun write(key: StoreKey, bytes: ByteArray)
    public suspend fun delete(key: StoreKey)
    public suspend fun list(prefix: String = ""): List<StoreKey>
    override fun close() {}
}

public class InMemoryDurableStore : DurableStore {
    private val data = mutableMapOf<String, ByteArray>()

    override suspend fun read(key: StoreKey): ByteArray? = data[key.path]?.copyOf()

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        data[key.path] = bytes.copyOf()
    }

    override suspend fun delete(key: StoreKey) {
        data.remove(key.path)
    }

    override suspend fun list(prefix: String): List<StoreKey> {
        return data.keys.filter { it.startsWith(prefix) }.sorted().map { StoreKey(it) }
    }

    override fun close() {
        data.clear()
    }
}
