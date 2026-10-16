@file:Suppress("MatchingDeclarationName")

package io.github.ptitjes.lava.ui.tree

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.slack.circuit.retained.collectAsRetainedState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.WorkbenchTreeStateProducer
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<WorkbenchTreeStateProducer>())
@Inject
public class LavaWorkbenchTreeStateProducer(
    private val treeStore: TreeStore,
) : WorkbenchTreeStateProducer {

    @Composable
    override fun produce(extraRootIds: Set<String>): WorkbenchTreeStateProducer.State {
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

        return WorkbenchTreeStateProducer.State(
            roots = roots,
            treeNodesByRoot = treeNodesByRoot,
            titleResolver = { rootId, docId, fallback ->
                val nodes = treeNodesByRoot[rootId]
                val docRef =
                    nodes?.filterIsInstance<TreeNodeItemState.DocRef>()?.firstOrNull {
                        it.docId.value == docId
                    }
                val docAlias =
                    nodes?.filterIsInstance<TreeNodeItemState.DocAlias>()?.firstOrNull {
                        it.docId.value == docId
                    }
                when {
                    docRef != null && docRef.name.isNotBlank() -> docRef.name
                    docAlias != null && docAlias.name.isNotBlank() -> docAlias.name
                    else -> {
                        val treeTitle =
                            treeStore.peekDocumentTitle(rootId.toRootId(), docId.toDocId())
                        if (treeTitle.isNotBlank() && treeTitle != docId) treeTitle else fallback
                    }
                }
            },
        )
    }
}
