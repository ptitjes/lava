package io.github.ptitjes.lava.ui.contracts

import androidx.compose.runtime.Composable
import com.slack.circuit.runtime.CircuitUiState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState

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

public interface WorkbenchTreeStateProducer {
    public data class State(
        val roots: List<RootItemState> = emptyList(),
        val treeNodesByRoot: Map<String, List<TreeNodeItemState>> = emptyMap(),
        val titleResolver: (rootId: String, docId: String, fallback: String) -> String =
            { _, docId, fallback ->
                fallback
            },
    ) : CircuitUiState {
        public fun resolveTitle(rootId: String, docId: String, fallback: String = docId): String =
            titleResolver(rootId, docId, fallback)
    }

    @Composable public fun produce(extraRootIds: Set<String> = emptySet()): State

    @Composable
    public operator fun invoke(extraRootIds: Set<String> = emptySet()): State =
        produce(extraRootIds)
}
