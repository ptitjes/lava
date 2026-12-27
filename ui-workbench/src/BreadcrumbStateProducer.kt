package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.slack.circuit.retained.collectAsRetainedState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.BreadcrumbKind
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSegment
import io.github.ptitjes.lava.ui.contracts.BreadcrumbSibling

/**
 * Resolves the hierarchical breadcrumb path for the active workspace document, including root,
 * document segment, active heading fragment, and sibling nodes for quick dropdown switching.
 */
@Inject
internal class BreadcrumbStateProducer(
    private val treeStore: TreeStore,
) {
    @Composable
    public fun produce(
        activeRootId: String?,
        activeDocId: String?,
        activeDocumentTitle: String?,
        activeHeading: String?,
    ): List<BreadcrumbSegment> {
        val roots by treeStore.roots.collectAsRetainedState(initial = emptyList())

        return remember(activeRootId, activeDocId, activeHeading, roots, activeDocumentTitle) {
            val segments = mutableListOf<BreadcrumbSegment>()
            val currentRoot = activeRootId
            if (currentRoot != null) {
                val rootItem = roots.firstOrNull { it.rootId.value == currentRoot }
                val rootTitle = rootItem?.name ?: currentRoot
                val rootSiblings = roots.map { r ->
                    BreadcrumbSibling(
                        id = r.rootId.value,
                        title = r.name,
                        rootId = r.rootId.value,
                        isSelected = r.rootId.value == currentRoot,
                    )
                }
                segments.add(
                    BreadcrumbSegment(
                        id = currentRoot,
                        title = rootTitle,
                        kind = BreadcrumbKind.ROOT,
                        rootId = currentRoot,
                        siblings = rootSiblings,
                    ),
                )

                val currentDoc = activeDocId
                if (currentDoc != null) {
                    val docTitle = activeDocumentTitle?.ifBlank { currentDoc } ?: currentDoc
                    segments.add(
                        BreadcrumbSegment(
                            id = currentDoc,
                            title = docTitle,
                            kind = BreadcrumbKind.DOCUMENT,
                            rootId = currentRoot,
                            docId = currentDoc,
                        ),
                    )

                    val heading = activeHeading
                    if (!heading.isNullOrBlank()) {
                        segments.add(
                            BreadcrumbSegment(
                                id = "$currentDoc#$heading",
                                title = heading,
                                kind = BreadcrumbKind.HEADING,
                                rootId = currentRoot,
                                docId = currentDoc,
                                fragment = heading,
                            ),
                        )
                    }
                }
            }
            segments
        }
    }

    @Composable
    public operator fun invoke(
        activeRootId: String?,
        activeDocId: String?,
        activeDocumentTitle: String?,
        activeHeading: String?,
    ): List<BreadcrumbSegment> =
        produce(activeRootId, activeDocId, activeDocumentTitle, activeHeading)
}
