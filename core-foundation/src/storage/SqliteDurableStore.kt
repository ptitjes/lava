package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import us.tractat.kuilt.store.StoreKey as KuiltStoreKey

/**
 * A persistent implementation of [DurableStore] backed by the `durable_store` table in SQLite over
 * a shared [LavaDatabase] (`lava.db`).
 */
public class SqliteDurableStore(
    private val database: LavaDatabase,
) : DurableStore {
    private var tableCreated = false

    private suspend fun ensureTable(conn: SQLiteConnection) {
        if (!tableCreated) {
            conn.execSQL(
                """
                CREATE TABLE IF NOT EXISTS durable_store (
                  key TEXT NOT NULL PRIMARY KEY,
                  value BLOB NOT NULL
                )
                """
                    .trimIndent(),
            )
            tableCreated = true
        }
    }

    override suspend fun read(key: KuiltStoreKey): ByteArray? = database.withConnection { conn ->
        ensureTable(conn)
        conn.prepare("SELECT value FROM durable_store WHERE key = ?").use { stmt ->
            stmt.bindText(1, key.name)
            if (stmt.step()) {
                stmt.getBlob(0)
            } else {
                null
            }
        }
    }

    override suspend fun write(key: KuiltStoreKey, bytes: ByteArray): Unit =
        database.withConnection { conn ->
            ensureTable(conn)
            conn
                .prepare(
                    """
                    INSERT INTO durable_store (key, value) VALUES (?, ?)
                    ON CONFLICT(key) DO UPDATE SET value = excluded.value
                    """
                        .trimIndent(),
                )
                .use { stmt ->
                    stmt.bindText(1, key.name)
                    stmt.bindBlob(2, bytes)
                    stmt.step()
                }
        }

    override suspend fun delete(key: KuiltStoreKey): Unit = database.withConnection { conn ->
        ensureTable(conn)
        conn.prepare("DELETE FROM durable_store WHERE key = ?").use { stmt ->
            stmt.bindText(1, key.name)
            stmt.step()
        }
    }

    override suspend fun list(prefix: String): List<String> = database.withConnection { conn ->
        ensureTable(conn)
        if (prefix.isEmpty()) {
            conn.prepare("SELECT key FROM durable_store ORDER BY key ASC").use { stmt ->
                val keys = mutableListOf<String>()
                while (stmt.step()) {
                    keys.add(stmt.getText(0))
                }
                keys
            }
        } else {
            conn
                .prepare(
                    "SELECT key FROM durable_store WHERE substr(key, 1, ?) = ? ORDER BY key ASC",
                )
                .use { stmt ->
                    stmt.bindLong(1, prefix.length.toLong())
                    stmt.bindText(2, prefix)
                    val keys = mutableListOf<String>()
                    while (stmt.step()) {
                        keys.add(stmt.getText(0))
                    }
                    keys
                }
        }
    }

    override fun close() {
        // Shared LavaDatabase is closed by CoreGraph.close()
    }
}
