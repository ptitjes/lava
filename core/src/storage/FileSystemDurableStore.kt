package io.github.ptitjes.lava.core.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.FileNotFoundException
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/**
 * A persistent implementation of [DurableStore] backed by a hierarchical file system layout
 * using `kotlinx-io` ([SystemFileSystem] and [Path]).
 *
 * Implements atomic write-to-temporary-file-and-rename semantics ([writeAtomically]) so
 * interrupted writes from power loss or process crashes never corrupt authoritative CRDT snapshots
 * or root manifests.
 *
 * Keys with slashes (e.g. `roots/root-1/tree.crdt`) are safely mapped to nested directories
 * under [rootDirectory].
 */
public class FileSystemDurableStore(
    public val rootDirectory: Path,
    public val fileSystem: FileSystem = SystemFileSystem,
    public val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : DurableStore {

    public constructor(
        rootDirectoryPath: String,
        fileSystem: FileSystem = SystemFileSystem,
        ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        rootDirectory = Path(rootDirectoryPath),
        fileSystem = fileSystem,
        ioDispatcher = ioDispatcher,
    )

    init {
        fileSystem.createDirectories(rootDirectory)
    }

    private fun resolveKey(key: StoreKey): Path {
        val parts = key.path.split('/')
        var current = rootDirectory
        for (part in parts) {
            current = Path(current, part)
        }
        return current
    }

    override suspend fun read(key: StoreKey): ByteArray? = withContext(ioDispatcher) {
        val targetPath = resolveKey(key)
        if (!fileSystem.exists(targetPath)) return@withContext null
        try {
            fileSystem.source(targetPath).buffered().use { it.readByteArray() }
        } catch (_: FileNotFoundException) {
            null
        }
    }

    override suspend fun write(key: StoreKey, bytes: ByteArray) {
        writeAtomically(key, bytes)
    }

    override suspend fun writeAtomically(key: StoreKey, bytes: ByteArray): Unit = withContext(ioDispatcher) {
        val targetPath = resolveKey(key)
        val parent = targetPath.parent
        if (parent != null) {
            fileSystem.createDirectories(parent)
        }
        val tempPath = Path(parent ?: rootDirectory, "${targetPath.name}.tmp_${generateUniqueTag()}")
        try {
            fileSystem.sink(tempPath).buffered().use { sink ->
                sink.write(bytes)
                sink.flush()
            }
            fileSystem.atomicMove(tempPath, targetPath)
        } catch (c: CancellationException) {
            if (fileSystem.exists(tempPath)) {
                try {
                    fileSystem.delete(tempPath, mustExist = false)
                } catch (_: Exception) {}
            }
            throw c
        } catch (e: Throwable) {
            if (fileSystem.exists(tempPath)) {
                try {
                    fileSystem.delete(tempPath, mustExist = false)
                } catch (_: Exception) {}
            }
            throw e
        }
    }

    override suspend fun delete(key: StoreKey): Unit = withContext(ioDispatcher) {
        val targetPath = resolveKey(key)
        if (fileSystem.exists(targetPath)) {
            fileSystem.delete(targetPath, mustExist = false)
        }
    }

    override suspend fun list(prefix: String): List<StoreKey> = withContext(ioDispatcher) {
        val results = mutableListOf<String>()
        fun scanDir(dir: Path, relativePrefix: String) {
            if (!fileSystem.exists(dir)) return
            val children = try {
                fileSystem.list(dir)
            } catch (_: Exception) {
                return
            }
            for (child in children) {
                val metadata = fileSystem.metadataOrNull(child)
                val relPath = if (relativePrefix.isEmpty()) child.name else "$relativePrefix/${child.name}"
                if (metadata?.isDirectory == true) {
                    scanDir(child, relPath)
                } else if (metadata?.isRegularFile == true) {
                    if (!child.name.contains(".tmp")) {
                        results.add(relPath)
                    }
                }
            }
        }
        scanDir(rootDirectory, "")
        results
            .filter { it.startsWith(prefix) }
            .sorted()
            .map { StoreKey(it) }
    }

    private fun generateUniqueTag(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return (1..8).map { chars.random() }.joinToString("")
    }

    override fun close() {
        // No persistent open handles retained
    }
}
