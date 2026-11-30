package io.github.ptitjes.lava.ui.tree

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.ui.contracts.AppLifecycle
import io.github.ptitjes.lava.ui.contracts.TreeExpansionStorage
import io.github.ptitjes.lava.ui.contracts.TreeViewStateStore
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock

@OptIn(ExperimentalAtomicApi::class)
internal class InMemoryTreeExpansionStorage : TreeExpansionStorage {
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

internal class SqliteTreeExpansionStorage(
    private val database: LavaDatabase,
) : TreeExpansionStorage {

    private var tableCreated = false

    private suspend fun ensureTable(conn: SQLiteConnection) {
        if (!tableCreated) {
            conn.execSQL(
                """
                CREATE TABLE IF NOT EXISTS tree_expansion_states (
                    root_id TEXT NOT NULL,
                    node_id TEXT NOT NULL,
                    is_expanded INTEGER NOT NULL DEFAULT 1,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY (root_id, node_id)
                )
                """
                    .trimIndent(),
            )
            tableCreated = true
        }
    }

    override suspend fun loadExpandedNodes(rootId: RootId): Set<String> =
        database.withConnection { conn ->
            ensureTable(conn)
            conn
                .prepare(
                    "SELECT node_id FROM tree_expansion_states WHERE root_id = ? AND is_expanded = 1",
                )
                .use { stmt ->
                    stmt.bindText(1, rootId.value)
                    val results = mutableSetOf<String>()
                    while (stmt.step()) {
                        results.add(stmt.getText(0))
                    }
                    results
                }
        }

    override suspend fun saveExpandedNodes(rootId: RootId, expandedNodeIds: Set<String>): Unit =
        database.withConnection { conn ->
            ensureTable(conn)
            val now = Clock.System.now().toEpochMilliseconds()
            conn.prepare("DELETE FROM tree_expansion_states WHERE root_id = ?").use { stmt ->
                stmt.bindText(1, rootId.value)
                stmt.step()
            }
            conn
                .prepare(
                    """
                    INSERT OR REPLACE INTO tree_expansion_states (root_id, node_id, is_expanded, updated_at)
                    VALUES (?, ?, 1, ?)
                    """
                        .trimIndent(),
                )
                .use { stmt ->
                    for (nodeId in expandedNodeIds) {
                        stmt.reset()
                        stmt.bindText(1, rootId.value)
                        stmt.bindText(2, nodeId)
                        stmt.bindLong(3, now)
                        stmt.step()
                    }
                }
        }

    override suspend fun setNodeExpanded(
        rootId: RootId,
        nodeId: String,
        isExpanded: Boolean,
    ): Unit = database.withConnection { conn ->
        ensureTable(conn)
        val expandedInt = if (isExpanded) 1L else 0L
        val now = Clock.System.now().toEpochMilliseconds()
        conn
            .prepare(
                """
                INSERT OR REPLACE INTO tree_expansion_states (root_id, node_id, is_expanded, updated_at)
                VALUES (?, ?, ?, ?)
                """
                    .trimIndent(),
            )
            .use { stmt ->
                stmt.bindText(1, rootId.value)
                stmt.bindText(2, nodeId)
                stmt.bindLong(3, expandedInt)
                stmt.bindLong(4, now)
                stmt.step()
            }
    }
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TreeViewStateStore>())
public class LavaTreeViewStateStore(
    internal val expansionStorage: TreeExpansionStorage = InMemoryTreeExpansionStorage(),
    lifecycle: AppLifecycle = AppLifecycle(),
) : TreeViewStateStore {

    init {
        lifecycle.registerCloseable { close() }
    }

    @Inject
    public constructor(
        database: LavaDatabase,
        lifecycle: AppLifecycle = AppLifecycle(),
    ) : this(
        expansionStorage = SqliteTreeExpansionStorage(database),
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
