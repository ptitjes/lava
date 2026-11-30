package io.github.ptitjes.lava.ui.workbench

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometrySerializer
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage
import kotlin.time.Clock

/**
 * SQLite implementation of [WorkbenchGeometryStorage] backed by the `workbench_geometry` table in
 * the shared `lava.db` [LavaDatabase].
 *
 * Missing or corrupted payloads recover gracefully by returning `null` from [loadGeometry].
 */
internal class SqliteWorkbenchGeometryStorage(
    private val database: LavaDatabase,
) : WorkbenchGeometryStorage {

    private var tableCreated = false

    private suspend fun ensureTable(conn: SQLiteConnection) {
        if (!tableCreated) {
            conn.execSQL(
                """
                CREATE TABLE IF NOT EXISTS workbench_geometry (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    payload TEXT NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """
                    .trimIndent(),
            )
            tableCreated = true
        }
    }

    override suspend fun loadGeometry(): WorkbenchGeometry? = database.withConnection { conn ->
        ensureTable(conn)
        val payload =
            conn.prepare("SELECT payload FROM workbench_geometry WHERE id = 1").use { stmt ->
                if (stmt.step()) {
                    stmt.getText(0)
                } else {
                    null
                }
            }
        payload?.let { raw ->
            runCatching { WorkbenchGeometrySerializer.decode(raw) }.getOrNull()
        }
    }

    override suspend fun saveGeometry(geometry: WorkbenchGeometry): Unit =
        database.withConnection { conn ->
            ensureTable(conn)
            val payload = WorkbenchGeometrySerializer.encode(geometry)
            val now = Clock.System.now().toEpochMilliseconds()
            conn
                .prepare(
                    """
                    INSERT OR REPLACE INTO workbench_geometry (id, payload, updated_at)
                    VALUES (1, ?, ?)
                    """
                        .trimIndent(),
                )
                .use { stmt ->
                    stmt.bindText(1, payload)
                    stmt.bindLong(2, now)
                    stmt.step()
                }
        }
}
