package io.github.ptitjes.lava.core.foundation.storage

import kotlin.random.Random
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

internal class NativeJvmTestTempDatabase(
    private val filePath: Path,
    private var activeDb: LavaDatabase?,
) : TestTempDatabase {
    override val path: String = filePath.toString()

    override val database: LavaDatabase
        get() = activeDb ?: error("Database connection is currently closed on $path")

    override suspend fun exists(): Boolean = SystemFileSystem.exists(filePath)

    override fun closeDatabase() {
        activeDb?.close()
        activeDb = null
    }

    override suspend fun reopenDatabase(): LavaDatabase {
        closeDatabase()
        val db = LavaDatabase.open(path)
        activeDb = db
        return db
    }

    override suspend fun cleanup() {
        closeDatabase()
        deleteDatabaseFiles(filePath)
    }

    override fun close() {
        closeDatabase()
        deleteDatabaseFiles(filePath)
    }

    companion object {
        @Suppress("TooGenericExceptionCaught")
        fun deleteDatabaseFiles(filePath: Path) {
            val basePath = filePath.toString()
            val filesToDelete =
                listOf(
                    filePath,
                    Path("$basePath-wal"),
                    Path("$basePath-shm"),
                    Path("$basePath-journal"),
                )
            for (file in filesToDelete) {
                try {
                    if (SystemFileSystem.exists(file)) {
                        SystemFileSystem.delete(file, mustExist = false)
                    }
                } catch (_: Throwable) {
                    // Best effort cleanup
                }
            }
        }
    }
}

internal suspend fun openNativeJvmTempFileDatabase(prefix: String): TestTempDatabase {
    val tempDir = SystemTemporaryDirectory
    val randomSuffix = Random.nextLong().toString(16).trimStart('-')
    val tempPath = Path(tempDir, "$prefix$randomSuffix.db")
    val db = LavaDatabase.open(tempPath.toString())
    return NativeJvmTestTempDatabase(tempPath, db)
}
