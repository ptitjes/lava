package io.github.ptitjes.lava.tree

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.projection.CanonicalUrlResolution
import io.github.ptitjes.lava.core.projection.PathAliasResolution
import io.github.ptitjes.lava.core.repository.InMemoryTreeExpansionStorage
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.TreeRepository
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeDropPosition
import io.github.ptitjes.lava.ui.screens.tree.TreeItemRow
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorPresenter
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.CreateDocument
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.OpenJoinRootDialog
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.SelectNode
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.StartRenaming
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.SubmitJoinRoot
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.SubmitRenaming
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.ToggleExpand
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorUi
import io.github.ptitjes.lava.ui.screens.tree.calculateBaseNameSelection
import io.github.ptitjes.lava.ui.screens.tree.calculateDropPosition
import io.github.ptitjes.lava.ui.screens.tree.isAncestorOf
import io.github.ptitjes.lava.ui.screens.tree.name
import io.github.ptitjes.lava.ui.screens.tree.projectLinearizedTree
import io.github.ptitjes.lava.ui.screens.tree.validateTreeDrop
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeTreeRepository(
    initialRoots: List<RootItemState> = emptyList(),
    initialNodes: Map<String, List<TreeNodeItemState>> = emptyMap(),
) : TreeRepository {
    private val _roots = MutableStateFlow(initialRoots)
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()
    override val treeEvents: kotlinx.coroutines.flow.Flow<TreeChangeEvent> = kotlinx.coroutines.flow.emptyFlow()

    override val expansionStorage = InMemoryTreeExpansionStorage()

    private val treeFlows = initialNodes.mapValues { MutableStateFlow(it.value) }.toMutableMap()
    private val expandedSetByRoot = mutableMapOf<String, MutableSet<String>>()

    fun setNodesForRoot(rootId: String, nodes: List<TreeNodeItemState>) {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        flow.value = nodes
    }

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

    override suspend fun renameRoot(rootId: String, newName: String): Boolean {
        _roots.value = _roots.value.map { if (it.rootId == rootId) it.copy(name = newName) else it }
        return true
    }

    override suspend fun docIdsForRoot(rootId: String): Set<String> = emptySet()
    override suspend fun getEagerDocIds(rootId: String): Set<String> = emptySet()
    override suspend fun findDocTitle(docId: String): String? = null
    override suspend fun resolveCanonicalUrl(docId: String): CanonicalUrlResolution? = null
    override suspend fun resolvePathAlias(pathSegments: List<String>): PathAliasResolution? = null
    override suspend fun resolvePathAlias(url: String): PathAliasResolution? = null
    override suspend fun encodeTreeState(rootId: String): ByteArray? = null
    override suspend fun mergeRemoteTreeState(rootId: String, remoteBytes: ByteArray): Boolean = false
    override suspend fun compactRoot(rootId: String, maxOpsThreshold: Int): Boolean = false

    override suspend fun createFolder(
        rootId: String,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        val folder = TreeNodeItemState.Folder(
            nodeId = "folder-${name.lowercase().replace(' ', '-')}",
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
            isBroken = false,
        )
        flow.value = flow.value + docAlias
        return docAlias
    }

    override suspend fun moveNode(
        rootId: String,
        nodeId: String,
        newParentId: String,
        sortOrder: Double,
    ): Boolean {
        val flow = treeFlows[rootId] ?: return false
        val current = flow.value
        val updated = current.map { item ->
            if (item.nodeId == nodeId) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(parentId = if (newParentId == rootId) null else newParentId, sortOrder = sortOrder)
                    is TreeNodeItemState.DocRef -> item.copy(parentId = if (newParentId == rootId) null else newParentId, sortOrder = sortOrder)
                    is TreeNodeItemState.DocAlias -> item.copy(parentId = if (newParentId == rootId) null else newParentId, sortOrder = sortOrder)
                }
            } else item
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
        val sourceFlow = treeFlows[sourceRootId] ?: return false
        val targetFlow = treeFlows.getOrPut(targetRootId) { MutableStateFlow(emptyList()) }
        val nodeToMove = sourceFlow.value.find { it.nodeId == nodeId } ?: return false

        sourceFlow.value = sourceFlow.value.filter { it.nodeId != nodeId }
        val updatedNode = when (nodeToMove) {
            is TreeNodeItemState.Folder -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
            is TreeNodeItemState.DocRef -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
            is TreeNodeItemState.DocAlias -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
        }
        targetFlow.value = targetFlow.value + updatedNode
        return true
    }

    override suspend fun createCrossRootAlias(
        sourceRootId: String,
        nodeId: String,
        targetRootId: String,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? {
        val sourceFlow = treeFlows[sourceRootId] ?: return null
        val sourceNode = sourceFlow.value.find { it.nodeId == nodeId } ?: return null
        val docId = when (sourceNode) {
            is TreeNodeItemState.DocRef -> sourceNode.docId
            is TreeNodeItemState.DocAlias -> sourceNode.docId
            else -> return null
        }
        return createDocAlias(targetRootId, docId, sourceNode.name, "lava:type:markdown-ld", targetParentId, sortOrder)
    }

    override suspend fun relinkAlias(
        rootId: String,
        nodeId: String,
        newDocId: String,
        newDocTypeId: String,
        newName: String?,
    ): Boolean {
        val flow = treeFlows[rootId] ?: return false
        flow.value = flow.value.map { item ->
            if (item is TreeNodeItemState.DocAlias && item.nodeId == nodeId) {
                item.copy(docId = newDocId, isBroken = false, name = newName ?: item.name)
            } else item
        }
        return true
    }

    override suspend fun renameNode(rootId: String, nodeId: String, newName: String): Boolean {
        if (nodeId == rootId) {
            _roots.value = _roots.value.map { if (it.rootId == rootId) it.copy(name = newName) else it }
            return true
        }
        val flow = treeFlows[rootId] ?: return false
        flow.value = flow.value.map { item ->
            if (item.nodeId == nodeId) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(name = newName)
                    is TreeNodeItemState.DocRef -> item.copy(name = newName)
                    is TreeNodeItemState.DocAlias -> item.copy(name = newName)
                }
            } else item
        }
        return true
    }

    override suspend fun deleteNode(rootId: String, nodeId: String): Boolean {
        val flow = treeFlows[rootId] ?: return false
        flow.value = flow.value.filter { it.nodeId != nodeId }
        return true
    }

    override suspend fun setPinned(rootId: String, nodeId: String, pinned: Boolean) {
        val flow = treeFlows[rootId] ?: return
        flow.value = flow.value.map { item ->
            if (item.nodeId == nodeId || (item is TreeNodeItemState.DocRef && item.docId == nodeId)) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(isPinned = pinned)
                    is TreeNodeItemState.DocRef -> item.copy(isPinned = pinned)
                    is TreeNodeItemState.DocAlias -> item.copy(isPinned = pinned)
                }
            } else item
        }
    }

    override suspend fun isPinned(rootId: String, nodeId: String): Boolean {
        val flow = treeFlows[rootId] ?: return false
        return flow.value.find { it.nodeId == nodeId || (it is TreeNodeItemState.DocRef && it.docId == nodeId) }?.isPinned ?: false
    }

    override suspend fun getExpandedNodes(rootId: String): Set<String> {
        return expandedSetByRoot[rootId] ?: emptySet()
    }

    override suspend fun setNodeExpanded(rootId: String, nodeId: String, isExpanded: Boolean) {
        val set = expandedSetByRoot.getOrPut(rootId) { mutableSetOf() }
        if (isExpanded) set.add(nodeId) else set.remove(nodeId)
    }

    override suspend fun saveExpandedNodes(rootId: String, expandedNodeIds: Set<String>) {
        expandedSetByRoot[rootId] = expandedNodeIds.toMutableSet()
    }
}

val TreeNavigatorCircuitTest by testSuite {

    testSuite("Tree projection and pure algorithms") {
        test("calculateBaseNameSelection extracts name without extension") {
            assertEquals(0 to 4, calculateBaseNameSelection("file.md"))
            assertEquals(0 to 11, calculateBaseNameSelection("archive.tar.gz"))
            assertEquals(0 to 10, calculateBaseNameSelection(".gitignore"))
            assertEquals(0 to 11, calculateBaseNameSelection("noextension"))
        }

        test("calculateDropPosition resolves drop zone from pointer position") {
            assertEquals(TreeDropPosition.Above, calculateDropPosition(yRatio = 0.1f, isFolderOrRoot = true))
            assertEquals(TreeDropPosition.Into, calculateDropPosition(yRatio = 0.5f, isFolderOrRoot = true))
            assertEquals(TreeDropPosition.Below, calculateDropPosition(yRatio = 0.9f, isFolderOrRoot = true))
        }

        test("isAncestorOf accurately traces parent hierarchy") {
            val nodes = listOf(
                TreeNodeItemState.Folder(nodeId = "f1", rootId = "root-1", parentId = null, name = "F1", sortOrder = 0.0),
                TreeNodeItemState.Folder(nodeId = "f2", rootId = "root-1", parentId = "f1", name = "F2", sortOrder = 0.0),
                TreeNodeItemState.Folder(nodeId = "f3", rootId = "root-1", parentId = "f2", name = "F3", sortOrder = 0.0),
                TreeNodeItemState.DocRef(nodeId = "doc", rootId = "root-1", parentId = "f3", name = "Doc.md", docId = "doc-1", docTypeId = "lava:type:markdown-ld", sortOrder = 0.0),
            )
            assertTrue(isAncestorOf(nodes, ancestorId = "f1", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "f2", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "f3", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "doc", candidateDescendantId = "doc"))
            assertFalse(isAncestorOf(nodes, ancestorId = "doc", candidateDescendantId = "f1"))
            assertFalse(isAncestorOf(nodes, ancestorId = "f3", candidateDescendantId = "f1"))
        }

        test("validateTreeDrop rejects cyclic parent drops within same root") {
            val nodes = mapOf(
                "root-1" to listOf(
                    TreeNodeItemState.Folder(nodeId = "f1", rootId = "root-1", parentId = null, name = "F1", sortOrder = 0.0),
                    TreeNodeItemState.Folder(nodeId = "f2", rootId = "root-1", parentId = "f1", name = "F2", sortOrder = 0.0),
                )
            )

            val cycleTarget = validateTreeDrop(
                sourceRootId = "root-1",
                draggedNodeId = "f1",
                targetRootId = "root-1",
                targetNodeId = "f2",
                position = TreeDropPosition.Into,
                isAltPressed = false,
                nodesByRoot = nodes,
            )
            assertFalse(cycleTarget.isValid)
            assertEquals("Cannot move folder into its own subfolder", cycleTarget.errorMessage)

            val validTarget = validateTreeDrop(
                sourceRootId = "root-1",
                draggedNodeId = "f2",
                targetRootId = "root-1",
                targetNodeId = "f1",
                position = TreeDropPosition.Into,
                isAltPressed = false,
                nodesByRoot = nodes,
            )
            assertTrue(validTarget.isValid)
            assertNull(validTarget.errorMessage)
            assertFalse(validTarget.isAliasCreation)

            val aliasTarget = validateTreeDrop(
                sourceRootId = "root-1",
                draggedNodeId = "doc1",
                targetRootId = "root-2",
                targetNodeId = "f2",
                position = TreeDropPosition.Into,
                isAltPressed = true,
                nodesByRoot = nodes,
            )
            assertTrue(aliasTarget.isValid)
            assertTrue(aliasTarget.isCrossRoot)
            assertTrue(aliasTarget.isAliasCreation)
        }

        test("projectLinearizedTree projects roots, folders, documents, aliases, and inherited pins") {
            val roots = listOf(
                RootItemState(rootId = "root-1", name = "My Workspace", isShared = true, role = AccessRole.Editor),
                RootItemState(rootId = "root-2", name = "Second Workspace", isShared = false, role = AccessRole.Owner),
            )
            val nodes = mapOf(
                "root-1" to listOf(
                    TreeNodeItemState.Folder(nodeId = "f-docs", rootId = "root-1", parentId = null, name = "Docs", sortOrder = 0.0, isPinned = false, childCount = 2),
                    TreeNodeItemState.DocRef(nodeId = "ref-readme", rootId = "root-1", parentId = null, name = "README.md", docId = "doc-readme", docTypeId = "lava:type:markdown-ld", sortOrder = 1.0, isPinned = true),
                    TreeNodeItemState.DocRef(nodeId = "ref-guide", rootId = "root-1", parentId = "f-docs", name = "Guide.md", docId = "doc-guide", docTypeId = "lava:type:markdown-ld", sortOrder = 0.0, isPinned = false),
                    TreeNodeItemState.DocAlias(nodeId = "alias-spec", rootId = "root-1", parentId = "f-docs", name = "Spec.md", docId = "doc-spec", docTypeId = "lava:type:markdown-ld", sortOrder = 1.0, isPinned = false, isBroken = true),
                ),
                "root-2" to emptyList(),
            )

            // Roots expanded, folder collapsed
            val rows1 = projectLinearizedTree(
                roots = roots,
                nodesByRoot = nodes,
                expandedNodeIds = setOf("root-1", "root-2"),
            )

            assertEquals(4, rows1.size)
            assertIs<TreeItemRow.RootRow>(rows1[0])
            assertEquals("My Workspace", rows1[0].name)
            assertTrue((rows1[0] as TreeItemRow.RootRow).isShared)
            assertEquals(AccessRole.Editor, (rows1[0] as TreeItemRow.RootRow).role)

            assertIs<TreeItemRow.FolderRow>(rows1[1])
            assertEquals("Docs", rows1[1].name)
            assertEquals(1, rows1[1].depth)
            assertEquals(2, (rows1[1] as TreeItemRow.FolderRow).childCount)

            assertIs<TreeItemRow.DocRefRow>(rows1[2])
            assertEquals("README.md", rows1[2].name)
            assertTrue(rows1[2].isPinned)
            assertFalse(rows1[2].isInheritedPin)

            assertIs<TreeItemRow.RootRow>(rows1[3])
            assertEquals("Second Workspace", rows1[3].name)

            // Expand folder f-docs
            val rows2 = projectLinearizedTree(
                roots = roots,
                nodesByRoot = nodes,
                expandedNodeIds = setOf("root-1", "f-docs", "root-2"),
            )

            assertEquals(6, rows2.size)
            assertIs<TreeItemRow.DocRefRow>(rows2[2])
            assertEquals("Guide.md", rows2[2].name)
            assertEquals(2, rows2[2].depth)

            assertIs<TreeItemRow.DocAliasRow>(rows2[3])
            assertEquals("Spec.md", rows2[3].name)
            assertTrue((rows2[3] as TreeItemRow.DocAliasRow).isBroken)
        }
    }

    testSuite("Presenter interactions and navigation") {
        test("manages selection, expansion, renaming, and document navigation with FakeNavigator") {
            val fakeRepo = FakeTreeRepository(
                initialRoots = listOf(
                    RootItemState(rootId = "root-1", name = "Workspace"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = "root-1", parentId = null, name = "Notes", sortOrder = 0.0, isPinned = false, childCount = 1),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = "root-1", parentId = null, name = "Index.md", docId = "doc-index", docTypeId = "lava:type:markdown-ld", sortOrder = 1.0, isPinned = false),
                        TreeNodeItemState.DocRef(nodeId = "d2", rootId = "root-1", parentId = "f1", name = "Sub.md", docId = "doc-sub", docTypeId = "lava:type:markdown-ld", sortOrder = 0.0, isPinned = false),
                    )
                )
            )

            val graph = getPlatformAppGraph()
            val fakeNav = FakeNavigator(TreeNavigatorScreen(initialRootId = "root-1"))

            val presenter = TreeNavigatorPresenter(
                treeRepository = fakeRepo,
                accessRepository = graph.accessRepository,
                identityRepository = graph.identityRepository,
                screen = TreeNavigatorScreen(initialRootId = "root-1"),
                navigator = fakeNav,
            )

            presenter.test {
                // Initial emission
                var state = awaitItem()
                while (state.linearizedItems.size < 3) {
                    state = awaitItem()
                }

                assertEquals(1, state.roots.size)
                assertEquals("Workspace", state.roots.first().name)
                assertTrue(state.expandedNodeIds.contains("root-1"))

                // Toggle Expand Folder
                state.eventSink(ToggleExpand("f1"))
                var expandedState = awaitItem()
                while (!expandedState.expandedNodeIds.contains("f1") || expandedState.linearizedItems.size < 4) {
                    expandedState = awaitItem()
                }
                assertTrue(expandedState.expandedNodeIds.contains("f1"))

                // Start Renaming Index.md
                expandedState.eventSink(StartRenaming("d1"))
                var renamingState = awaitItem()
                while (renamingState.renamingSelectionEnd != 5) {
                    renamingState = awaitItem()
                }
                assertEquals("d1", renamingState.renamingNodeId)
                assertEquals("Index.md", renamingState.renamingInitialText)
                assertEquals(0, renamingState.renamingSelectionStart)
                assertEquals(5, renamingState.renamingSelectionEnd) // "Index" length

                // Submit Renaming
                renamingState.eventSink(SubmitRenaming("root-1", "d1", "Home.md"))
                var renamedState = awaitItem()
                while (renamedState.renamingNodeId != null) {
                    renamedState = awaitItem()
                }
                assertNull(renamedState.renamingNodeId)

                // Select Document emits goTo on FakeNavigator
                renamedState.eventSink(SelectNode("d1"))
                val nextScreen = fakeNav.awaitNextScreen()
                assertIs<DocumentEditorScreen>(nextScreen)
                assertEquals("root-1", nextScreen.rootId)
                assertEquals("doc-index", nextScreen.docId)

                // Create Document emits goTo on FakeNavigator
                renamedState.eventSink(CreateDocument(rootId = "root-1", title = "NewNote.md"))
                val createdScreen = fakeNav.awaitNextScreen()
                assertIs<DocumentEditorScreen>(createdScreen)
                assertEquals("root-1", createdScreen.rootId)
                assertTrue(createdScreen.docId.isNotBlank())

                // Join Shared Root via invite URI
                val sharedNodes = listOf(
                    TreeNodeItemState.DocRef(
                        nodeId = "shared-doc-1",
                        rootId = "shared-vault",
                        parentId = null,
                        name = "SharedNote.md",
                        sortOrder = 0.0,
                        isPinned = false,
                        docId = "doc-shared-1",
                        docTypeId = "lava:type:markdown-ld",
                    )
                )
                fakeRepo.setNodesForRoot("shared-vault", sharedNodes)

                renamedState.eventSink(OpenJoinRootDialog)
                var dialogState = awaitItem()
                while (!dialogState.isJoinRootDialogOpen) {
                    dialogState = awaitItem()
                }
                assertTrue(dialogState.isJoinRootDialogOpen)

                dialogState.eventSink(
                    SubmitJoinRoot("lava:root?id=shared-vault&name=Shared%20Vault&key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                )

                var joinedState = awaitItem()
                while (joinedState.isJoinRootDialogOpen || joinedState.roots.size < 2 || joinedState.linearizedItems.none { it.id == "shared-doc-1" }) {
                    joinedState = awaitItem()
                }
                assertFalse(joinedState.isJoinRootDialogOpen)
                assertTrue(joinedState.roots.any { it.rootId == "shared-vault" && it.name == "Shared Vault" })
                assertTrue(joinedState.expandedNodeIds.contains("shared-vault"))
                assertTrue(joinedState.linearizedItems.any { it.id == "shared-doc-1" && it.name == "SharedNote.md" })

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Compose UI rendering and event dispatch") {
        @OptIn(ExperimentalTestApi::class)
        test("renders workspace roots and emits actions on click") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state = TreeNavigatorScreen.State(
                roots = listOf(RootItemState(rootId = "root-1", name = "Test Vault", isShared = false)),
                linearizedItems = listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "Test Vault",
                        isExpanded = true,
                    ),
                    TreeItemRow.DocRefRow(
                        id = "doc-row-1",
                        rootId = "root-1",
                        parentId = null,
                        name = "Note.md",
                        docId = "doc-1",
                        docTypeId = "lava:type:markdown-ld",
                        depth = 1,
                        activeGuidelineDepths = emptySet(),
                        isLastSibling = true,
                    )
                ),
                selectedNodeId = "doc-row-1",
                expandedNodeIds = setOf("root-1"),
                eventSink = events::invoke,
            )

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }

                // Verify header text
                onNodeWithText("WORKSPACE ROOTS").assertExists()
                onNodeWithText("Test Vault").assertExists()
                onNodeWithText("Note.md").assertExists()

                // Click doc row
                onNodeWithTag("tree_row_doc-row-1").performClick()
                events.assertEvent(SelectNode("doc-row-1"))

                // Click New Document icon
                onNodeWithTag("btn_new_document").performClick()
                events.assertEvents(
                    SelectNode("doc-row-1"),
                    CreateDocument(rootId = "root-1", parentFolderId = null),
                )

                // Click Join Root button
                onNodeWithTag("btn_join_shared_root").performClick()
                events.assertEvents(
                    SelectNode("doc-row-1"),
                    CreateDocument(rootId = "root-1", parentFolderId = null),
                    OpenJoinRootDialog,
                )
            }
        }

        @OptIn(ExperimentalTestApi::class)
        test("renders join shared root dialog and submits input") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state = TreeNavigatorScreen.State(
                isJoinRootDialogOpen = true,
                joinRootUriInput = "lava:root?id=123&name=Shared",
                eventSink = events::invoke,
            )

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }

                onNodeWithTag("join_shared_root_dialog").assertExists()
                onNodeWithText("Join Shared Root").assertExists()

                onNodeWithTag("btn_submit_join_root").performClick()
                events.assertEvent(SubmitJoinRoot("lava:root?id=123&name=Shared"))
            }
        }
    }
}
