package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.TreeItemRow
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.projectLinearizedTree
import io.github.ptitjes.lava.core.repository.InMemoryTreeExpansionStorage
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.ui.tree.TREE_INDENTATION_STEP
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private class FakeTreeRepository(
    initialRoots: List<RootItemState> = emptyList(),
    initialNodes: Map<String, List<TreeNodeItemState>> = emptyMap(),
) : TreeRepository {
    private val _roots = MutableStateFlow(initialRoots)
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()

    override val expansionStorage = InMemoryTreeExpansionStorage()

    private val treeFlows = initialNodes.mapValues { MutableStateFlow(it.value) }.toMutableMap()

    override suspend fun refreshRoots() {}

    override fun observeTree(rootId: String): StateFlow<List<TreeNodeItemState>> {
        return treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }.asStateFlow()
    }

    override suspend fun createRoot(name: String, rootId: String?): RootItemState {
        val id = rootId ?: "root-${name.lowercase()}"
        val created = RootItemState(rootId = id, name = name)
        _roots.value = _roots.value + created
        return created
    }

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        val folder = TreeNodeItemState.Folder(
            nodeId = "folder-${name.lowercase()}",
            rootId = rootId,
            parentId = parentFolderId,
            name = name,
            sortOrder = sortOrder,
            isPinned = false,
            childCount = 0,
        )
        flow.value = flow.value + folder
        return folder
    }

    override suspend fun createDocRef(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        val docRef = TreeNodeItemState.DocRef(
            nodeId = "ref-${docId}",
            rootId = rootId,
            parentId = parentFolderId,
            name = name,
            sortOrder = sortOrder,
            isPinned = false,
            docId = docId,
            docTypeId = docTypeId,
        )
        flow.value = flow.value + docRef
        return docRef
    }

    override suspend fun createDocAlias(
        rootId: String,
        docId: String,
        name: String,
        docTypeId: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        val docAlias = TreeNodeItemState.DocAlias(
            nodeId = "alias-${docId}",
            rootId = rootId,
            parentId = parentFolderId,
            name = name,
            sortOrder = sortOrder,
            isPinned = false,
            docId = docId,
            docTypeId = docTypeId,
        )
        flow.value = flow.value + docAlias
        return docAlias
    }

    override suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double): Boolean = true
    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean = true
    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean = true
    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean) {}
    override suspend fun isPinned(rootId: String, nodeId: String): Boolean = false

    override suspend fun getExpandedNodes(rootId: String): Set<String> {
        return expansionStorage.loadExpandedNodes(rootId)
    }

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean) {
        expansionStorage.setNodeExpanded(rootId, nodeId, isExpanded)
    }

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>) {
        expansionStorage.saveExpandedNodes(rootId, expandedNodeIds)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val TreeNavigatorUiTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 3000, condition: suspend () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Multi-Root Linearization & Lazy Virtualization") {
        test("Projects multiple roots and measures only expanded nodes") {
            val rootA = RootItemState(rootId = "root-a", name = "Workspace A")
            val rootB = RootItemState(rootId = "root-b", name = "Workspace B")

            val folderA1 = TreeNodeItemState.Folder(
                nodeId = "folder-a1",
                rootId = "root-a",
                parentId = null,
                name = "Docs",
                sortOrder = 1.0,
                isPinned = false,
                childCount = 2,
            )
            val docA11 = TreeNodeItemState.DocRef(
                nodeId = "doc-a11",
                rootId = "root-a",
                parentId = "folder-a1",
                name = "Intro.md",
                sortOrder = 1.0,
                isPinned = false,
                docId = "doc-intro",
                docTypeId = "lava:type:markdown-ld",
            )
            val docA12 = TreeNodeItemState.DocRef(
                nodeId = "doc-a12",
                rootId = "root-a",
                parentId = "folder-a1",
                name = "Architecture.md",
                sortOrder = 2.0,
                isPinned = false,
                docId = "doc-arch",
                docTypeId = "lava:type:markdown-ld",
            )
            val docB1 = TreeNodeItemState.DocRef(
                nodeId = "doc-b1",
                rootId = "root-b",
                parentId = null,
                name = "Readme.md",
                sortOrder = 1.0,
                isPinned = false,
                docId = "doc-readme",
                docTypeId = "lava:type:markdown-ld",
            )

            val nodesByRoot = mapOf(
                "root-a" to listOf(folderA1, docA11, docA12),
                "root-b" to listOf(docB1),
            )

            // When only root-a is expanded, and folder-a1 is collapsed
            val linearizedCollapsed = projectLinearizedTree(
                roots = listOf(rootA, rootB),
                nodesByRoot = nodesByRoot,
                expandedNodeIds = setOf("root-a", "root-b"),
            )

            // rootA, folderA1, rootB, docB1 (4 items; docA11 and docA12 omitted)
            assertEquals(4, linearizedCollapsed.size)
            assertEquals("root-a", linearizedCollapsed[0].id)
            assertEquals("folder-a1", linearizedCollapsed[1].id)
            assertEquals("root-b", linearizedCollapsed[2].id)
            assertEquals("doc-b1", linearizedCollapsed[3].id)

            // When folder-a1 is expanded
            val linearizedExpanded = projectLinearizedTree(
                roots = listOf(rootA, rootB),
                nodesByRoot = nodesByRoot,
                expandedNodeIds = setOf("root-a", "folder-a1", "root-b"),
            )

            // rootA, folderA1, docA11, docA12, rootB, docB1 (6 items)
            assertEquals(6, linearizedExpanded.size)
            assertEquals("root-a", linearizedExpanded[0].id)
            assertEquals("folder-a1", linearizedExpanded[1].id)
            assertEquals("doc-a11", linearizedExpanded[2].id)
            assertEquals("doc-a12", linearizedExpanded[3].id)
            assertEquals("root-b", linearizedExpanded[4].id)
            assertEquals("doc-b1", linearizedExpanded[5].id)
        }
    }

    testSuite("Visual Indentation Guidelines") {
        test("Calculates correct depth and active guideline depths for nested branches") {
            assertEquals(16.dp, TREE_INDENTATION_STEP)

            val rootA = RootItemState(rootId = "root-a", name = "Workspace A")
            val rootB = RootItemState(rootId = "root-b", name = "Workspace B")

            val folder1 = TreeNodeItemState.Folder(
                nodeId = "f1",
                rootId = "root-a",
                parentId = null,
                name = "Folder 1",
                sortOrder = 1.0,
                isPinned = false,
                childCount = 1,
            )
            val folder2 = TreeNodeItemState.Folder(
                nodeId = "f2",
                rootId = "root-a",
                parentId = null,
                name = "Folder 2",
                sortOrder = 2.0,
                isPinned = false,
                childCount = 0,
            )
            val subDoc = TreeNodeItemState.DocRef(
                nodeId = "subdoc",
                rootId = "root-a",
                parentId = "f1",
                name = "Child.md",
                sortOrder = 1.0,
                isPinned = false,
                docId = "doc-child",
                docTypeId = "lava:type:markdown-ld",
            )

            val items = projectLinearizedTree(
                roots = listOf(rootA, rootB),
                nodesByRoot = mapOf("root-a" to listOf(folder1, folder2, subDoc)),
                expandedNodeIds = setOf("root-a", "f1", "root-b"),
            )

            // Root A (depth 0, not last because Root B follows)
            val rootRowA = items[0] as TreeItemRow.RootRow
            assertEquals(0, rootRowA.depth)
            assertFalse(rootRowA.isLastSibling)

            // Folder 1 (depth 1, not last because Folder 2 follows; guideline at depth 0 active)
            val f1Row = items[1] as TreeItemRow.FolderRow
            assertEquals(1, f1Row.depth)
            assertEquals(setOf(0), f1Row.activeGuidelineDepths)
            assertFalse(f1Row.isLastSibling)

            // SubDoc (depth 2; guidelines at depth 0 from root and depth 1 from f1 continue)
            val subDocRow = items[2] as TreeItemRow.DocRefRow
            assertEquals(2, subDocRow.depth)
            assertEquals(setOf(0, 1), subDocRow.activeGuidelineDepths)
            assertTrue(subDocRow.isLastSibling) // only child of f1

            // Folder 2 (depth 1, is last child of root-a)
            val f2Row = items[3] as TreeItemRow.FolderRow
            assertEquals(1, f2Row.depth)
            assertEquals(setOf(0), f2Row.activeGuidelineDepths)
            assertTrue(f2Row.isLastSibling)
        }
    }

    testSuite("Folder Expansion State Persistence") {
        test("Persists and restores folder expansion across presenter instances") {
            val repository = FakeTreeRepository(
                initialRoots = listOf(RootItemState(rootId = "workspace-1", name = "Workspace 1")),
                initialNodes = mapOf(
                    "workspace-1" to listOf(
                        TreeNodeItemState.Folder(
                            nodeId = "folder-saved",
                            rootId = "workspace-1",
                            parentId = null,
                            name = "Saved Folder",
                            sortOrder = 1.0,
                            isPinned = false,
                            childCount = 1,
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "doc-saved",
                            rootId = "workspace-1",
                            parentId = "folder-saved",
                            name = "File.md",
                            sortOrder = 1.0,
                            isPinned = false,
                            docId = "doc-saved",
                            docTypeId = "lava:type:markdown-ld",
                        ),
                    )
                ),
            )

            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter1 = TreeNavigatorPresenter(repository, TreeNavigatorScreen("workspace-1"))
            val stateFlow1 = presenter1.present(scope1)

            waitUntil { stateFlow1.value.linearizedItems.isNotEmpty() }

            // Toggle expansion of folder-saved
            stateFlow1.value.eventSink(TreeNavigatorUiEvent.ToggleExpand("folder-saved"))

            waitUntil {
                stateFlow1.value.expandedNodeIds.contains("folder-saved") &&
                    stateFlow1.value.linearizedItems.any { it.id == "doc-saved" }
            }

            // Verify saved in repository storage
            waitUntil { repository.getExpandedNodes("workspace-1").contains("folder-saved") }
            val storedExpanded = repository.getExpandedNodes("workspace-1")
            assertTrue(storedExpanded.contains("folder-saved"))

            scope1.cancel()

            // Start a new Presenter instance simulating app restart
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter2 = TreeNavigatorPresenter(repository, TreeNavigatorScreen("workspace-1"))
            val stateFlow2 = presenter2.present(scope2)

            waitUntil {
                stateFlow2.value.expandedNodeIds.contains("folder-saved") &&
                    stateFlow2.value.linearizedItems.any { it.id == "doc-saved" }
            }

            assertTrue(stateFlow2.value.expandedNodeIds.contains("folder-saved"))
            assertTrue(stateFlow2.value.linearizedItems.any { it.id == "doc-saved" })

            scope2.cancel()
        }
    }

    testSuite("Full Keyboard Navigation & Actions") {
        test("Navigates, expands, collapses, range-selects, and previews via keyboard events") {
            val repository = FakeTreeRepository(
                initialRoots = listOf(RootItemState(rootId = "root-kb", name = "KB Workspace")),
                initialNodes = mapOf(
                    "root-kb" to listOf(
                        TreeNodeItemState.Folder(
                            nodeId = "f-kb",
                            rootId = "root-kb",
                            parentId = null,
                            name = "Folder KB",
                            sortOrder = 1.0,
                            isPinned = false,
                            childCount = 2,
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "d-kb-1",
                            rootId = "root-kb",
                            parentId = "f-kb",
                            name = "Note 1.md",
                            sortOrder = 1.0,
                            isPinned = false,
                            docId = "doc-note-1",
                            docTypeId = "lava:type:markdown-ld",
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "d-kb-2",
                            rootId = "root-kb",
                            parentId = "f-kb",
                            name = "Note 2.md",
                            sortOrder = 2.0,
                            isPinned = false,
                            docId = "doc-note-2",
                            docTypeId = "lava:type:markdown-ld",
                        ),
                    )
                ),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-kb"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }

            // 1. Navigate Down from unselected -> selects root
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateDown())
            waitUntil { stateFlow.value.selectedNodeId == "root-kb" }

            // 2. Navigate Down -> selects f-kb
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateDown())
            waitUntil { stateFlow.value.selectedNodeId == "f-kb" }

            // 3. Navigate Right on collapsed folder -> expands it
            assertFalse(stateFlow.value.expandedNodeIds.contains("f-kb"))
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateRight)
            waitUntil { stateFlow.value.expandedNodeIds.contains("f-kb") }

            // 4. Navigate Right on already expanded folder -> enters first child (d-kb-1)
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateRight)
            waitUntil { stateFlow.value.selectedNodeId == "d-kb-1" }

            // 5. Quick Preview on d-kb-1 (Space)
            assertNull(stateFlow.value.previewDocId)
            stateFlow.value.eventSink(TreeNavigatorUiEvent.QuickPreview())
            waitUntil { stateFlow.value.previewDocId == "doc-note-1" }

            // 6. Range selection: Navigate Down with extendSelection -> selects d-kb-1 and d-kb-2
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateDown(extendSelection = true))
            waitUntil {
                stateFlow.value.selectedNodeId == "d-kb-2" &&
                    stateFlow.value.selectedNodeIds == setOf("d-kb-1", "d-kb-2")
            }

            // 7. Navigate Left on leaf node -> moves to parent folder f-kb
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateLeft)
            waitUntil { stateFlow.value.selectedNodeId == "f-kb" }

            // 8. Navigate Left on expanded folder -> collapses it
            assertTrue(stateFlow.value.expandedNodeIds.contains("f-kb"))
            stateFlow.value.eventSink(TreeNavigatorUiEvent.NavigateLeft)
            waitUntil { !stateFlow.value.expandedNodeIds.contains("f-kb") }

            // 9. Activate selected (Enter)
            stateFlow.value.eventSink(TreeNavigatorUiEvent.ActivateSelected)
            waitUntil { stateFlow.value.expandedNodeIds.contains("f-kb") }

            scope.cancel()
        }
    }
}
