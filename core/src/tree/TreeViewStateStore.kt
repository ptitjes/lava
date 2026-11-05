package io.github.ptitjes.lava.core.tree

import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.repository.InMemoryTreeExpansionStorage
import io.github.ptitjes.lava.core.repository.SqliteTreeExpansionStorage
import io.github.ptitjes.lava.core.repository.TreeExpansionStorage
import io.github.ptitjes.lava.core.util.defaultSqliteDispatcher
import kotlinx.coroutines.CoroutineDispatcher

public interface TreeViewStateStore : AutoCloseable {
    override fun close() {}
    public val expansionStorage: TreeExpansionStorage
    public suspend fun getExpandedNodes(rootId: String): Set<String>
    public suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean)
    public suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<TreeViewStateStore>())
public class LavaTreeViewStateStore(
    override val expansionStorage: TreeExpansionStorage,
) : TreeViewStateStore {

    @Inject
    public constructor(
        driver: SqlDriver? = null,
        sqliteDispatcher: CoroutineDispatcher = defaultSqliteDispatcher,
    ) : this(
        expansionStorage = driver?.let { SqliteTreeExpansionStorage(it, sqliteDispatcher) }
            ?: InMemoryTreeExpansionStorage()
    )

    override suspend fun getExpandedNodes(rootId: String): Set<String> =
        expansionStorage.loadExpandedNodes(rootId)

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean): Unit =
        expansionStorage.setNodeExpanded(rootId, nodeId, isExpanded)

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>): Unit =
        expansionStorage.saveExpandedNodes(rootId, expandedNodeIds)
}
