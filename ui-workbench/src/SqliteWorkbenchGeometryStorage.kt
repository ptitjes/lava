package io.github.ptitjes.lava.ui.workbench

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometry
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometrySerializer
import io.github.ptitjes.lava.ui.contracts.WorkbenchGeometryStorage
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val defaultWorkbenchGeometryDispatcher: CoroutineDispatcher =
    Dispatchers.Default.limitedParallelism(1)

/**
 * SQLite implementation of [WorkbenchGeometryStorage] backed by the `workbench_geometry` table in
 * the shared `lava.db` [SqlDriver], confined to [sqliteDispatcher].
 *
 * Missing or corrupted payloads recover gracefully by returning `null` from [loadGeometry].
 */
internal class SqliteWorkbenchGeometryStorage(
    private val driver: SqlDriver,
    private val sqliteDispatcher: CoroutineDispatcher = defaultWorkbenchGeometryDispatcher,
) : WorkbenchGeometryStorage {

    private fun createTables() {
        driver.execute(
            identifier = null,
            sql =
                "CREATE TABLE IF NOT EXISTS workbench_geometry (" +
                    "id INTEGER PRIMARY KEY CHECK (id = 1), " +
                    "payload TEXT NOT NULL, " +
                    "updated_at INTEGER NOT NULL" +
                    ")",
            parameters = 0,
        )
    }

    override suspend fun loadGeometry(): WorkbenchGeometry? =
        withContext(sqliteDispatcher) {
            createTables()
            var payload: String? = null
            driver.executeQuery(
                identifier = null,
                sql = "SELECT payload FROM workbench_geometry WHERE id = 1",
                mapper = { cursor ->
                    if (cursor.next().value) {
                        payload = cursor.getString(0)
                    }
                    QueryResult.Value(Unit)
                },
                parameters = 0,
            )
            payload?.let { raw ->
                runCatching { WorkbenchGeometrySerializer.decode(raw) }.getOrNull()
            }
        }

    override suspend fun saveGeometry(geometry: WorkbenchGeometry): Unit =
        withContext(sqliteDispatcher) {
            createTables()
            val payload = WorkbenchGeometrySerializer.encode(geometry)
            val now = Clock.System.now().toEpochMilliseconds()
            driver.execute(
                identifier = null,
                sql =
                    "INSERT OR REPLACE INTO workbench_geometry (id, payload, updated_at) " +
                        "VALUES (1, ?, ?)",
                parameters = 2,
                binders = {
                    bindString(0, payload)
                    bindLong(1, now)
                },
            )
        }
}
