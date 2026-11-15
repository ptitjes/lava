package io.github.ptitjes.lava.core.tree

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.projection.TreeProjection
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

public interface TreeViewStateStore : AutoCloseable {
    override fun close() {}

    public suspend fun getExpandedNodes(rootId: RootId): Set<String>

    public suspend fun setNodeExpanded(rootId: RootId, nodeId: String, isExpanded: Boolean)

    public suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>)
}

public interface TreeExpansionStorage : AutoCloseable {
    public suspend fun loadExpandedNodes(rootId: RootId): Set<String>

    public suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>)

    public suspend fun setNodeExpanded(rootId: RootId, nodeId: String, isExpanded: Boolean)

    override fun close() {}
}

@OptIn(ExperimentalAtomicApi::class)
public class InMemoryTreeExpansionStorage : TreeExpansionStorage {
    private val expandedByRoot = AtomicReference<Map<RootId, Set<String>>>(emptyMap())

    override suspend fun loadExpandedNodes(rootId: RootId): Set<String> =
        expandedByRoot.load()[rootId].orEmpty()

    override suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>) {
        expandedByRoot.update { current ->
            current + (rootId to expandedNodeIds)
        }
    }

    override suspend fun setNodeExpanded(rootId: RootId, nodeId: String, isExpanded: Boolean) {
        expandedByRoot.update { current ->
            val currentSet = current[rootId].orEmpty()
            val nextSet = if (isExpanded) currentSet + nodeId else currentSet - nodeId
            current + (rootId to nextSet)
        }
    }
}

public class SqliteTreeExpansionStorage(
    private val driver: SqlDriver,
    private val sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
) : TreeExpansionStorage {

    private fun createTables() {
        TreeProjection.createTablesOnDispatcher(driver)
    }

    override suspend fun loadExpandedNodes(rootId: RootId): Set<String> =
        withContext(sqliteDispatcher) {
            createTables()
            val results = mutableSetOf<String>()
            driver.executeQuery(
                identifier = null,
                sql =
                    "SELECT node_id FROM tree_expansion_states " +
                        "WHERE root_id = '${rootId.value.replace("'", "''")}' AND is_expanded = 1",
                mapper = { cur ->
                    while (cur.next().value) {
                        val nId = cur.getString(0) ?: continue
                        results.add(nId)
                    }
                    app.cash.sqldelight.db.QueryResult.Value(Unit)
                },
                parameters = 0,
            )
            results
        }

    override suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>): Unit =
        withContext(sqliteDispatcher) {
            createTables()
            val escRoot = rootId.value.replace("'", "''")
            val now = Clock.System.now().toEpochMilliseconds()
            driver.execute(
                identifier = null,
                sql = "DELETE FROM tree_expansion_states WHERE root_id = '$escRoot'",
                parameters = 0,
            )
            for (nodeId in expandedNodeIds) {
                val escNode = nodeId.replace("'", "''")
                driver.execute(
                    identifier = null,
                    sql =
                        "INSERT OR REPLACE INTO tree_expansion_states " +
                            "(root_id, node_id, is_expanded, updated_at) " +
                            "VALUES ('$escRoot', '$escNode', 1, $now)",
                    parameters = 0,
                )
            }
        }

    override suspend fun setNodeExpanded(
        rootId: RootId,
        nodeId: String,
        isExpanded: Boolean,
    ): Unit =
        withContext(sqliteDispatcher) {
            createTables()
            val escRoot = rootId.value.replace("'", "''")
            val escNode = nodeId.replace("'", "''")
            val expandedInt = if (isExpanded) 1 else 0
            val now = Clock.System.now().toEpochMilliseconds()
            driver.execute(
                identifier = null,
                sql =
                    "INSERT OR REPLACE INTO tree_expansion_states " +
                        "(root_id, node_id, is_expanded, updated_at) " +
                        "VALUES ('$escRoot', '$escNode', $expandedInt, $now)",
                parameters = 0,
            )
        }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TreeViewStateStore>())
public class LavaTreeViewStateStore(
    public val expansionStorage: TreeExpansionStorage = InMemoryTreeExpansionStorage(),
) : TreeViewStateStore {

    @Inject
    public constructor(
        driver: SqlDriver? = null,
        sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    ) : this(
        expansionStorage =
            driver?.let { SqliteTreeExpansionStorage(it, sqliteDispatcher) }
                ?: InMemoryTreeExpansionStorage(),
    )

    public constructor() :
        this(
            expansionStorage = InMemoryTreeExpansionStorage(),
        )

    override suspend fun getExpandedNodes(rootId: RootId): Set<String> =
        expansionStorage.loadExpandedNodes(rootId)

    override suspend fun setNodeExpanded(
        rootId: RootId,
        nodeId: String,
        isExpanded: Boolean,
    ): Unit = expansionStorage.setNodeExpanded(rootId, nodeId, isExpanded)

    override suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>): Unit =
        expansionStorage.saveExpandedNodes(rootId, expandedNodeIds)

    override fun close() {
        expansionStorage.close()
    }
}
