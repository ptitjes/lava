package io.github.ptitjes.lava.ui.screens.workbench

import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Bootstraps the default workspace root and welcome document if the workspace is uninitialized, or
 * resolves the initial active root and document coordinates when none are set.
 */
@Inject
public class DefaultWorkspaceBootstrapper(
    private val treeStore: TreeStore,
    private val documentStore: DocumentStore,
) {
    public data class Coordinates(
        val rootId: String,
        val docId: String,
    )

    /**
     * Checks whether the workspace needs initial root or document initialization and returns the
     * target coordinates to navigate to, or `null` if active coordinates are already valid.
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
                treeStore.createRoot(defaultRootId, rootId = defaultRootId)
                treeStore.refreshRoots()
                val welcomeDocId = "Welcome.md"
                treeStore.createDocRef(
                    rootId = defaultRootId,
                    docId = welcomeDocId,
                    name = welcomeDocId,
                )
                documentStore.insertText(
                    docId = welcomeDocId,
                    offset = 0,
                    text =
                        "# Welcome to Lava\n\nLava is a local-first, peer-to-peer collaborative workspace.",
                    rootId = defaultRootId,
                )
            }

            val defaultRootId = "MainWorkspace"
            val welcomeDocId = "Welcome.md"
            val targetRootId = activeRootId ?: defaultRootId
            val targetDocId = activeDocId ?: welcomeDocId
            return Coordinates(targetRootId, targetDocId)
        } else if (activeRootId == null || activeDocId == null) {
            val firstRoot = roots.first()
            val targetRootId = activeRootId ?: firstRoot.rootId
            treeStore.docIdsForRoot(targetRootId)
            val treeNodes = treeStore.observeTree(targetRootId).value
            val firstDoc = treeNodes.filterIsInstance<TreeNodeItemState.DocRef>().firstOrNull()
            val targetDocId = activeDocId ?: firstDoc?.docId
            if (targetDocId != null) {
                return Coordinates(targetRootId, targetDocId)
            }
        }
        return null
    }
}
