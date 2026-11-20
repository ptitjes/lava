package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitUiState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

@Inject
public class WorkbenchTreeStateProducer(
    private val treeStore: TreeStore,
) {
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

    @Composable
    public fun produce(extraRootIds: Set<String> = emptySet()): State {
        val roots by treeStore.roots.collectAsRetainedState(initial = emptyList())

        val observedRootIds =
            remember(roots, extraRootIds) {
                (roots.map { it.rootId.value } + extraRootIds).filter { it.isNotBlank() }.distinct()
            }

        val treeNodesFlow =
            remember(observedRootIds) {
                if (observedRootIds.isEmpty()) {
                    flowOf(emptyMap<String, List<TreeNodeItemState>>())
                } else {
                    val flows = observedRootIds.map { rootId ->
                        treeStore.observeTree(rootId.toRootId())
                    }
                    combine(flows) { arrays ->
                        observedRootIds
                            .mapIndexed { idx, rootId ->
                                rootId to arrays[idx]
                            }
                            .toMap()
                    }
                }
            }
        val treeNodesByRoot by treeNodesFlow.collectAsRetainedState(initial = emptyMap())

        return State(
            roots = roots,
            treeNodesByRoot = treeNodesByRoot,
            titleResolver = { rootId, docId, fallback ->
                val nodes = treeNodesByRoot[rootId]
                if (nodes != null) {
                    val docRef =
                        nodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull {
                            it.docId.value == docId
                        }
                    if (docRef != null && docRef.name.isNotBlank()) return@State docRef.name
                    val docAlias =
                        nodes.filterIsInstance<TreeNodeItemState.DocAlias>().firstOrNull {
                            it.docId.value == docId
                        }
                    if (docAlias != null && docAlias.name.isNotBlank()) return@State docAlias.name
                }
                val treeTitle = treeStore.peekDocumentTitle(rootId.toRootId(), docId.toDocId())
                if (treeTitle.isNotBlank() && treeTitle != docId) treeTitle else fallback
            },
        )
    }

    @Composable
    public operator fun invoke(extraRootIds: Set<String> = emptySet()): State =
        produce(extraRootIds)
}
