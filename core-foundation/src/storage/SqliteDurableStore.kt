package io.github.ptitjes.lava.core.foundation.storage

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import us.tractat.kuilt.store.DurableStore
import us.tractat.kuilt.store.StoreKey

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

    override suspend fun read(key: StoreKey): ByteArray? = database.withConnection { conn ->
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

    override suspend fun write(key: StoreKey, bytes: ByteArray): Unit =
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

    override suspend fun delete(key: StoreKey): Unit = database.withConnection { conn ->
        ensureTable(conn)
        conn.prepare("DELETE FROM durable_store WHERE key = ?").use { stmt ->
            stmt.bindText(1, key.name)
            stmt.step()
        }
    }
}
