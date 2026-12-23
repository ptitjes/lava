package io.github.ptitjes.lava.ui.workbench

import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Bootstraps the default workspace root if the workspace is uninitialized, or resolves the initial
 * active root and document coordinates when none are set.
 */
@Inject
public class DefaultWorkbenchBootstrapper(
    private val treeStore: TreeStore,
) {
    public data class Coordinates(
        val rootId: String,
        val docId: String,
    )

    /**
     * Checks whether the workspace needs initial root initialization and returns the target
     * coordinates to navigate to, or `null` if active coordinates are already valid or no documents
     * exist.
     */
    public suspend fun bootstrapIfNeeded(
        activeRootId: String?,
        activeDocId: String?,
    ): Coordinates? {
        treeStore.refreshRoots()
        val roots = treeStore.roots.value
        if (roots.isEmpty()) {
            withContext(NonCancellable) {
                treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
                treeStore.refreshRoots()
            }
            return null
        } else if (activeRootId.isNullOrBlank() || activeDocId.isNullOrBlank()) {
            val firstRoot = roots.first()
            val targetRootId = activeRootId?.takeIf { it.isNotBlank() } ?: firstRoot.rootId.value
            treeStore.docIdsForRoot(targetRootId.toRootId())
            val treeNodes = treeStore.observeTree(targetRootId.toRootId()).value
            val firstDoc = treeNodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull()
            val targetDocId = activeDocId?.takeIf { it.isNotBlank() } ?: firstDoc?.docId?.value
            if (targetDocId != null) {
                return Coordinates(targetRootId, targetDocId)
            }
        }
        return null
    }
}
