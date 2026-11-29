package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import io.github.ptitjes.lava.core.foundation.util.defaultSqliteDispatcher
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Common abstraction representing an opened connection to an SQLite database.
 *
 * All operations on the underlying [SQLiteConnection] are serialized through a [Mutex] and
 * dispatched onto [sqliteDispatcher] (which defaults to [defaultSqliteDispatcher]).
 */
public class LavaDatabase(
    private val connection: SQLiteConnection,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : AutoCloseable {

    private val mutex = Mutex()
    private var isClosed = false

    /** Executes [block] with exclusive access to the underlying [SQLiteConnection]. */
    public suspend fun <R> withConnection(block: suspend (SQLiteConnection) -> R): R =
        mutex.withLock {
            check(!isClosed) { "LavaDatabase is closed" }
            withContext(sqliteDispatcher) {
                block(connection)
            }
        }

    /**
     * Executes [block] within an exclusive SQLite transaction (BEGIN IMMEDIATE / COMMIT /
     * ROLLBACK).
     *
     * If [block] throws any exception (including [CancellationException]), ROLLBACK is executed and
     * the exception is rethrown.
     */
    @Suppress("TooGenericExceptionCaught")
    public suspend fun <R> transaction(block: suspend (SQLiteConnection) -> R): R = mutex.withLock {
        check(!isClosed) { "LavaDatabase is closed" }
        withContext(sqliteDispatcher) {
            connection.execSQL("BEGIN IMMEDIATE")
            try {
                val result = block(connection)
                connection.execSQL("COMMIT")
                result
            } catch (t: Throwable) {
                try {
                    connection.execSQL("ROLLBACK")
                } catch (suppressed: Throwable) {
                    t.addSuppressed(suppressed)
                }
                throw t
            }
        }
    }

    /** Closes the underlying [SQLiteConnection]. */
    override fun close() {
        if (!isClosed) {
            isClosed = true
            connection.close()
        }
    }

    public companion object {
        public const val IN_MEMORY_PATH: String = ":memory:"

        /** Asynchronously opens a [LavaDatabase] at [fileName] (or [IN_MEMORY_PATH]). */
        public suspend fun open(
            fileName: String = IN_MEMORY_PATH,
            sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
        ): LavaDatabase =
            withContext(sqliteDispatcher) {
                val connection = openDriverConnection(fileName)
                LavaDatabase(connection, sqliteDispatcher)
            }
    }
}

internal expect suspend fun openDriverConnection(fileName: String): SQLiteConnection
