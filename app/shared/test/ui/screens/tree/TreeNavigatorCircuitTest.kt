package io.github.ptitjes.lava.tree

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.DocTypeId
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.TreeChangeEvent
import io.github.ptitjes.lava.core.repository.TreeNodeItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toDocTypeId
import io.github.ptitjes.lava.core.repository.toRootId
import io.github.ptitjes.lava.core.tree.LavaTreeViewStateStore
import io.github.ptitjes.lava.core.tree.RootManifest
import io.github.ptitjes.lava.core.tree.TreeStore
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.VersionVector
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.tree.JoinRootDialogStateHolder
import io.github.ptitjes.lava.ui.screens.tree.TreeDropPosition
import io.github.ptitjes.lava.ui.screens.tree.TreeDropTarget
import io.github.ptitjes.lava.ui.screens.tree.TreeItemRow
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorPresenter
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.screens.tree.TreeSelectionStateHolder
import io.github.ptitjes.lava.ui.screens.tree.WorkspaceTreeStateProducer
import io.github.ptitjes.lava.ui.screens.tree.executeTreeDrop
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.CreateDocument
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.CreateFolder
import io.github.ptitjes.lava.ui.screens.tree.TreeNavigatorScreen.Event.CreateRoot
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeTreeStore(
    initialRoots: List<RootItemState> = emptyList(),
    initialNodes: Map<String, List<TreeNodeItemState>> = emptyMap(),
) : TreeStore {
    private val _roots = MutableStateFlow(initialRoots)
    override val roots: StateFlow<List<RootItemState>> = _roots.asStateFlow()
    override val treeEvents: kotlinx.coroutines.flow.Flow<TreeChangeEvent> = kotlinx.coroutines.flow.emptyFlow()

    private val treeFlows = initialNodes.mapValues { MutableStateFlow(it.value) }.toMutableMap()

    fun setNodesForRoot(rootId: String, nodes: List<TreeNodeItemState>) {
        val flow = treeFlows.getOrPut(rootId) { MutableStateFlow(emptyList()) }
        flow.value = nodes
    }

    override suspend fun refreshRoots() {}

    override fun observeTree(rootId: RootId): StateFlow<List<TreeNodeItemState>> {
        return treeFlows.getOrPut(rootId.value) { MutableStateFlow(emptyList()) }.asStateFlow()
    }

    override suspend fun createRoot(name: String, rootId: RootId?): RootItemState {
        val id = rootId ?: RootId("root-${name.lowercase()}")
        val created = RootItemState(rootId = id, name = name)
        _roots.value = _roots.value + created
        return created
    }

    override suspend fun renameRoot(rootId: RootId, newName: String): Boolean {
        _roots.value = _roots.value.map { if (it.rootId == rootId) it.copy(name = newName) else it }
        return true
    }

    override suspend fun setRootShared(rootId: RootId, isShared: Boolean) {
        _roots.value = _roots.value.map { if (it.rootId == rootId) it.copy(isShared = isShared) else it }
    }

    override suspend fun docIdsForRoot(rootId: RootId): Set<DocId> = emptySet()
    override suspend fun getEagerDocIds(rootId: RootId): Set<DocId> = emptySet()
    override suspend fun findDocTitle(docId: DocId): String? = null
    override fun peekDocumentTitle(rootId: RootId, docId: DocId): String = docId.value
    override suspend fun encodeTreeState(rootId: RootId): ByteArray? = null
    override suspend fun mergeRemoteTreeState(rootId: RootId, remoteBytes: ByteArray): Boolean = false
    override suspend fun compactRoot(rootId: RootId, maxOpsThreshold: Int): Boolean = false
    override suspend fun compactRoot(rootId: RootId, moveCut: VersionVector, metaCut: VersionVector, clockCut: VersionVector): Boolean = false
    override suspend fun getRootCatalog(): LWWMap<String, RootManifest> = LWWMap.empty()
    override suspend fun mergeRootCatalog(remoteCatalog: LWWMap<String, RootManifest>) {}
    override fun handleRemoteTreeChange(rootId: RootId) {}

    override suspend fun createFolder(
        rootId: RootId,
        name: String,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.Folder {
        val flow = treeFlows.getOrPut(rootId.value) { MutableStateFlow(emptyList()) }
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
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocRef {
        val flow = treeFlows.getOrPut(rootId.value) { MutableStateFlow(emptyList()) }
        val docRef = TreeNodeItemState.DocRef(
            nodeId = "ref-${docId.value}",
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
        rootId: RootId,
        docId: DocId,
        name: String,
        docTypeId: DocTypeId,
        parentFolderId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias {
        val flow = treeFlows.getOrPut(rootId.value) { MutableStateFlow(emptyList()) }
        val docAlias = TreeNodeItemState.DocAlias(
            nodeId = "alias-${docId.value}",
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
        rootId: RootId,
        nodeId: String,
        newParentId: String,
        sortOrder: Double,
    ): Boolean {
        val flow = treeFlows[rootId.value] ?: return false
        val current = flow.value
        val updated = current.map { item ->
            if (item.nodeId == nodeId) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(parentId = if (newParentId == rootId.value) null else newParentId, sortOrder = sortOrder)
                    is TreeNodeItemState.DocRef -> item.copy(parentId = if (newParentId == rootId.value) null else newParentId, sortOrder = sortOrder)
                    is TreeNodeItemState.DocAlias -> item.copy(parentId = if (newParentId == rootId.value) null else newParentId, sortOrder = sortOrder)
                }
            } else item
        }
        flow.value = updated
        return true
    }

    override suspend fun moveNodeAcrossRoots(
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double,
    ): Boolean {
        val sourceFlow = treeFlows[sourceRootId.value] ?: return false
        val targetFlow = treeFlows.getOrPut(targetRootId.value) { MutableStateFlow(emptyList()) }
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
        sourceRootId: RootId,
        nodeId: String,
        targetRootId: RootId,
        targetParentId: String?,
        sortOrder: Double,
    ): TreeNodeItemState.DocAlias? {
        val sourceFlow = treeFlows[sourceRootId.value] ?: return null
        val sourceNode = sourceFlow.value.find { it.nodeId == nodeId } ?: return null
        val (docId, docTypeId) = when (sourceNode) {
            is TreeNodeItemState.DocRef -> sourceNode.docId to sourceNode.docTypeId
            is TreeNodeItemState.DocAlias -> sourceNode.docId to sourceNode.docTypeId
            else -> return null
        }
        return createDocAlias(targetRootId, docId, sourceNode.name, docTypeId, targetParentId, sortOrder)
    }

    override suspend fun relinkAlias(
        rootId: RootId,
        nodeId: String,
        newDocId: DocId,
        newDocTypeId: DocTypeId,
        newName: String?,
    ): Boolean {
        val flow = treeFlows[rootId.value] ?: return false
        flow.value = flow.value.map { item ->
            if (item is TreeNodeItemState.DocAlias && item.nodeId == nodeId) {
                item.copy(docId = newDocId, docTypeId = newDocTypeId, isBroken = false, name = newName ?: item.name)
            } else item
        }
        return true
    }

    override suspend fun renameNode(rootId: RootId, nodeId: String, newName: String): Boolean {
        if (nodeId == rootId.value) {
            _roots.value = _roots.value.map { if (it.rootId == rootId) it.copy(name = newName) else it }
            return true
        }
        val inferredDocTypeId =
            when {
                newName.endsWith(".txt", ignoreCase = true) -> DocTypeIds.Text
                newName.endsWith(".md", ignoreCase = true) -> DocTypeIds.Markdown
                newName.endsWith(".mdld", ignoreCase = true) -> DocTypeIds.MarkdownLd
                else -> null
            }
        val flow = treeFlows[rootId.value] ?: return false
        flow.value = flow.value.map { item ->
            if (item.nodeId == nodeId) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(name = newName)
                    is TreeNodeItemState.DocRef ->
                        item.copy(
                            name = newName,
                            docTypeId = inferredDocTypeId ?: item.docTypeId,
                        )
                    is TreeNodeItemState.DocAlias ->
                        item.copy(
                            name = newName,
                            docTypeId = inferredDocTypeId ?: item.docTypeId,
                        )
                }
            } else item
        }
        return true
    }

    override suspend fun deleteNode(rootId: RootId, nodeId: String): Boolean {
        val flow = treeFlows[rootId.value] ?: return false
        flow.value = flow.value.filter { it.nodeId != nodeId }
        return true
    }

    override suspend fun setPinned(rootId: RootId, nodeId: String, pinned: Boolean) {
        val flow = treeFlows[rootId.value] ?: return
        flow.value = flow.value.map { item ->
            if (item.nodeId == nodeId || (item is TreeNodeItemState.DocRef && item.docId.value == nodeId)) {
                when (item) {
                    is TreeNodeItemState.Folder -> item.copy(isPinned = pinned)
                    is TreeNodeItemState.DocRef -> item.copy(isPinned = pinned)
                    is TreeNodeItemState.DocAlias -> item.copy(isPinned = pinned)
                }
            } else item
        }
    }

    override suspend fun isPinned(rootId: RootId, nodeId: String): Boolean {
        val flow = treeFlows[rootId.value] ?: return false
        return flow.value.find { it.nodeId == nodeId || (it is TreeNodeItemState.DocRef && it.docId.value == nodeId) }?.isPinned ?: false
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
                TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "F1", sortOrder = 0.0),
                TreeNodeItemState.Folder(nodeId = "f2", rootId = RootId("root-1"), parentId = "f1", name = "F2", sortOrder = 0.0),
                TreeNodeItemState.Folder(nodeId = "f3", rootId = RootId("root-1"), parentId = "f2", name = "F3", sortOrder = 0.0),
                TreeNodeItemState.DocRef(nodeId = "doc", rootId = RootId("root-1"), parentId = "f3", name = "Doc.md", docId = DocId("doc-1"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0),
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
                    TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "F1", sortOrder = 0.0),
                    TreeNodeItemState.Folder(nodeId = "f2", rootId = RootId("root-1"), parentId = "f1", name = "F2", sortOrder = 0.0),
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
                RootItemState(rootId = RootId("root-1"), name = "My Workspace", isShared = true, role = AccessRole.Editor),
                RootItemState(rootId = RootId("root-2"), name = "Second Workspace", isShared = false, role = AccessRole.Owner),
            )
            val nodes = mapOf(
                "root-1" to listOf(
                    TreeNodeItemState.Folder(nodeId = "f-docs", rootId = RootId("root-1"), parentId = null, name = "Docs", sortOrder = 0.0, isPinned = false, childCount = 2),
                    TreeNodeItemState.DocRef(nodeId = "ref-readme", rootId = RootId("root-1"), parentId = null, name = "README.md", docId = DocId("doc-readme"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0, isPinned = true),
                    TreeNodeItemState.DocRef(nodeId = "ref-guide", rootId = RootId("root-1"), parentId = "f-docs", name = "Guide.md", docId = DocId("doc-guide"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0, isPinned = false),
                    TreeNodeItemState.DocAlias(nodeId = "alias-spec", rootId = RootId("root-1"), parentId = "f-docs", name = "Spec.md", docId = DocId("doc-spec"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0, isPinned = false, isBroken = true),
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
            val fakeRepo = FakeTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Notes", sortOrder = 0.0, isPinned = false, childCount = 1),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Index.md", docId = DocId("doc-index"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0, isPinned = false),
                        TreeNodeItemState.DocRef(nodeId = "d2", rootId = RootId("root-1"), parentId = "f1", name = "Sub.md", docId = DocId("doc-sub"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0, isPinned = false),
                    )
                )
            )

            val fakeNav = FakeNavigator(TreeNavigatorScreen(initialRootId = "root-1"))

            val presenter = TreeNavigatorPresenter(
                treeStore = fakeRepo,
                treeViewStateStore = LavaTreeViewStateStore(),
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
                assertEquals("Primary Root", state.roots.first().name)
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
                while (renamingState.renaming?.selectionEnd != 5) {
                    renamingState = awaitItem()
                }
                val ren = renamingState.renaming
                assertNotNull(ren)
                assertEquals("d1", ren.nodeId)
                assertEquals("Index.md", ren.initialText)
                assertEquals(0, ren.selectionStart)
                assertEquals(5, ren.selectionEnd) // "Index" length

                // Submit Renaming
                renamingState.eventSink(SubmitRenaming("root-1", "d1", "Home.md"))
                var renamedState = awaitItem()
                while (renamedState.renaming != null) {
                    renamedState = awaitItem()
                }
                assertNull(renamedState.renaming)

                // Select Document emits goTo on FakeNavigator
                renamedState.eventSink(SelectNode("d1"))
                val nextScreen = fakeNav.awaitNextScreen()
                assertIs<DocumentEditorScreen>(nextScreen)
                assertEquals(RootId("root-1"), nextScreen.rootId)
                assertEquals(DocId("doc-index"), nextScreen.docId)

                // Create Document emits goTo on FakeNavigator
                renamedState.eventSink(CreateDocument(rootId = "root-1", title = "NewNote.md"))
                val createdScreen = fakeNav.awaitNextScreen()
                assertIs<DocumentEditorScreen>(createdScreen)
                assertEquals(RootId("root-1"), createdScreen.rootId)
                assertTrue(createdScreen.docId.value.isNotBlank())

                // Join Shared Root via invite URI
                val sharedNodes = listOf(
                    TreeNodeItemState.DocRef(
                        nodeId = "shared-doc-1",
                        rootId = RootId("shared-root"),
                        parentId = null,
                        name = "SharedNote.md",
                        sortOrder = 0.0,
                        isPinned = false,
                        docId = DocId("doc-shared-1"),
                        docTypeId = DocTypeIds.MarkdownLd,
                    )
                )
                fakeRepo.setNodesForRoot("shared-root", sharedNodes)

                renamedState.eventSink(OpenJoinRootDialog)
                var dialogState = awaitItem()
                while (dialogState.joinRootDialog == null) {
                    dialogState = awaitItem()
                }
                assertNotNull(dialogState.joinRootDialog)

                dialogState.eventSink(
                    SubmitJoinRoot("lava:root?id=shared-root&name=Shared%20Root&key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                )

                var joinedState = awaitItem()
                while (joinedState.joinRootDialog != null || joinedState.roots.size < 2 || joinedState.linearizedItems.none { it.id == "shared-doc-1" }) {
                    joinedState = awaitItem()
                }
                assertNull(joinedState.joinRootDialog)
                assertTrue(joinedState.roots.any { it.rootId == RootId("shared-root") && it.name == "Shared Root" })
                assertTrue(joinedState.expandedNodeIds.contains("shared-root"))
                assertTrue(joinedState.linearizedItems.any { it.id == "shared-doc-1" && it.name == "SharedNote.md" })

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("creates typed documents and updates docTypeId when renaming file extension") {
            val fakeRepo =
                FakeTreeStore(
                    initialRoots =
                        listOf(
                            RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                        ),
                    initialNodes =
                        mapOf(
                            "root-1" to
                                listOf(
                                    TreeNodeItemState.DocRef(
                                        nodeId = "d1",
                                        rootId = RootId("root-1"),
                                        parentId = null,
                                        name = "Doc.mdld",
                                        docId = DocId("doc-1"),
                                        docTypeId = DocTypeIds.MarkdownLd,
                                        sortOrder = 0.0,
                                    ),
                                ),
                        ),
                )

            val fakeNav = FakeNavigator(TreeNavigatorScreen(initialRootId = "root-1"))
            val presenter =
                TreeNavigatorPresenter(
                    treeStore = fakeRepo,
                    treeViewStateStore = LavaTreeViewStateStore(),
                    screen = TreeNavigatorScreen(initialRootId = "root-1"),
                    navigator = fakeNav,
                )

            presenter.test {
                var state = awaitItem()
                while (state.linearizedItems.size < 2) {
                    state = awaitItem()
                }

                // Create Plain Text Document
                state.eventSink(
                    CreateDocument(
                        rootId = "root-1",
                        title = "Untitled.txt",
                        docTypeId = DocTypeIds.TEXT,
                    ),
                )
                val textScreen = fakeNav.awaitNextScreen()
                assertIs<DocumentEditorScreen>(textScreen)
                var txtDoc = fakeRepo.observeTree(RootId("root-1")).value.find { it.name == "Untitled.txt" }
                while (txtDoc == null) {
                    awaitItem()
                    txtDoc = fakeRepo.observeTree(RootId("root-1")).value.find { it.name == "Untitled.txt" }
                }
                assertIs<TreeNodeItemState.DocRef>(txtDoc)
                assertEquals(DocTypeIds.Text, txtDoc.docTypeId)

                // Rename d1 to .txt and verify docTypeId updates
                state.eventSink(SubmitRenaming("root-1", "d1", "Doc.txt"))
                var d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                while (d1Doc?.name != "Doc.txt") {
                    awaitItem()
                    d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                }
                assertIs<TreeNodeItemState.DocRef>(d1Doc)
                assertEquals(DocTypeIds.Text, d1Doc.docTypeId)

                // Rename d1 back to .md and verify docTypeId updates
                state.eventSink(SubmitRenaming("root-1", "d1", "Doc.md"))
                while (d1Doc?.name != "Doc.md") {
                    awaitItem()
                    d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                }
                assertIs<TreeNodeItemState.DocRef>(d1Doc)
                assertEquals(DocTypeIds.Markdown, d1Doc.docTypeId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("creates personal root and shared root from CreateRoot event") {
            val fakeRepo =
                FakeTreeStore(
                    initialRoots =
                        listOf(
                            RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                        ),
                )

            val fakeNav = FakeNavigator(TreeNavigatorScreen(initialRootId = "root-1"))
            val presenter =
                TreeNavigatorPresenter(
                    treeStore = fakeRepo,
                    treeViewStateStore = LavaTreeViewStateStore(),
                    screen = TreeNavigatorScreen(initialRootId = "root-1"),
                    navigator = fakeNav,
                )

            presenter.test {
                var state = awaitItem()
                while (state.roots.isEmpty()) {
                    state = awaitItem()
                }

                // Create personal root
                state.eventSink(CreateRoot(name = "Personal Notes", isShared = false))
                while (state.roots.none { it.name == "Personal Notes" }) {
                    state = awaitItem()
                }
                val personalRoot = state.roots.find { it.name == "Personal Notes" }
                assertNotNull(personalRoot)
                assertFalse(personalRoot.isShared)

                // Create shared root
                state.eventSink(CreateRoot(name = "Team Docs", isShared = true))
                while (state.roots.none { it.name == "Team Docs" }) {
                    state = awaitItem()
                }
                val sharedRoot = state.roots.find { it.name == "Team Docs" }
                assertNotNull(sharedRoot)
                assertTrue(sharedRoot.isShared)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Keyboard arrow navigation moves selection and toggles expansion.") {
            val fakeRepo = FakeTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Personal Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Notes", sortOrder = 0.0),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Index.md", docId = DocId("doc-index"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0),
                        TreeNodeItemState.DocRef(nodeId = "d2", rootId = RootId("root-1"), parentId = "f1", name = "Sub.md", docId = DocId("doc-sub"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0),
                    )
                )
            )

            val fakeNav = FakeNavigator(TreeNavigatorScreen(initialRootId = "root-1"))
            val presenter = TreeNavigatorPresenter(
                treeStore = fakeRepo,
                treeViewStateStore = LavaTreeViewStateStore(),
                screen = TreeNavigatorScreen(initialRootId = "root-1"),
                navigator = fakeNav,
            )

            presenter.test {
                var state = awaitItem()
                while (state.linearizedItems.size < 3) {
                    state = awaitItem()
                }

                // Initial selected is root-1
                assertEquals("root-1", state.selectedNodeId)

                // NavigateDown moves to f1
                state.eventSink(TreeNavigatorScreen.Event.NavigateDown())
                var navState = awaitItem()
                while (navState.selectedNodeId != "f1" || navState.selectedNodeIds != setOf("f1")) {
                    navState = awaitItem()
                }
                assertEquals("f1", navState.selectedNodeId)
                assertEquals(setOf("f1"), navState.selectedNodeIds)

                // NavigateDown with extendSelection
                navState.eventSink(TreeNavigatorScreen.Event.NavigateDown(extendSelection = true))
                while (navState.selectedNodeId != "d1" || navState.selectedNodeIds != setOf("f1", "d1")) {
                    navState = awaitItem()
                }
                assertEquals("d1", navState.selectedNodeId)
                assertEquals(setOf("f1", "d1"), navState.selectedNodeIds)

                // NavigateUp moves back to f1
                navState.eventSink(TreeNavigatorScreen.Event.NavigateUp())
                while (navState.selectedNodeId != "f1" || navState.selectedNodeIds != setOf("f1")) {
                    navState = awaitItem()
                }
                assertEquals("f1", navState.selectedNodeId)
                assertEquals(setOf("f1"), navState.selectedNodeIds)

                // NavigateRight on collapsed folder f1 expands it
                assertFalse(navState.expandedNodeIds.contains("f1"))
                navState.eventSink(TreeNavigatorScreen.Event.NavigateRight)
                while (!navState.expandedNodeIds.contains("f1") || navState.linearizedItems.size < 4) {
                    navState = awaitItem()
                }
                assertTrue(navState.expandedNodeIds.contains("f1"))

                // NavigateRight on expanded folder f1 selects its first child (d2)
                navState.eventSink(TreeNavigatorScreen.Event.NavigateRight)
                while (navState.selectedNodeId != "d2") {
                    navState = awaitItem()
                }
                assertEquals("d2", navState.selectedNodeId)

                // NavigateLeft on d2 moves selection to parent folder (f1)
                navState.eventSink(TreeNavigatorScreen.Event.NavigateLeft)
                while (navState.selectedNodeId != "f1") {
                    navState = awaitItem()
                }
                assertEquals("f1", navState.selectedNodeId)

                // NavigateLeft on expanded folder f1 collapses it
                navState.eventSink(TreeNavigatorScreen.Event.NavigateLeft)
                while (navState.expandedNodeIds.contains("f1")) {
                    navState = awaitItem()
                }
                assertFalse(navState.expandedNodeIds.contains("f1"))

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Drag and drop dispatches intra-root and cross-root moves and aliases.") {
            val fakeRepo = FakeTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                    RootItemState(rootId = RootId("root-2"), name = "Secondary Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Docs", sortOrder = 0.0),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Article.md", docId = DocId("doc-1"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0),
                    ),
                    "root-2" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f2", rootId = RootId("root-2"), parentId = null, name = "Archive", sortOrder = 0.0),
                    )
                )
            )

            val fakeNav = FakeNavigator(TreeNavigatorScreen())
            val presenter = TreeNavigatorPresenter(
                treeStore = fakeRepo,
                treeViewStateStore = LavaTreeViewStateStore(),
                screen = TreeNavigatorScreen(),
                navigator = fakeNav,
            )

            presenter.test {
                var state = awaitItem()
                while (state.linearizedItems.size < 4) {
                    state = awaitItem()
                }

                // Start dragging d1
                state.eventSink(TreeNavigatorScreen.Event.StartDragging("d1"))
                while (state.drag?.draggedNodeId != "d1") {
                    state = awaitItem()
                }
                assertEquals("d1", state.drag.draggedNodeId)

                // Update drag target
                val targetInto = TreeDropTarget(targetRootId = "root-1", targetNodeId = "f1", position = TreeDropPosition.Into, isValid = true)
                state.eventSink(TreeNavigatorScreen.Event.UpdateDragTarget(targetInto))
                while (state.drag?.dropTarget != targetInto) {
                    state = awaitItem()
                }
                assertEquals(targetInto, state.drag.dropTarget)

                // Cancel dragging
                state.eventSink(TreeNavigatorScreen.Event.CancelDragging)
                while (state.drag != null) {
                    state = awaitItem()
                }
                assertNull(state.drag)

                // Execute drop intra-root into folder f1
                state.eventSink(TreeNavigatorScreen.Event.ExecuteDrop(draggedNodeId = "d1", target = targetInto))
                while (fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }?.parentId != "f1") {
                    state = awaitItem()
                }

                // Verify d1 is moved into f1
                val root1Nodes = fakeRepo.observeTree(RootId("root-1")).value
                val movedD1 = root1Nodes.find { it.nodeId == "d1" }
                assertIs<TreeNodeItemState.DocRef>(movedD1)
                assertEquals("f1", movedD1.parentId)

                // Expand folder f1 so d1 is visible in linearizedItems
                state.eventSink(TreeNavigatorScreen.Event.ToggleExpand("f1"))
                while (!state.expandedNodeIds.contains("f1") || state.linearizedItems.none { it.id == "d1" }) {
                    state = awaitItem()
                }

                // Cross-root move: move d1 from root-1 to root-2 into f2
                val crossTarget = TreeDropTarget(targetRootId = "root-2", targetNodeId = "f2", position = TreeDropPosition.Into, isValid = true)
                state.eventSink(TreeNavigatorScreen.Event.ExecuteDrop(draggedNodeId = "d1", target = crossTarget))
                // Allow state to catch up
                while (fakeRepo.observeTree(RootId("root-2")).value.none { it.nodeId == "d1" }) {
                    state = awaitItem()
                }
                val root2Nodes = fakeRepo.observeTree(RootId("root-2")).value
                val crossMoved = root2Nodes.find { it.nodeId == "d1" }
                assertIs<TreeNodeItemState.DocRef>(crossMoved)
                assertEquals(RootId("root-2"), crossMoved.rootId)
                assertEquals("f2", crossMoved.parentId)

                // Expand folder f2 so d1 is visible in linearizedItems in root-2
                state.eventSink(TreeNavigatorScreen.Event.ToggleExpand("f2"))
                while (!state.expandedNodeIds.contains("f2") || state.linearizedItems.none { it.id == "d1" && it.rootId == "root-2" }) {
                    state = awaitItem()
                }

                // Cross-root alias creation with Alt pressed
                val aliasTarget = TreeDropTarget(targetRootId = "root-1", targetNodeId = "f1", position = TreeDropPosition.Into, isValid = true)
                state.eventSink(TreeNavigatorScreen.Event.ExecuteDrop(draggedNodeId = "d1", target = aliasTarget, isAltPressed = true))
                while (fakeRepo.observeTree(RootId("root-1")).value.none { it is TreeNodeItemState.DocAlias }) {
                    state = awaitItem()
                }
                val aliasNode = fakeRepo.observeTree(RootId("root-1")).value.find { it is TreeNodeItemState.DocAlias }
                assertIs<TreeNodeItemState.DocAlias>(aliasNode)
                assertEquals(DocId("doc-1"), aliasNode.docId)
                assertEquals("f1", aliasNode.parentId)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("WorkspaceTreeStateProducer") {
        test("Observes roots, combines tree nodes, and resolves document titles.") {
            val fakeRepo = FakeTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Special Title.md", docId = DocId("doc-1"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0),
                        TreeNodeItemState.DocAlias(nodeId = "a1", rootId = RootId("root-1"), parentId = null, name = "Aliased Title.md", docId = DocId("doc-2"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0),
                    )
                )
            )

            val producer = WorkspaceTreeStateProducer(fakeRepo)
            val testPresenter = object : Presenter<WorkspaceTreeStateProducer.State> {
                @Composable
                override fun present(): WorkspaceTreeStateProducer.State = producer.produce()
            }

            testPresenter.test {
                var state = awaitItem()
                while (state.roots.isEmpty() || state.treeNodesByRoot["root-1"]?.size != 2) {
                    state = awaitItem()
                }

                assertEquals(1, state.roots.size)
                assertEquals("Primary Root", state.roots.first().name)
                assertEquals(2, state.treeNodesByRoot["root-1"]?.size)

                // Resolve title from DocRef
                assertEquals("Special Title.md", state.resolveTitle("root-1", "doc-1"))

                // Resolve title from DocAlias
                assertEquals("Aliased Title.md", state.resolveTitle("root-1", "doc-2"))

                // Resolve unknown doc falls back to docId
                assertEquals("doc-unknown", state.resolveTitle("root-1", "doc-unknown"))
                assertEquals("Custom Fallback", state.resolveTitle("root-1", "doc-unknown", "Custom Fallback"))

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("TreeSelectionStateHolder") {
        test("Manages selection, multi-select, and renaming state.") {
            val holder = TreeSelectionStateHolder(initialSelectedNodeId = "init-1")
            assertEquals("init-1", holder.selectedNodeId)
            assertEquals(setOf("init-1"), holder.selectedNodeIds)
            assertNull(holder.renaming)

            holder.selectNode("node-2")
            assertEquals("node-2", holder.selectedNodeId)
            assertEquals(setOf("node-2"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-3")
            assertEquals("node-3", holder.selectedNodeId)
            assertEquals(setOf("node-2", "node-3"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-3")
            assertEquals("node-2", holder.selectedNodeId)
            assertEquals(setOf("node-2"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-2")
            assertNull(holder.selectedNodeId)
            assertEquals(emptySet(), holder.selectedNodeIds)

            holder.clearSelection()
            assertNull(holder.selectedNodeId)
            assertTrue(holder.selectedNodeIds.isEmpty())

            val items = listOf(
                TreeItemRow.RootRow(id = "root-1", rootId = "root-1", name = "MyRoot", isExpanded = true),
                TreeItemRow.DocRefRow(id = "doc-1", rootId = "root-1", parentId = null, name = "Readme.txt", docId = "d1", docTypeId = "lava:type:markdown-ld", depth = 1),
            )
            holder.startRenaming(items, "doc-1")
            val ren = holder.renaming
            assertTrue(ren != null)
            assertEquals("doc-1", ren.nodeId)
            assertEquals("Readme.txt", ren.initialText)
            assertEquals(0, ren.selectionStart)
            assertEquals(6, ren.selectionEnd) // "Readme" length

            holder.cancelRenaming()
            assertNull(holder.renaming)
        }
    }

    testSuite("TreeDropOperations") {
        test("Executes drop above, below, and into folders.") {
            val fakeRepo = FakeTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Folder1", sortOrder = 0.0),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Doc1.md", docId = DocId("doc-1"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0),
                        TreeNodeItemState.DocRef(nodeId = "d2", rootId = RootId("root-1"), parentId = "f1", name = "Doc2.md", docId = DocId("doc-2"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0),
                    )
                )
            )

            val rows = listOf(
                TreeItemRow.RootRow(id = "root-1", rootId = "root-1", name = "Primary Root", isExpanded = true),
                TreeItemRow.FolderRow(id = "f1", rootId = "root-1", parentId = null, name = "Folder1", isExpanded = true, childCount = 1, depth = 1),
                TreeItemRow.DocRefRow(id = "d2", rootId = "root-1", parentId = "f1", name = "Doc2.md", docId = "doc-2", docTypeId = "lava:type:markdown-ld", depth = 2),
                TreeItemRow.DocRefRow(id = "d1", rootId = "root-1", parentId = null, name = "Doc1.md", docId = "doc-1", docTypeId = "lava:type:markdown-ld", depth = 1),
            )

            // Drop d1 Above d2 (targetParentId is f1)
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target = TreeDropTarget(targetRootId = "root-1", targetNodeId = "d2", position = TreeDropPosition.Above, isValid = true),
            )
            val d1AfterAbove = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterAbove)
            assertEquals("f1", d1AfterAbove.parentId)

            // Move d1 back to root
            fakeRepo.moveNode(rootId = RootId("root-1"), nodeId = "d1", newParentId = "root-1")

            // Drop d1 Below d2 (targetParentId is f1)
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target = TreeDropTarget(targetRootId = "root-1", targetNodeId = "d2", position = TreeDropPosition.Below, isValid = true),
            )
            val d1AfterBelow = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterBelow)
            assertEquals("f1", d1AfterBelow.parentId)

            // Move d1 back to root
            fakeRepo.moveNode(rootId = RootId("root-1"), nodeId = "d1", newParentId = "root-1")

            // Drop d1 Into f1
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target = TreeDropTarget(targetRootId = "root-1", targetNodeId = "f1", position = TreeDropPosition.Into, isValid = true),
            )
            val d1AfterInto = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterInto)
            assertEquals("f1", d1AfterInto.parentId)
        }
    }

    testSuite("Compose UI rendering and event dispatch") {
        @OptIn(ExperimentalTestApi::class)
        test("renders workspace roots and emits actions on click") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state = TreeNavigatorScreen.State(
                roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Test Root", isShared = false)),
                linearizedItems = listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "Test Root",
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
                onNodeWithText("Test Root").assertExists()
                onNodeWithText("Note.md").assertExists()

                // Click doc row
                onNodeWithTag("tree_row_doc-row-1").performClick()
                events.assertEvent(SelectNode("doc-row-1"))

                // Click Join Root button
                onNodeWithTag("btn_join_shared_root").performClick()
                events.assertEvents(
                    SelectNode("doc-row-1"),
                    OpenJoinRootDialog,
                )
            }
        }

        @OptIn(ExperimentalTestApi::class)
        test("renders join shared root dialog and submits input") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state = TreeNavigatorScreen.State(
                joinRootDialog = TreeNavigatorScreen.JoinRootDialogState(
                    uriInput = "lava:root?id=123&name=Shared",
                ),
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

        @OptIn(ExperimentalTestApi::class)
        test("renders all new options in dropdown menu and emits typed creation events") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Test Root")),
                    selectedNodeId = "root-1",
                    expandedNodeIds = setOf("root-1"),
                    eventSink = events::invoke,
                )

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }

                // Click "+" menu button
                onNodeWithTag("btn_new_menu").performClick()
                onNodeWithTag("menu_new_items").assertExists()
                onNodeWithTag("menu_item_new_personal_root").assertExists()
                onNodeWithTag("menu_item_new_shared_root").assertExists()
                onNodeWithTag("menu_item_new_folder").assertExists()
                onNodeWithTag("menu_item_new_txt").assertExists()
                onNodeWithTag("menu_item_new_md").assertExists()
                onNodeWithTag("menu_item_new_mdld").assertExists()

                // Click Markdown Plain item
                onNodeWithTag("menu_item_new_md").performClick()
                events.assertEvent(
                    CreateDocument(
                        rootId = "root-1",
                        title = "Untitled.md",
                        docTypeId = DocTypeIds.MARKDOWN,
                        parentFolderId = null,
                    ),
                )
            }
        }
    }
}
