package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.name
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.theme.LavaTheme

private val PreviewCompactDrawerWidth = 320.dp

@Preview
@Composable
public fun TreeNavigatorCompactPreview() {
    val state = rememberPreviewTreeNavigatorState()
    LavaTheme {
        CompositionLocalProvider(
            LocalLavaUiCapabilities provides
                LavaUiCapabilities(
                    widthClass = LavaWidthClass.Compact,
                    isTouchPlatform = true,
                ),
        ) {
            TreeNavigatorUi(
                state = state,
                modifier = Modifier.width(PreviewCompactDrawerWidth).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun rememberPreviewTreeNavigatorState(): TreeNavigatorScreen.State {
    val roots = remember { previewRoots() }
    val nodesByRoot = remember { previewNodesByRoot() }
    var expandedNodeIds by remember {
        mutableStateOf(
            setOf(
                "personal",
                "folder-projects",
                "folder-notes",
                "shared",
            ),
        )
    }
    var selectedNodeId by remember { mutableStateOf<String?>("doc-roadmap") }
    var searchQuery by remember { mutableStateOf("") }

    val linearizedItems =
        remember(roots, nodesByRoot, expandedNodeIds, searchQuery) {
            val all = projectLinearizedTree(roots, nodesByRoot, expandedNodeIds)
            if (searchQuery.isBlank()) {
                all
            } else {
                all.filter { it.name.contains(searchQuery, ignoreCase = true) }
            }
        }

    return TreeNavigatorScreen.State(
        roots = roots,
        linearizedItems = linearizedItems,
        expandedNodeIds = expandedNodeIds,
        selectedNodeId = selectedNodeId,
        searchQuery = searchQuery,
        eventSink = { event ->
            when (event) {
                is TreeNavigatorScreen.Event.SelectNode -> selectedNodeId = event.nodeId
                is TreeNavigatorScreen.Event.ToggleExpand -> {
                    expandedNodeIds = toggleNodeExpansion(expandedNodeIds, event.nodeId)
                }
                TreeNavigatorScreen.Event.ExpandAll -> {
                    expandedNodeIds = collectExpandableNodeIds(roots, nodesByRoot)
                }
                TreeNavigatorScreen.Event.CollapseAll -> {
                    expandedNodeIds = emptySet()
                }
                is TreeNavigatorScreen.Event.UpdateSearchFilter -> {
                    searchQuery = event.query
                }
                else -> Unit
            }
        },
    )
}

private fun previewRoots(): List<RootItemState> =
    listOf(
        RootItemState(
            rootId = "personal".toRootId(),
            name = "Personal",
            isShared = false,
            role = AccessRole.Owner,
        ),
        RootItemState(
            rootId = "shared".toRootId(),
            name = "Team Handbook",
            isShared = true,
            role = AccessRole.Editor,
        ),
    )

private fun toggleNodeExpansion(expandedNodeIds: Set<String>, nodeId: String): Set<String> =
    if (nodeId in expandedNodeIds) expandedNodeIds - nodeId else expandedNodeIds + nodeId

private fun collectExpandableNodeIds(
    roots: List<RootItemState>,
    nodesByRoot: Map<String, List<TreeNodeItemState>>,
): Set<String> =
    roots.map { it.rootId.value }.toSet() +
        nodesByRoot.values
            .flatten()
            .filterIsInstance<TreeNodeItemState.Folder>()
            .map { it.nodeId }
            .toSet()

private fun previewNodesByRoot(): Map<String, List<TreeNodeItemState>> {
    val personalId = "personal".toRootId()
    val sharedId = "shared".toRootId()
    return mapOf(
        personalId.value to previewPersonalNodes(personalId),
        sharedId.value to previewSharedNodes(sharedId),
    )
}

private fun previewPersonalNodes(rootId: RootId): List<TreeNodeItemState> =
    listOf(
        TreeNodeItemState.Folder(
            nodeId = "folder-projects",
            rootId = rootId,
            parentId = null,
            name = "Projects",
            sortOrder = 1.0,
            isPinned = true,
            childCount = 2,
        ),
        TreeNodeItemState.DocRef(
            nodeId = "doc-roadmap",
            rootId = rootId,
            parentId = "folder-projects",
            name = "Roadmap.mdld",
            sortOrder = 1.0,
            docId = "d-roadmap".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
        ),
        TreeNodeItemState.DocRef(
            nodeId = "doc-architecture",
            rootId = rootId,
            parentId = "folder-projects",
            name = "Architecture.mdld",
            sortOrder = 2.0,
            docId = "d-architecture".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
        ),
        TreeNodeItemState.Folder(
            nodeId = "folder-notes",
            rootId = rootId,
            parentId = null,
            name = "Daily Notes",
            sortOrder = 2.0,
            childCount = 1,
        ),
        TreeNodeItemState.DocRef(
            nodeId = "doc-today",
            rootId = rootId,
            parentId = "folder-notes",
            name = "2026-12-23.mdld",
            sortOrder = 1.0,
            docId = "d-today".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
        ),
        TreeNodeItemState.DocRef(
            nodeId = "doc-inbox",
            rootId = rootId,
            parentId = null,
            name = "Inbox.mdld",
            sortOrder = 3.0,
            isPinned = true,
            docId = "d-inbox".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
        ),
    )

private fun previewSharedNodes(rootId: RootId): List<TreeNodeItemState> =
    listOf(
        TreeNodeItemState.DocRef(
            nodeId = "doc-onboarding",
            rootId = rootId,
            parentId = null,
            name = "Onboarding.mdld",
            sortOrder = 1.0,
            docId = "d-onboarding".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
        ),
        TreeNodeItemState.DocAlias(
            nodeId = "alias-roadmap",
            rootId = rootId,
            parentId = null,
            name = "Q1 Roadmap.mdld",
            sortOrder = 2.0,
            docId = "d-roadmap".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
            targetPath = "/Personal/Projects/Roadmap.mdld",
        ),
        TreeNodeItemState.DocAlias(
            nodeId = "alias-legacy",
            rootId = rootId,
            parentId = null,
            name = "Old Spec.mdld",
            sortOrder = 3.0,
            docId = "d-missing".toDocId(),
            docTypeId = DocTypeIds.MarkdownLd,
            isBroken = true,
        ),
    )
