package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.TreeItemRow
import io.github.ptitjes.lava.core.circuit.TreeNavigatorPresenter
import io.github.ptitjes.lava.core.circuit.TreeNavigatorScreen
import io.github.ptitjes.lava.core.circuit.TreeNavigatorUiEvent
import io.github.ptitjes.lava.core.circuit.calculateBaseNameSelection
import io.github.ptitjes.lava.core.circuit.projectLinearizedTree
import io.github.ptitjes.lava.core.repository.InMemoryTreeExpansionStorage
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.oldui.tree.TREE_INDENTATION_STEP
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

    override suspend fun moveNode(rootId: String, nodeId: String, newParentId: String, sortOrder: Double): Boolean {
        val flow = treeFlows[rootId] ?: return false
        val current = flow.value
        val node = current.find { it.nodeId == nodeId } ?: return false
        val parent = if (newParentId.isEmpty() || newParentId == rootId) null else newParentId
        val updated = current.map {
            if (it.nodeId == nodeId) {
                when (it) {
                    is TreeNodeItemState.Folder -> it.copy(parentId = parent, sortOrder = sortOrder)
                    is TreeNodeItemState.DocRef -> it.copy(parentId = parent, sortOrder = sortOrder)
                    is TreeNodeItemState.DocAlias -> it.copy(parentId = parent, sortOrder = sortOrder)
                }
            } else it
        }
        flow.value = updated
        return true
    }

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean {
        val srcFlow = treeFlows[sourceRootId] ?: return false
        val dstFlow = treeFlows.getOrPut(targetRootId) { MutableStateFlow(emptyList()) }
        val node = srcFlow.value.find { it.nodeId == nodeId } ?: return false
        srcFlow.value = srcFlow.value.filterNot { it.nodeId == nodeId }
        val migrated = when (node) {
            is TreeNodeItemState.Folder -> node.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
            is TreeNodeItemState.DocRef -> node.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
            is TreeNodeItemState.DocAlias -> node.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
        }
        dstFlow.value = dstFlow.value + migrated
        return true
    }

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? {
        val srcFlow = treeFlows[sourceRootId] ?: return null
        val dstFlow = treeFlows.getOrPut(targetRootId) { MutableStateFlow(emptyList()) }
        val node = srcFlow.value.find { it.nodeId == nodeId } ?: return null
        val (docId, docTypeId) = when (node) {
            is TreeNodeItemState.DocRef -> node.docId to node.docTypeId
            is TreeNodeItemState.DocAlias -> node.docId to node.docTypeId
            is TreeNodeItemState.Folder -> return null
        }
        val alias = TreeNodeItemState.DocAlias(
            nodeId = "alias-${docId}",
            rootId = targetRootId,
            parentId = targetParentId,
            name = node.name,
            sortOrder = sortOrder,
            isPinned = false,
            docId = docId,
            docTypeId = docTypeId,
        )
        dstFlow.value = dstFlow.value + alias
        return alias
    }

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean {
        val rootMatch = _roots.value.find { it.rootId == nodeId }
        if (rootMatch != null) {
            _roots.value = _roots.value.map { if (it.rootId == nodeId) it.copy(name = newName) else it }
            return true
        }
        val flow = treeFlows[rootId] ?: return false
        val current = flow.value
        val node = current.find { it.nodeId == nodeId } ?: return false
        val updated = current.map {
            if (it.nodeId == nodeId) {
                when (it) {
                    is TreeNodeItemState.Folder -> it.copy(name = newName)
                    is TreeNodeItemState.DocRef -> it.copy(name = newName)
                    is TreeNodeItemState.DocAlias -> it.copy(name = newName)
                }
            } else it
        }
        flow.value = updated
        return true
    }

    override suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String,
        newName: String?,
    ): Boolean {
        val flow = treeFlows[rootId] ?: return false
        val current = flow.value
        val node = current.find { it.nodeId == nodeId } ?: return false
        if (node !is TreeNodeItemState.DocAlias) return false
        val updated = current.map {
            if (it.nodeId == nodeId) {
                (it as TreeNodeItemState.DocAlias).copy(
                    docId = newDocId,
                    docTypeId = newDocTypeId,
                    name = newName ?: it.name,
                    isBroken = false,
                )
            } else it
        }
        flow.value = updated
        return true
    }

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean {
        val flow = treeFlows[rootId] ?: return false
        flow.value = flow.value.filterNot { it.nodeId == nodeId }
        return true
    }

    private val pinnedNodes = mutableSetOf<String>()
    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean) {
        if (pinned) pinnedNodes.add(nodeId) else pinnedNodes.remove(nodeId)
        val flow = treeFlows[rootId]
        if (flow != null) {
            flow.value = flow.value.map {
                if (it.nodeId == nodeId) {
                    when (it) {
                        is TreeNodeItemState.Folder -> it.copy(isPinned = pinned)
                        is TreeNodeItemState.DocRef -> it.copy(isPinned = pinned)
                        is TreeNodeItemState.DocAlias -> it.copy(isPinned = pinned)
                    }
                } else it
            }
        }
        if (_roots.value.any { it.rootId == nodeId }) {
            _roots.value = _roots.value.map { if (it.rootId == nodeId) it.copy(isPinned = pinned) else it }
        }
    }

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean = pinnedNodes.contains(nodeId)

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

    suspend fun waitUntil(timeoutMs: Long = 10000, condition: suspend () -> Boolean) {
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

    testSuite("Direct Manipulation Drag-and-Drop Hit Testing & Auto-Expand") {
        test("Partitions folder/root targets into Above, Into, and Below zones") {
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Above, io.github.ptitjes.lava.core.circuit.calculateDropPosition(0.1f, isFolderOrRoot = true))
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Into, io.github.ptitjes.lava.core.circuit.calculateDropPosition(0.5f, isFolderOrRoot = true))
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Below, io.github.ptitjes.lava.core.circuit.calculateDropPosition(0.9f, isFolderOrRoot = true))

            // Leaf documents restrict strictly to Above and Below
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Above, io.github.ptitjes.lava.core.circuit.calculateDropPosition(0.2f, isFolderOrRoot = false))
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Below, io.github.ptitjes.lava.core.circuit.calculateDropPosition(0.8f, isFolderOrRoot = false))
        }

        test("Hovering Into a collapsed folder triggers auto-expansion") {
            val repository = FakeTreeRepository(
                initialRoots = listOf(RootItemState(rootId = "root-dnd", name = "DND Root")),
                initialNodes = mapOf(
                    "root-dnd" to listOf(
                        TreeNodeItemState.Folder(
                            nodeId = "f-source",
                            rootId = "root-dnd",
                            parentId = null,
                            name = "Source Folder",
                            sortOrder = 1.0,
                            isPinned = false,
                            childCount = 0,
                        ),
                        TreeNodeItemState.Folder(
                            nodeId = "f-target",
                            rootId = "root-dnd",
                            parentId = null,
                            name = "Target Folder",
                            sortOrder = 2.0,
                            isPinned = false,
                            childCount = 1,
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "doc-inside",
                            rootId = "root-dnd",
                            parentId = "f-target",
                            name = "Nested.md",
                            sortOrder = 1.0,
                            isPinned = false,
                            docId = "doc-nested-1",
                            docTypeId = "lava:type:markdown-ld",
                        ),
                    )
                ),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-dnd"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }
            assertFalse(stateFlow.value.expandedNodeIds.contains("f-target"))

            // Start dragging source folder
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartDrag("root-dnd", "f-source"))
            waitUntil { stateFlow.value.draggedNodeId == "f-source" }

            // Hover Into collapsed target folder (yRatio = 0.5)
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.DragHover(
                    targetRootId = "root-dnd",
                    targetNodeId = "f-target",
                    yRatio = 0.5f,
                    isAltPressed = false,
                )
            )

            waitUntil { stateFlow.value.dropTarget?.targetNodeId == "f-target" }
            assertEquals(io.github.ptitjes.lava.core.circuit.TreeDropPosition.Into, stateFlow.value.dropTarget?.position)

            // Auto-expand after hover delay
            waitUntil(timeoutMs = 1500) {
                stateFlow.value.expandedNodeIds.contains("f-target")
            }
            assertTrue(stateFlow.value.expandedNodeIds.contains("f-target"))

            stateFlow.value.eventSink(TreeNavigatorUiEvent.CancelDrag)
            waitUntil { stateFlow.value.draggedNodeId == null }

            scope.cancel()
        }
    }

    testSuite("Synchronous Cycle Prevention") {
        test("Synchronously intercepts ancestor folder drop into descendant subtree") {
            val grandParent = TreeNodeItemState.Folder(
                nodeId = "f-grandparent",
                rootId = "root-cycle",
                parentId = null,
                name = "GrandParent",
                sortOrder = 1.0,
                isPinned = false,
                childCount = 1,
            )
            val parent = TreeNodeItemState.Folder(
                nodeId = "f-parent",
                rootId = "root-cycle",
                parentId = "f-grandparent",
                name = "Parent",
                sortOrder = 1.0,
                isPinned = false,
                childCount = 1,
            )
            val child = TreeNodeItemState.Folder(
                nodeId = "f-child",
                rootId = "root-cycle",
                parentId = "f-parent",
                name = "Child",
                sortOrder = 1.0,
                isPinned = false,
                childCount = 0,
            )

            val nodes = listOf(grandParent, parent, child)
            val nodesByRoot = mapOf("root-cycle" to nodes)

            // Ancestor checks
            assertTrue(io.github.ptitjes.lava.core.circuit.isAncestorOf(nodes, "f-grandparent", "f-parent"))
            assertTrue(io.github.ptitjes.lava.core.circuit.isAncestorOf(nodes, "f-grandparent", "f-child"))
            assertTrue(io.github.ptitjes.lava.core.circuit.isAncestorOf(nodes, "f-grandparent", "f-grandparent"))
            assertFalse(io.github.ptitjes.lava.core.circuit.isAncestorOf(nodes, "f-child", "f-grandparent"))

            // Validation of moving ancestor into descendant
            val target = io.github.ptitjes.lava.core.circuit.validateTreeDrop(
                sourceRootId = "root-cycle",
                draggedNodeId = "f-grandparent",
                targetRootId = "root-cycle",
                targetNodeId = "f-child",
                position = io.github.ptitjes.lava.core.circuit.TreeDropPosition.Into,
                isAltPressed = false,
                nodesByRoot = nodesByRoot,
            )
            assertFalse(target.isValid)
            assertEquals("Cannot move folder into its own subfolder", target.errorMessage)

            // Presenter integration
            val repository = FakeTreeRepository(
                initialRoots = listOf(RootItemState(rootId = "root-cycle", name = "Cycle Root")),
                initialNodes = nodesByRoot,
            )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-cycle"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.treeNodes.isNotEmpty() }

            // Start drag on GrandParent
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartDrag("root-cycle", "f-grandparent"))
            waitUntil { stateFlow.value.draggedNodeId == "f-grandparent" }

            // Hover over Child
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.DragHover(
                    targetRootId = "root-cycle",
                    targetNodeId = "f-child",
                    yRatio = 0.5f,
                    isAltPressed = false,
                )
            )

            waitUntil { stateFlow.value.dropTarget?.targetNodeId == "f-child" }
            assertFalse(stateFlow.value.dropTarget!!.isValid)
            assertEquals("Cannot move folder into its own subfolder", stateFlow.value.dropTarget!!.errorMessage)

            // Attempting invalid drop cleans state without moving
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.Drop(
                    targetRootId = "root-cycle",
                    targetNodeId = "f-child",
                    yRatio = 0.5f,
                    isAltPressed = false,
                )
            )
            waitUntil { stateFlow.value.draggedNodeId == null && stateFlow.value.dropTarget == null }

            scope.cancel()
        }
    }

    testSuite("Cross-Root Relocation & Modifier Aliases") {
        test("Cross-root drag defaults to moving document retaining immutable DocId") {
            val root1 = RootItemState(rootId = "root-1", name = "Source Root")
            val root2 = RootItemState(rootId = "root-2", name = "Destination Root")

            val docInRoot1 = TreeNodeItemState.DocRef(
                nodeId = "doc-ref-1",
                rootId = "root-1",
                parentId = null,
                name = "Spec.md",
                sortOrder = 1.0,
                isPinned = false,
                docId = "doc-immutable-12345",
                docTypeId = "lava:type:markdown-ld",
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root1, root2),
                initialNodes = mapOf(
                    "root-1" to listOf(docInRoot1),
                    "root-2" to emptyList(),
                ),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-1"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }

            // Drag doc from root-1 to root-2
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartDrag("root-1", "doc-ref-1"))
            waitUntil { stateFlow.value.draggedNodeId == "doc-ref-1" }
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.Drop(
                    targetRootId = "root-2",
                    targetNodeId = "root-2",
                    yRatio = 0.5f,
                    isAltPressed = false,
                )
            )

            // Verify document moved to root-2 with identical immutable DocId
            waitUntil {
                val root2Nodes = repository.observeTree("root-2").value
                root2Nodes.any { (it as? TreeNodeItemState.DocRef)?.docId == "doc-immutable-12345" }
            }

            val root1Nodes = repository.observeTree("root-1").value
            val root2Nodes = repository.observeTree("root-2").value

            assertTrue(root1Nodes.isEmpty(), "Document should be removed from source root")
            assertEquals(1, root2Nodes.size)
            val movedDoc = root2Nodes.first() as TreeNodeItemState.DocRef
            assertEquals("doc-immutable-12345", movedDoc.docId)
            assertEquals("Spec.md", movedDoc.name)

            scope.cancel()
        }

        test("Holding Option/Alt modifier creates a non-canonical DocAlias in destination root") {
            val root1 = RootItemState(rootId = "root-source", name = "Source Root")
            val root2 = RootItemState(rootId = "root-dest", name = "Destination Root")

            val docInRoot1 = TreeNodeItemState.DocRef(
                nodeId = "doc-orig",
                rootId = "root-source",
                parentId = null,
                name = "Architecture.md",
                sortOrder = 1.0,
                isPinned = false,
                docId = "doc-arch-999",
                docTypeId = "lava:type:markdown-ld",
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root1, root2),
                initialNodes = mapOf(
                    "root-source" to listOf(docInRoot1),
                    "root-dest" to emptyList(),
                ),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-source"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }

            // Drag with isAltPressed = true
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartDrag("root-source", "doc-orig"))
            waitUntil { stateFlow.value.draggedNodeId == "doc-orig" }
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.DragHover(
                    targetRootId = "root-dest",
                    targetNodeId = "root-dest",
                    yRatio = 0.5f,
                    isAltPressed = true,
                )
            )
            waitUntil { stateFlow.value.dropTarget?.isAliasCreation == true }

            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.Drop(
                    targetRootId = "root-dest",
                    targetNodeId = "root-dest",
                    yRatio = 0.5f,
                    isAltPressed = true,
                )
            )

            // Verify DocAlias created in root-dest and original preserved in root-source
            waitUntil {
                val destNodes = repository.observeTree("root-dest").value
                destNodes.any { it is TreeNodeItemState.DocAlias && it.docId == "doc-arch-999" }
            }

            val sourceNodes = repository.observeTree("root-source").value
            val destNodes = repository.observeTree("root-dest").value

            assertEquals(1, sourceNodes.size, "Original document must remain in source root")
            assertEquals(1, destNodes.size, "DocAlias must be created in destination root")
            val alias = destNodes.first() as TreeNodeItemState.DocAlias
            assertEquals("doc-arch-999", alias.docId)
            assertEquals("Architecture.md", alias.name)

            scope.cancel()
        }

        test("Tree rows render distinct visual rows for Folders, canonical DocRefs, and DocAliases with target path") {
            val root = RootItemState(rootId = "root-1", name = "Workspace")
            val folder = TreeNodeItemState.Folder(
                nodeId = "folder-1",
                rootId = "root-1",
                parentId = null,
                name = "Notes",
                sortOrder = 1.0,
            )
            val docRef = TreeNodeItemState.DocRef(
                nodeId = "doc-1",
                rootId = "root-1",
                parentId = "folder-1",
                name = "Meeting.md",
                sortOrder = 1.0,
                docId = "doc-meeting",
                docTypeId = "lava:type:markdown-ld",
            )
            val docAlias = TreeNodeItemState.DocAlias(
                nodeId = "alias-1",
                rootId = "root-1",
                parentId = null,
                name = "QuickMeeting",
                sortOrder = 2.0,
                docId = "doc-meeting",
                docTypeId = "lava:type:markdown-ld",
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root),
                initialNodes = mapOf("root-1" to listOf(folder, docRef, docAlias)),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-1"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }
            stateFlow.value.eventSink(TreeNavigatorUiEvent.ExpandNode("folder-1"))
            waitUntil { stateFlow.value.linearizedItems.size >= 4 }

            val items = stateFlow.value.linearizedItems
            val folderRow = items.find { it.id == "folder-1" } as TreeItemRow.FolderRow
            val docRow = items.find { it.id == "doc-1" } as TreeItemRow.DocRefRow
            val aliasRow = items.find { it.id == "alias-1" } as TreeItemRow.DocAliasRow

            assertEquals("Notes", folderRow.name)
            assertEquals("Meeting.md", docRow.name)
            assertEquals("QuickMeeting", aliasRow.name)
            assertEquals("/Workspace/Notes/Meeting.md", aliasRow.targetPath)
            assertFalse(aliasRow.isBroken)

            scope.cancel()
        }

        test("Broken aliases display warning state and can be relinked or removed gracefully") {
            val root = RootItemState(rootId = "root-1", name = "Workspace")
            val brokenAlias = TreeNodeItemState.DocAlias(
                nodeId = "alias-broken",
                rootId = "root-1",
                parentId = null,
                name = "OldRef",
                sortOrder = 1.0,
                docId = "doc-deleted-id",
                docTypeId = "lava:type:markdown-ld",
                isBroken = true,
            )
            val validDoc = TreeNodeItemState.DocRef(
                nodeId = "doc-valid",
                rootId = "root-1",
                parentId = null,
                name = "NewDoc.md",
                sortOrder = 2.0,
                docId = "doc-valid-id",
                docTypeId = "lava:type:markdown-ld",
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root),
                initialNodes = mapOf("root-1" to listOf(brokenAlias, validDoc)),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-1"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.size >= 3 }

            val initialAliasRow = stateFlow.value.linearizedItems.find { it.id == "alias-broken" } as TreeItemRow.DocAliasRow
            assertTrue(initialAliasRow.isBroken, "Alias should be identified as broken")

            // Test Relink Alias
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.RelinkAlias(
                    rootId = "root-1",
                    nodeId = "alias-broken",
                    newTargetDocId = "doc-valid-id",
                    newName = "RelinkedRef",
                )
            )

            waitUntil {
                val row = stateFlow.value.linearizedItems.find { it.id == "alias-broken" } as? TreeItemRow.DocAliasRow
                row?.isBroken == false && row.name == "RelinkedRef"
            }

            val relinkedRow = stateFlow.value.linearizedItems.find { it.id == "alias-broken" } as TreeItemRow.DocAliasRow
            assertFalse(relinkedRow.isBroken)
            assertEquals("/Workspace/NewDoc.md", relinkedRow.targetPath)

            // Test Remove Broken Alias
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.RemoveBrokenAlias(
                    rootId = "root-1",
                    nodeId = "alias-broken",
                )
            )

            waitUntil {
                stateFlow.value.linearizedItems.none { it.id == "alias-broken" }
            }

            scope.cancel()
        }

        test("Explicitly pinned Roots and Folders show solid pins while descendants inherit pin indicators") {
            val root = RootItemState(rootId = "root-pinned", name = "Pinned Root", isPinned = true)
            val folder = TreeNodeItemState.Folder(
                nodeId = "folder-1",
                rootId = "root-pinned",
                parentId = null,
                name = "FolderA",
                sortOrder = 1.0,
                isPinned = false,
            )
            val docInFolder = TreeNodeItemState.DocRef(
                nodeId = "doc-1",
                rootId = "root-pinned",
                parentId = "folder-1",
                name = "DocA.md",
                sortOrder = 1.0,
                docId = "doc-a",
                docTypeId = "lava:type:markdown-ld",
                isPinned = false,
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root),
                initialNodes = mapOf("root-pinned" to listOf(folder, docInFolder)),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-pinned"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.isNotEmpty() }
            stateFlow.value.eventSink(TreeNavigatorUiEvent.ExpandNode("folder-1"))
            waitUntil { stateFlow.value.linearizedItems.size >= 3 }

            val items = stateFlow.value.linearizedItems
            val rootRow = items.find { it.id == "root-pinned" } as TreeItemRow.RootRow
            val folderRow = items.find { it.id == "folder-1" } as TreeItemRow.FolderRow
            val docRow = items.find { it.id == "doc-1" } as TreeItemRow.DocRefRow

            assertTrue(rootRow.isPinned, "Root must be explicitly pinned")
            assertFalse(rootRow.isInheritedPin)

            assertFalse(folderRow.isPinned, "Folder is not explicitly pinned")
            assertTrue(folderRow.isInheritedPin, "Folder should inherit pin from root")

            assertFalse(docRow.isPinned, "Doc is not explicitly pinned")
            assertTrue(docRow.isInheritedPin, "Doc should inherit pin from parent/root")

            scope.cancel()
        }

        test("Shared roots display multi-user role badges for Owner, Editor, and Viewer") {
            val ownerRoot = RootItemState(rootId = "r-owner", name = "Owner Root", isShared = true, role = us.tractat.kuilt.ext.access.AccessRole.Owner)
            val editorRoot = RootItemState(rootId = "r-editor", name = "Editor Root", isShared = true, role = us.tractat.kuilt.ext.access.AccessRole.Editor)
            val viewerRoot = RootItemState(rootId = "r-viewer", name = "Viewer Root", isShared = true, role = us.tractat.kuilt.ext.access.AccessRole.Viewer)
            val privateRoot = RootItemState(rootId = "r-private", name = "Private Root", isShared = false)

            val repository = FakeTreeRepository(
                initialRoots = listOf(ownerRoot, editorRoot, viewerRoot, privateRoot),
                initialNodes = emptyMap(),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("r-owner"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.size == 4 }

            val items = stateFlow.value.linearizedItems
            val rOwner = items.find { it.id == "r-owner" } as TreeItemRow.RootRow
            val rEditor = items.find { it.id == "r-editor" } as TreeItemRow.RootRow
            val rViewer = items.find { it.id == "r-viewer" } as TreeItemRow.RootRow
            val rPrivate = items.find { it.id == "r-private" } as TreeItemRow.RootRow

            assertTrue(rOwner.isShared)
            assertEquals(us.tractat.kuilt.ext.access.AccessRole.Owner, rOwner.role)

            assertTrue(rEditor.isShared)
            assertEquals(us.tractat.kuilt.ext.access.AccessRole.Editor, rEditor.role)

            assertTrue(rViewer.isShared)
            assertEquals(us.tractat.kuilt.ext.access.AccessRole.Viewer, rViewer.role)

            assertFalse(rPrivate.isShared)

            scope.cancel()
        }

        test("Pressing F2 triggers extension-aware base name selection and persists renaming upon submit") {
            // Test calculateBaseNameSelection helper
            assertEquals(0 to 5, calculateBaseNameSelection("Notes.md"))
            assertEquals(0 to 20, calculateBaseNameSelection("architecture.diagram.svg"))
            assertEquals(0 to 10, calculateBaseNameSelection(".gitignore"))
            assertEquals(0 to 6, calculateBaseNameSelection("Folder"))

            val root = RootItemState(rootId = "root-1", name = "Workspace")
            val doc = TreeNodeItemState.DocRef(
                nodeId = "doc-1",
                rootId = "root-1",
                parentId = null,
                name = "ResearchPaper.draft.md",
                sortOrder = 1.0,
                docId = "doc-paper",
                docTypeId = "lava:type:markdown-ld",
            )

            val repository = FakeTreeRepository(
                initialRoots = listOf(root),
                initialNodes = mapOf("root-1" to listOf(doc)),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val presenter = TreeNavigatorPresenter(repository, TreeNavigatorScreen("root-1"))
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.linearizedItems.size >= 2 }

            // Trigger StartRenaming
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartRenaming("doc-1"))

            waitUntil { stateFlow.value.renamingNodeId == "doc-1" }

            assertEquals("doc-1", stateFlow.value.renamingNodeId)
            assertEquals("ResearchPaper.draft.md", stateFlow.value.renamingInitialText)
            assertEquals(0, stateFlow.value.renamingSelectionStart)
            assertEquals(19, stateFlow.value.renamingSelectionEnd) // "ResearchPaper.draft"

            // Submit Renaming
            stateFlow.value.eventSink(
                TreeNavigatorUiEvent.SubmitRenaming(
                    rootId = "root-1",
                    nodeId = "doc-1",
                    newName = "PublishedPaper.md",
                )
            )

            waitUntil {
                stateFlow.value.renamingNodeId == null &&
                    stateFlow.value.linearizedItems.any { it.id == "doc-1" && (it as TreeItemRow.DocRefRow).name == "PublishedPaper.md" }
            }

            val renamedRow = stateFlow.value.linearizedItems.find { it.id == "doc-1" } as TreeItemRow.DocRefRow
            assertEquals("PublishedPaper.md", renamedRow.name)
            assertNull(stateFlow.value.renamingNodeId)

            // Test CancelRenaming
            stateFlow.value.eventSink(TreeNavigatorUiEvent.StartRenaming("doc-1"))
            waitUntil { stateFlow.value.renamingNodeId == "doc-1" }
            stateFlow.value.eventSink(TreeNavigatorUiEvent.CancelRenaming)
            waitUntil { stateFlow.value.renamingNodeId == null }

            scope.cancel()
        }
    }
}
