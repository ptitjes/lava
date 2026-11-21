package io.github.ptitjes.lava.ui.workbench

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * Atomic file-system implementation of [WorkbenchGeometryStorage] using `kotlinx-io`.
 *
 * Missing or corrupted files recover gracefully by returning `null` from [loadGeometry].
 */
public class FileSystemWorkbenchGeometryStorage(
    private val filePath: Path,
    private val fileSystem: FileSystem = SystemFileSystem,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : WorkbenchGeometryStorage {
    override suspend fun loadGeometry(): WorkbenchGeometry? =
        withContext(ioDispatcher) {
            if (!fileSystem.exists(filePath)) return@withContext null
            runCatching {
                fileSystem.source(filePath).buffered().use { source ->
                    WorkbenchGeometrySerializer.decode(source.readString())
                }
            }
                .getOrNull()
        }

    override suspend fun saveGeometry(geometry: WorkbenchGeometry): Unit =
        withContext(ioDispatcher) {
            filePath.parent?.let { parent -> fileSystem.createDirectories(parent) }
            val tempPath = Path("$filePath.tmp")
            fileSystem.sink(tempPath).buffered().use { sink ->
                sink.writeString(WorkbenchGeometrySerializer.encode(geometry))
            }
            fileSystem.atomicMove(tempPath, filePath)
        }
}
