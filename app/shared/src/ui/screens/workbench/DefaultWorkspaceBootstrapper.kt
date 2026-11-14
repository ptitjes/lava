package io.github.ptitjes.lava.ui.screens.workbench

import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Bootstraps the default workspace root if the workspace is uninitialized, or resolves the initial
 * active root and document coordinates when none are set.
 */
@Inject
public class DefaultWorkspaceBootstrapper(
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
                val defaultRootId = "MainWorkspace"
                treeStore.createRoot(defaultRootId, rootId = defaultRootId.toRootId())
                treeStore.refreshRoots()
            }
            return null
        } else if (activeRootId == null || activeDocId == null) {
            val firstRoot = roots.first()
            val targetRootId = activeRootId ?: firstRoot.rootId.value
            treeStore.docIdsForRoot(targetRootId.toRootId())
            val treeNodes = treeStore.observeTree(targetRootId.toRootId()).value
            val firstDoc = treeNodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull()
            val targetDocId = activeDocId ?: firstDoc?.docId?.value
            if (targetDocId != null) {
                return Coordinates(targetRootId, targetDocId)
            }
        }
        return null
    }
}
