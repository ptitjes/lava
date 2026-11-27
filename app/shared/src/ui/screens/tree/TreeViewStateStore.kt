package io.github.ptitjes.lava.ui.screens.tree

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.ui.di.AppLifecycle
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val defaultTreeExpansionDispatcher: CoroutineDispatcher =
    Dispatchers.Default.limitedParallelism(1)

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
    private val sqliteDispatcher: CoroutineDispatcher = defaultTreeExpansionDispatcher,
) : TreeExpansionStorage {

    private fun createTables() {
        driver.execute(
            identifier = null,
            sql =
                "CREATE TABLE IF NOT EXISTS tree_expansion_states (" +
                    "root_id TEXT NOT NULL, " +
                    "node_id TEXT NOT NULL, " +
                    "is_expanded INTEGER NOT NULL DEFAULT 1, " +
                    "updated_at INTEGER NOT NULL, " +
                    "PRIMARY KEY (root_id, node_id)" +
                    ")",
            parameters = 0,
        )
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
    lifecycle: AppLifecycle = AppLifecycle(),
) : TreeViewStateStore {

    init {
        lifecycle.registerCloseable { close() }
    }

    @Inject
    public constructor(
        driver: SqlDriver? = null,
        sqliteDispatcher: CoroutineDispatcher = defaultTreeExpansionDispatcher,
        lifecycle: AppLifecycle = AppLifecycle(),
    ) : this(
        expansionStorage =
            driver?.let { SqliteTreeExpansionStorage(it, sqliteDispatcher) }
                ?: InMemoryTreeExpansionStorage(),
        lifecycle = lifecycle,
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
