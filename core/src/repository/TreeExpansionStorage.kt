package io.github.ptitjes.lava.core.repository

import app.cash.sqldelight.db.SqlDriver
import io.github.ptitjes.lava.core.TreeProjection
import io.github.ptitjes.lava.core.util.lavaSynchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Clock

public interface TreeExpansionStorage {
    public suspend fun loadExpandedNodes(rootId: String): Set<String>
    public suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>)
    public suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean)
}

public class InMemoryTreeExpansionStorage : TreeExpansionStorage {
    private val expandedMap = mutableMapOf<String, MutableSet<String>>()

    override suspend fun loadExpandedNodes(rootId: String): Set<String> {
        return expandedMap[rootId]?.toSet() ?: emptySet()
    }

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>) {
        expandedMap[rootId] = expandedNodeIds.toMutableSet()
    }

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean) {
        val set = expandedMap.getOrPut(rootId) { mutableSetOf() }
        if (isExpanded) {
            set.add(nodeId)
        } else {
            set.remove(nodeId)
        }
    }
}

public class SqliteTreeExpansionStorage(
    private val driver: SqlDriver,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : TreeExpansionStorage {

    private fun esc(value: String): String = value.replace("'", "''")

    override suspend fun loadExpandedNodes(rootId: String): Set<String> = withContext(dispatcher) {
        lavaSynchronized(driver) {
            TreeProjection.createTables(driver)
            val result = mutableSetOf<String>()
            val sql = "SELECT node_id FROM tree_expansion_states WHERE root_id = '${esc(rootId)}' AND is_expanded = 1"
            driver.executeQuery(
                identifier = null,
                sql = sql,
                mapper = { cur ->
                    while (cur.next().value) {
                        val nodeId = cur.getString(0)
                        if (nodeId != null) {
                            result.add(nodeId)
                        }
                    }
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                },
                parameters = 0,
            )
            result
        }
    }

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>): Unit = withContext(dispatcher) {
        lavaSynchronized(driver) {
            TreeProjection.createTables(driver)
            val now = Clock.System.now().toEpochMilliseconds()
            driver.execute(
                identifier = null,
                sql = "DELETE FROM tree_expansion_states WHERE root_id = '${esc(rootId)}'",
                parameters = 0,
            )
            for (nodeId in expandedNodeIds) {
                val sql = """
                    INSERT INTO tree_expansion_states (root_id, node_id, is_expanded, updated_at)
                    VALUES ('${esc(rootId)}', '${esc(nodeId)}', 1, $now)
                """.trimIndent()
                driver.execute(identifier = null, sql = sql, parameters = 0)
            }
        }
    }

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean): Unit = withContext(dispatcher) {
        lavaSynchronized(driver) {
            TreeProjection.createTables(driver)
            val now = Clock.System.now().toEpochMilliseconds()
            val expandedInt = if (isExpanded) 1 else 0
            val sql = """
                INSERT INTO tree_expansion_states (root_id, node_id, is_expanded, updated_at)
                VALUES ('${esc(rootId)}', '${esc(nodeId)}', $expandedInt, $now)
                ON CONFLICT(root_id, node_id) DO UPDATE SET
                    is_expanded = excluded.is_expanded,
                    updated_at = excluded.updated_at
            """.trimIndent()
            driver.execute(identifier = null, sql = sql, parameters = 0)
        }
    }
}
