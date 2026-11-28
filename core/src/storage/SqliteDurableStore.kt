package io.github.ptitjes.lava.core.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.foundation.storage.DurableStore
import io.github.ptitjes.lava.core.foundation.storage.StoreKey
import io.github.ptitjes.lava.core.foundation.storage.decode
import io.github.ptitjes.lava.core.foundation.storage.encode
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * A persistent implementation of [DurableStore] backed by the `durable_store` table in SQLite over
 * a shared [SqlDriver] (`lava.db`).
 *
 * All queries and mutations are confined to [sqliteDispatcher].
 */
public class SqliteDurableStore(
    private val driver: SqlDriver,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : DurableStore {
    private var tableCreated = false

    private fun ensureTableOnDispatcher() {
        if (!tableCreated) {
            driver.execute(
                identifier = null,
                sql =
                    """
                    CREATE TABLE IF NOT EXISTS durable_store (
                      key TEXT NOT NULL PRIMARY KEY,
                      value BLOB NOT NULL
                    )
                    """
                        .trimIndent(),
                parameters = 0,
            )
            tableCreated = true
        }
    }

    override suspend fun <T : Any> read(key: StoreKey<T>): T? =
        withContext(sqliteDispatcher) {
            ensureTableOnDispatcher()
            val bytes =
                driver
                    .executeQuery(
                        identifier = null,
                        sql = "SELECT value FROM durable_store WHERE key = ?",
                        mapper = { cursor ->
                            val value = if (cursor.next().value) cursor.getBytes(0) else null
                            QueryResult.Value(value)
                        },
                        parameters = 1,
                        binders = { bindString(0, key.path) },
                    )
                    .value
            bytes?.let { key.decode(it) }
        }

    override suspend fun <T : Any> write(key: StoreKey<T>, value: T): Unit =
        withContext(sqliteDispatcher) {
            ensureTableOnDispatcher()
            val bytes = key.encode(value)
            driver.execute(
                identifier = null,
                sql =
                    """
                    INSERT INTO durable_store (key, value) VALUES (?, ?)
                    ON CONFLICT(key) DO UPDATE SET value = excluded.value
                    """
                        .trimIndent(),
                parameters = 2,
                binders = {
                    bindString(0, key.path)
                    bindBytes(1, bytes)
                },
            )
        }

    override suspend fun delete(key: StoreKey<*>): Unit =
        withContext(sqliteDispatcher) {
            ensureTableOnDispatcher()
            driver.execute(
                identifier = null,
                sql = "DELETE FROM durable_store WHERE key = ?",
                parameters = 1,
                binders = { bindString(0, key.path) },
            )
        }

    override suspend fun list(prefix: String): List<String> =
        withContext(sqliteDispatcher) {
            ensureTableOnDispatcher()
            if (prefix.isEmpty()) {
                driver
                    .executeQuery(
                        identifier = null,
                        sql = "SELECT key FROM durable_store ORDER BY key ASC",
                        mapper = { cursor ->
                            val keys = mutableListOf<String>()
                            while (cursor.next().value) {
                                val path = cursor.getString(0)
                                if (path != null) {
                                    keys.add(path)
                                }
                            }
                            QueryResult.Value(keys)
                        },
                        parameters = 0,
                    )
                    .value
            } else {
                driver
                    .executeQuery(
                        identifier = null,
                        sql =
                            "SELECT key FROM durable_store WHERE substr(key, 1, ?) = ? ORDER BY key ASC",
                        mapper = { cursor ->
                            val keys = mutableListOf<String>()
                            while (cursor.next().value) {
                                val path = cursor.getString(0)
                                if (path != null) {
                                    keys.add(path)
                                }
                            }
                            QueryResult.Value(keys)
                        },
                        parameters = 2,
                        binders = {
                            bindLong(0, prefix.length.toLong())
                            bindString(1, prefix)
                        },
                    )
                    .value
            }
        }

    override fun close() {
        // Shared SqlDriver is closed by CoreGraph.close()
    }
}
