package io.github.ptitjes.lava.core.foundation.storage

/** Handle to a temporary, persistent test database file with cleanup capabilities. */
public interface TestTempDatabase : AutoCloseable {
    public val database: LavaDatabase
    public val path: String

    /** Returns whether the database file exists. */
    public suspend fun exists(): Boolean

    /**
     * Closes the database and deletes the temporary database file and any related journal/WAL
     * files.
     */
    public suspend fun cleanup()

    /** Closes the active [database] connection without deleting the file. */
    public fun closeDatabase()

    /** Reopens a new [LavaDatabase] connection pointing to the existing [path]. */
    public suspend fun reopenDatabase(): LavaDatabase
}

/** Multiplatform factory for creating test databases (both in-memory and persistent temp-file). */
public expect object TestDatabaseFactory {
    /** Opens an in-memory [LavaDatabase] (using `:memory:`). */
    public suspend fun openInMemoryDatabase(): LavaDatabase

    /** Creates and opens a temporary file-backed [TestTempDatabase]. */
    public suspend fun openTempFileDatabase(prefix: String = "lava_test_"): TestTempDatabase
}
