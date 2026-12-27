package io.github.ptitjes.lava.ui.tree

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.dp
import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.foundation.toDocTypeId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.CreateDocument
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.CreateFolder
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.CreateRoot
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.OpenJoinRootDialog
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.SelectNode
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.StartRenaming
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.SubmitJoinRoot
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.SubmitRenaming
import io.github.ptitjes.lava.ui.contracts.TreeNavigatorScreen.Event.ToggleExpand
import io.github.ptitjes.lava.ui.contracts.TreeViewStateStore
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.contracts.WorkbenchTreeStateProducer
import io.github.ptitjes.lava.ui.contracts.name
import io.github.ptitjes.lava.ui.kit.LavaUiCapabilities
import io.github.ptitjes.lava.ui.kit.LavaWidthClass
import io.github.ptitjes.lava.ui.kit.LocalLavaUiCapabilities
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private class FakeStageAdapter(
    override val docTypeId: String,
    override val displayName: String,
    override val defaultUntitledName: String,
    override val menuItemTestTag: String,
) : DocumentStageAdapter {
    override fun createStageController(
        docId: String,
        document: Document<*, *, *>?,
        fallbackText: String,
    ): StageEditorController = error("Not needed for tree test")

    @Composable
    override fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot = TocSnapshot()

    @Composable
    override fun RenderStage(
        stageController: StageEditorController,
        listState: androidx.compose.foundation.lazy.LazyListState,
        layoutRegistry: VisibleBlockLayoutRegistry,
        viewportOverlayContent: @Composable BoxScope.() -> Unit,
        trailingToolbarActions: @Composable RowScope.() -> Unit,
        modifier: Modifier,
    ) {}

    @Composable
    override fun RenderIcon(
        tint: Color,
        modifier: Modifier,
    ) {}
}

internal fun mockTreeStore(
    initialRoots: List<RootItemState> = emptyList(),
    initialNodes: Map<String, List<TreeNodeItemState>> = emptyMap(),
    rootsFlow: MutableStateFlow<List<RootItemState>> = MutableStateFlow(initialRoots),
    treeFlows: MutableMap<String, MutableStateFlow<List<TreeNodeItemState>>> =
        initialNodes.mapValues { MutableStateFlow(it.value) }.toMutableMap(),
): TreeStore =
    mock<TreeStore> {
        every { roots } returns rootsFlow.asStateFlow()
        every { observeTree(any()) } calls { (rootId: RootId) ->
            treeFlows.getOrPut(rootId.value) { MutableStateFlow(emptyList()) }.asStateFlow()
        }
        every { peekDocumentTitle(any(), any()) } calls { args -> args.arg<DocId>(1).value }
        everySuspend { createRoot(any(), any()) } calls { (name: String, rootId: RootId?) ->
            val id = rootId ?: RootId("root-${name.lowercase()}")
            val created = RootItemState(rootId = id, name = name)
            rootsFlow.value = rootsFlow.value + created
            created
        }
        everySuspend { setRootShared(any(), any()) } calls { (rootId: RootId, isShared: Boolean) ->
            rootsFlow.value = rootsFlow.value.map { if (it.rootId == rootId) it.copy(isShared = isShared) else it }
        }
        everySuspend { createFolder(any(), any(), any(), any()) } calls { (rootId: RootId, name: String, parentFolderId: String?, sortOrder: Double) ->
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
            folder
        }
        everySuspend { createDocRef(any(), any(), any(), any(), any(), any()) } calls { (rootId: RootId, docId: DocId, name: String, docTypeId: DocTypeId, parentFolderId: String?, sortOrder: Double) ->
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
            docRef
        }
        everySuspend { createDocAlias(any(), any(), any(), any(), any(), any()) } calls { (rootId: RootId, docId: DocId, name: String, docTypeId: DocTypeId, parentFolderId: String?, sortOrder: Double) ->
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
            docAlias
        }
        everySuspend { moveNode(any(), any(), any(), any()) } calls { (rootId: RootId, nodeId: String, newParentId: String, sortOrder: Double) ->
            val flow = treeFlows[rootId.value] ?: return@calls false
            flow.value = flow.value.map { item ->
                if (item.nodeId == nodeId) {
                    val parent = if (newParentId == rootId.value) null else newParentId
                    when (item) {
                        is TreeNodeItemState.Folder -> item.copy(parentId = parent, sortOrder = sortOrder)
                        is TreeNodeItemState.DocRef -> item.copy(parentId = parent, sortOrder = sortOrder)
                        is TreeNodeItemState.DocAlias -> item.copy(parentId = parent, sortOrder = sortOrder)
                    }
                } else {
                    item
                }
            }
            true
        }
        everySuspend { moveNodeAcrossRoots(any(), any(), any(), any(), any()) } calls { (sourceRootId: RootId, nodeId: String, targetRootId: RootId, targetParentId: String?, sortOrder: Double) ->
            val sourceFlow = treeFlows[sourceRootId.value] ?: return@calls false
            val targetFlow = treeFlows.getOrPut(targetRootId.value) { MutableStateFlow(emptyList()) }
            val nodeToMove = sourceFlow.value.find { it.nodeId == nodeId } ?: return@calls false
            sourceFlow.value = sourceFlow.value.filter { it.nodeId != nodeId }
            val updatedNode = when (nodeToMove) {
                is TreeNodeItemState.Folder -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
                is TreeNodeItemState.DocRef -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
                is TreeNodeItemState.DocAlias -> nodeToMove.copy(rootId = targetRootId, parentId = targetParentId, sortOrder = sortOrder)
            }
            targetFlow.value = targetFlow.value + updatedNode
            true
        }
        everySuspend { createCrossRootAlias(any(), any(), any(), any(), any()) } calls { (sourceRootId: RootId, nodeId: String, targetRootId: RootId, targetParentId: String?, sortOrder: Double) ->
            val sourceFlow = treeFlows[sourceRootId.value] ?: return@calls null
            val sourceNode = sourceFlow.value.find { it.nodeId == nodeId } ?: return@calls null
            val (docId, docTypeId) = when (sourceNode) {
                is TreeNodeItemState.DocRef -> sourceNode.docId to sourceNode.docTypeId
                is TreeNodeItemState.DocAlias -> sourceNode.docId to sourceNode.docTypeId
                else -> return@calls null
            }
            val targetFlow = treeFlows.getOrPut(targetRootId.value) { MutableStateFlow(emptyList()) }
            val docAlias = TreeNodeItemState.DocAlias(
                nodeId = "alias-${docId.value}",
                rootId = targetRootId,
                parentId = targetParentId,
                name = sourceNode.name,
                sortOrder = sortOrder,
                isPinned = false,
                docId = docId,
                docTypeId = docTypeId,
                isBroken = false,
            )
            targetFlow.value = targetFlow.value + docAlias
            docAlias
        }
        everySuspend { renameNode(any(), any(), any()) } calls { (rootId: RootId, nodeId: String, newName: String) ->
            if (nodeId == rootId.value) {
                rootsFlow.value = rootsFlow.value.map { if (it.rootId == rootId) it.copy(name = newName) else it }
                return@calls true
            }
            val flow = treeFlows[rootId.value] ?: return@calls false
            flow.value = flow.value.map { item ->
                if (item.nodeId == nodeId) {
                    when (item) {
                        is TreeNodeItemState.Folder -> item.copy(name = newName)
                        is TreeNodeItemState.DocRef -> item.copy(name = newName)
                        is TreeNodeItemState.DocAlias -> item.copy(name = newName)
                    }
                } else {
                    item
                }
            }
            true
        }
    }

val TreeNavigatorCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Presenter interactions and navigation") {
        test("manages selection, expansion, renaming, and document navigation with FakeNavigator") {
            val treeFlows = mutableMapOf<String, MutableStateFlow<List<TreeNodeItemState>>>()
            val fakeRepo = mockTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Notes", sortOrder = 0.0, isPinned = false, childCount = 1),
                        TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Index.md", docId = DocId("doc-index"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0, isPinned = false),
                        TreeNodeItemState.DocRef(nodeId = "d2", rootId = RootId("root-1"), parentId = "f1", name = "Sub.md", docId = DocId("doc-sub"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0, isPinned = false),
                    )
                ),
                treeFlows = treeFlows.apply {
                    put(
                        "root-1",
                        MutableStateFlow(
                            listOf(
                                TreeNodeItemState.Folder(nodeId = "f1", rootId = RootId("root-1"), parentId = null, name = "Notes", sortOrder = 0.0, isPinned = false, childCount = 1),
                                TreeNodeItemState.DocRef(nodeId = "d1", rootId = RootId("root-1"), parentId = null, name = "Index.md", docId = DocId("doc-index"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 1.0, isPinned = false),
                                TreeNodeItemState.DocRef(nodeId = "d2", rootId = RootId("root-1"), parentId = "f1", name = "Sub.md", docId = DocId("doc-sub"), docTypeId = DocTypeIds.MarkdownLd, sortOrder = 0.0, isPinned = false),
                            )
                        ),
                    )
                },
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
                while (renamingState.renaming?.selectionEnd != 8) {
                    renamingState = awaitItem()
                }
                val ren = renamingState.renaming
                assertNotNull(ren)
                assertEquals("d1", ren.nodeId)
                assertEquals("Index.md", ren.initialText)
                assertEquals(0, ren.selectionStart)
                assertEquals(8, ren.selectionEnd) // full name length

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
                treeFlows.getOrPut("shared-root") { MutableStateFlow(emptyList()) }.value = sharedNodes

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

        test("creates typed documents and preserves docTypeId when renaming") {
            val fakeRepo =
                mockTreeStore(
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

                // Rename d1 to Doc.txt and verify docTypeId is preserved
                state.eventSink(SubmitRenaming("root-1", "d1", "Doc.txt"))
                var d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                while (d1Doc?.name != "Doc.txt") {
                    awaitItem()
                    d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                }
                assertIs<TreeNodeItemState.DocRef>(d1Doc)
                assertEquals(DocTypeIds.MarkdownLd, d1Doc.docTypeId)

                // Rename d1 back to Doc.md and verify docTypeId is preserved
                state.eventSink(SubmitRenaming("root-1", "d1", "Doc.md"))
                while (d1Doc?.name != "Doc.md") {
                    awaitItem()
                    d1Doc = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
                }
                assertIs<TreeNodeItemState.DocRef>(d1Doc)
                assertEquals(DocTypeIds.MarkdownLd, d1Doc.docTypeId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("creates personal root and shared root from CreateRoot event") {
            val fakeRepo =
                mockTreeStore(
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
            val fakeRepo = mockTreeStore(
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

        test("Selects and expands ancestors for the top-most matching active document.") {
            val fakeRepo = mockTreeStore(
                initialRoots = listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Personal Root"),
                ),
                initialNodes = mapOf(
                    "root-1" to listOf(
                        TreeNodeItemState.Folder(
                            nodeId = "f1",
                            rootId = RootId("root-1"),
                            parentId = null,
                            name = "Notes",
                            sortOrder = 0.0,
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "d-sub",
                            rootId = RootId("root-1"),
                            parentId = "f1",
                            name = "Sub.md",
                            docId = DocId("doc-target"),
                            docTypeId = DocTypeIds.MarkdownLd,
                            sortOrder = 0.0,
                        ),
                        TreeNodeItemState.DocRef(
                            nodeId = "d-later",
                            rootId = RootId("root-1"),
                            parentId = null,
                            name = "Later.md",
                            docId = DocId("doc-target"),
                            docTypeId = DocTypeIds.MarkdownLd,
                            sortOrder = 1.0,
                        ),
                    ),
                ),
            )

            val screen =
                TreeNavigatorScreen(
                    initialRootId = "root-1",
                    activeRootId = "root-1",
                    activeDocId = "doc-target",
                )
            val presenter = TreeNavigatorPresenter(
                treeStore = fakeRepo,
                treeViewStateStore = LavaTreeViewStateStore(),
                screen = screen,
                navigator = FakeNavigator(screen),
            )

            presenter.test {
                var state = awaitItem()
                // Do not flash selection on the root row while resolving activeDocId
                assertNull(state.selectedNodeId)
                assertTrue(state.selectedNodeIds.isEmpty())
                while (state.selectedNodeId != "d-sub") {
                    state = awaitItem()
                }

                assertEquals("d-sub", state.selectedNodeId)
                assertEquals(setOf("d-sub"), state.selectedNodeIds)
                assertTrue(state.expandedNodeIds.contains("root-1"))
                assertTrue(state.expandedNodeIds.contains("f1"))

                // Subsequent user selection is not overridden
                state.eventSink(TreeNavigatorScreen.Event.SelectNode("d-later"))
                while (state.selectedNodeId != "d-later") {
                    state = awaitItem()
                }
                assertEquals("d-later", state.selectedNodeId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Drag and drop dispatches intra-root and cross-root moves and aliases.") {
            val fakeRepo = mockTreeStore(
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
                assertEquals("d1", state.drag?.draggedNodeId)

                // Update drag target
                val targetInto = TreeDropTarget(targetRootId = "root-1", targetNodeId = "f1", position = TreeDropPosition.Into, isValid = true)
                state.eventSink(TreeNavigatorScreen.Event.UpdateDragTarget(targetInto))
                while (state.drag?.dropTarget != targetInto) {
                    state = awaitItem()
                }
                assertEquals(targetInto, state.drag?.dropTarget)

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

    testSuite("WorkbenchTreeStateProducer") {
        test("Observes roots, combines tree nodes, and resolves document titles.") {
            val fakeRepo = mockTreeStore(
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

            val producer = LavaWorkbenchTreeStateProducer(fakeRepo)
            val testPresenter = object : Presenter<WorkbenchTreeStateProducer.State> {
                @Composable
                override fun present(): WorkbenchTreeStateProducer.State = producer.produce()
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

    testSuite("Compose UI rendering and event dispatch") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders workspace roots and emits actions on click") {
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

            
                setContent {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }

                // Verify header text is removed and tree rows render
                onNodeWithText("WORKSPACE ROOTS").assertDoesNotExist()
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders join shared root dialog and submits input") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state = TreeNavigatorScreen.State(
                joinRootDialog = TreeNavigatorScreen.JoinRootDialogState(
                    uriInput = "lava:root?id=123&name=Shared",
                ),
                eventSink = events::invoke,
            )

            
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders all new options in dropdown menu and emits typed creation events") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val fakeTxtAdapter = FakeStageAdapter(
                docTypeId = DocTypeIds.TEXT,
                displayName = "Plain Text",
                defaultUntitledName = "Untitled",
                menuItemTestTag = "menu_item_new_txt",
            )
            val fakeMdAdapter = FakeStageAdapter(
                docTypeId = DocTypeIds.MARKDOWN,
                displayName = "Markdown",
                defaultUntitledName = "Untitled",
                menuItemTestTag = "menu_item_new_md",
            )
            val fakeMdLdAdapter = FakeStageAdapter(
                docTypeId = DocTypeIds.MARKDOWN_LD,
                displayName = "Linked Document",
                defaultUntitledName = "Untitled",
                menuItemTestTag = "menu_item_new_mdld",
            )
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Test Root")),
                    selectedNodeId = "root-1",
                    expandedNodeIds = setOf("root-1"),
                    stageAdapters = listOf(fakeTxtAdapter, fakeMdAdapter, fakeMdLdAdapter),
                    eventSink = events::invoke,
                )

            
                setContent {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }

                // Click "+" menu button
                onNodeWithTag("btn_new_menu").performClick()
                onNodeWithTag("menu_new_items", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_personal_root", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_shared_root", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_folder", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_txt", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_md", useUnmergedTree = true).assertExists()
                onNodeWithTag("menu_item_new_mdld", useUnmergedTree = true).assertExists()

                // Click Markdown Plain item
                onNodeWithTag("menu_item_new_md", useUnmergedTree = true).performClick()
                events.assertEvent(
                    CreateDocument(
                        rootId = "root-1",
                        title = "Untitled",
                        docTypeId = DocTypeIds.MARKDOWN,
                        parentFolderId = null,
                    ),
                )
        }
    }

    testSuite("Touch Tree Navigator UI interactions") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders rows with >= 44.dp height, overflow button, and opens action sheet on touch") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Personal Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.RootRow(
                                id = "root-1",
                                rootId = "root-1",
                                name = "Personal Workspace",
                                isShared = false,
                                isExpanded = true,
                                depth = 0,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                            TreeItemRow.DocRefRow(
                                id = "doc-1",
                                rootId = "root-1",
                                parentId = null,
                                name = "Readme.md",
                                docId = "doc-1",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Assert row is displayed and has >= 44.dp height
            onNodeWithTag("tree_row_root-1").assertIsDisplayed().assertHeightIsAtLeast(44.dp)
            onNodeWithTag("tree_row_doc-1").assertIsDisplayed().assertHeightIsAtLeast(44.dp)

            // Verify overflow button exists on touch
            onNodeWithTag("tree_row_overflow_root-1").assertIsDisplayed()
            onNodeWithTag("tree_row_overflow_doc-1").assertIsDisplayed()

            // Verify desktop inline share badge is omitted on touch
            onNodeWithTag("btn_share_root_root-1").assertDoesNotExist()

            // Click overflow button on doc row to open Action Sheet
            onNodeWithTag("tree_row_overflow_doc-1").performClick()

            // Action sheet should display title and document actions
            onAllNodesWithText("Readme.md").assertCountEquals(2)
            onNodeWithTag("action_rename").assertIsDisplayed()
            onNodeWithTag("action_move").assertIsDisplayed()
            onNodeWithTag("action_pin").assertIsDisplayed()
            onNodeWithTag("action_delete").assertIsDisplayed()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("long-press opens Action Sheet and triggers Share and New Document for Root") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Workspace Root")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.RootRow(
                                id = "root-1",
                                rootId = "root-1",
                                name = "Workspace Root",
                                isShared = true,
                                isExpanded = true,
                                depth = 0,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Long press root row
            onNodeWithTag("tree_row_root-1").performTouchInput { longClick() }

            // Root Action Sheet items
            onAllNodesWithText("Workspace Root").assertCountEquals(2)
            onNodeWithTag("action_share").assertIsDisplayed()
            onNodeWithTag("action_new_document").assertIsDisplayed()
            onNodeWithTag("action_new_folder").assertIsDisplayed()
            onNodeWithTag("action_rename").assertIsDisplayed()
            onNodeWithTag("action_pin").assertIsDisplayed()
            onNodeWithTag("action_delete").assertIsDisplayed()

            // Tap Share
            onNodeWithTag("action_share").performClick()
            events.assertEvent(TreeNavigatorScreen.Event.OpenShareRoot("root-1"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renaming via dialog dispatches SubmitRenaming event") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Test Root")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.DocRefRow(
                                id = "doc-1",
                                rootId = "root-1",
                                parentId = null,
                                name = "OldName.md",
                                docId = "doc-1",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Open action sheet
            onNodeWithTag("tree_row_overflow_doc-1").performClick()

            // Tap Rename
            onNodeWithTag("action_rename").performClick()

            // Rename dialog is displayed
            onNodeWithTag("tree_rename_dialog").assertIsDisplayed()
            onNodeWithTag("tree_rename_input").assertIsDisplayed()

            // Enter new name and click Save
            onNodeWithTag("tree_rename_input").performTextReplacement("NewName.md")
            onNodeWithTag("tree_rename_save").performClick()

            events.assertEvent(
                TreeNavigatorScreen.Event.SubmitRenaming(
                    rootId = "root-1",
                    nodeId = "doc-1",
                    newName = "NewName.md",
                ),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("selecting Move to... opens destination sheet and dispatches ExecuteDrop") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "My Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.RootRow(
                                id = "root-1",
                                rootId = "root-1",
                                name = "My Workspace",
                                isShared = false,
                                isExpanded = true,
                                depth = 0,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                            TreeItemRow.FolderRow(
                                id = "folder-dest",
                                rootId = "root-1",
                                parentId = null,
                                name = "Archive",
                                isExpanded = false,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = false,
                                childCount = 0,
                            ),
                            TreeItemRow.DocRefRow(
                                id = "doc-to-move",
                                rootId = "root-1",
                                parentId = null,
                                name = "Draft.md",
                                docId = "doc-to-move",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Open action sheet for Draft.md
            onNodeWithTag("tree_row_overflow_doc-to-move").performClick()

            // Tap Move to...
            onNodeWithTag("action_move").performClick()

            // Move sheet should show candidate destinations
            onNodeWithTag("tree_move_sheet").assertIsDisplayed()
            onNodeWithTag("tree_move_dest_root-1").assertIsDisplayed()
            onNodeWithTag("tree_move_dest_folder-dest").assertIsDisplayed()

            // Pick folder-dest
            onNodeWithTag("tree_move_dest_folder-dest").performClick()

            events.assertEvent(
                TreeNavigatorScreen.Event.ExecuteDrop(
                    draggedNodeId = "doc-to-move",
                    target =
                        TreeDropTarget(
                            targetRootId = "root-1",
                            targetNodeId = "folder-dest",
                            position = TreeDropPosition.Into,
                        ),
                    isAltPressed = false,
                ),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("selecting Delete opens confirmation dialog and dispatches DeleteNode on confirm") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.DocRefRow(
                                id = "doc-1",
                                rootId = "root-1",
                                parentId = null,
                                name = "ToDelete.md",
                                docId = "doc-1",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Open action sheet
            onNodeWithTag("tree_row_overflow_doc-1").performClick()

            // Tap Delete
            onNodeWithTag("action_delete").performClick()

            // Confirmation dialog shown
            onNodeWithTag("tree_delete_dialog").assertIsDisplayed()
            onNodeWithText("Delete ToDelete.md?").assertIsDisplayed()

            // Click Cancel first
            onNodeWithTag("tree_delete_cancel_btn").performClick()
            onNodeWithTag("tree_delete_dialog").assertDoesNotExist()

            // Open delete dialog again
            onNodeWithTag("tree_row_overflow_doc-1").performClick()
            onNodeWithTag("action_delete").performClick()

            // Confirm delete
            onNodeWithTag("tree_delete_confirm_btn").performClick()
            events.assertEvent(
                TreeNavigatorScreen.Event.DeleteNode(
                    rootId = "root-1",
                    nodeId = "doc-1",
                ),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("broken alias exposes Relink and Remove actions in Action Sheet on touch") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.DocAliasRow(
                                id = "alias-broken",
                                rootId = "root-1",
                                parentId = null,
                                name = "BrokenRef",
                                docId = "missing-doc",
                                docTypeId = DocTypeIds.MARKDOWN,
                                isBroken = true,
                                targetPath = null,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Open action sheet
            onNodeWithTag("tree_row_overflow_alias-broken").performClick()

            // Relink and Remove options should be visible
            onNodeWithTag("action_relink").assertIsDisplayed()
            onNodeWithTag("action_remove_alias").assertIsDisplayed()

            // Tap Remove
            onNodeWithTag("action_remove_alias").performClick()
            events.assertEvent(TreeNavigatorScreen.Event.RemoveBrokenAlias("root-1", "alias-broken"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("desktop mode preserves 28.dp row height and inline action badges") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Shared Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.RootRow(
                                id = "root-1",
                                rootId = "root-1",
                                name = "Shared Workspace",
                                isShared = true,
                                isExpanded = true,
                                depth = 0,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Expanded,
                            isTouchPlatform = false,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            // Desktop renders inline Share badge
            onNodeWithTag("btn_share_root_root-1").assertIsDisplayed()

            // Desktop does not render touch overflow button
            onNodeWithTag("tree_row_overflow_root-1").assertDoesNotExist()

            // Clicking inline Share dispatches OpenShareRoot
            onNodeWithTag("btn_share_root_root-1").performClick()
            events.assertEvent(TreeNavigatorScreen.Event.OpenShareRoot("root-1"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("desktop right-click opens context menu anchored to row and triggers inline Rename") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.DocRefRow(
                                id = "doc-1",
                                rootId = "root-1",
                                parentId = null,
                                name = "Notes.md",
                                docId = "doc-1",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Expanded,
                            isTouchPlatform = false,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            onNodeWithTag("tree_row_doc-1").performMouseInput { rightClick() }

            onNodeWithTag("tree_context_menu", useUnmergedTree = true).assertExists()
            onNodeWithTag("action_rename", useUnmergedTree = true).assertExists()
            onNodeWithTag("action_move", useUnmergedTree = true).assertExists()
            onNodeWithTag("action_pin", useUnmergedTree = true).assertExists()
            onNodeWithTag("action_delete", useUnmergedTree = true).assertExists()

            // Right-clicking should not select/navigate to the document
            events.assertNoEvents()

            // Clicking Rename on desktop dispatches inline StartRenaming
            onNodeWithTag("action_rename", useUnmergedTree = true).performClick()
            events.assertEvent(StartRenaming("doc-1"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("desktop right-click context menu Delete opens confirmation dialog and dispatches DeleteNode") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Workspace")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.DocRefRow(
                                id = "doc-1",
                                rootId = "root-1",
                                parentId = null,
                                name = "Notes.md",
                                docId = "doc-1",
                                docTypeId = DocTypeIds.MARKDOWN,
                                depth = 1,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Expanded,
                            isTouchPlatform = false,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            onNodeWithTag("tree_row_doc-1").performMouseInput { rightClick() }
            onNodeWithTag("action_delete", useUnmergedTree = true).performClick()

            onNodeWithTag("tree_delete_dialog").assertIsDisplayed()
            onNodeWithTag("tree_delete_confirm_btn").performClick()

            events.assertEvent(
                TreeNavigatorScreen.Event.DeleteNode(
                    rootId = "root-1",
                    nodeId = "doc-1",
                ),
            )
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("hides Share badge and Share menu item for default personal root") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val personalId = RootId.DEFAULT_PERSONAL.value
            val state =
                TreeNavigatorScreen.State(
                    roots = listOf(RootItemState(rootId = RootId.DEFAULT_PERSONAL, name = "Personal")),
                    linearizedItems =
                        listOf(
                            TreeItemRow.RootRow(
                                id = personalId,
                                rootId = personalId,
                                name = "Personal",
                                isShared = false,
                                isExpanded = true,
                                depth = 0,
                                isPinned = false,
                                isInheritedPin = false,
                                activeGuidelineDepths = emptySet(),
                                isLastSibling = true,
                            ),
                        ),
                    eventSink = events::invoke,
                )

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Expanded,
                            isTouchPlatform = false,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(state = state)
                    }
                }
            }

            onNodeWithTag("btn_share_root_$personalId").assertDoesNotExist()

            onNodeWithTag("tree_row_$personalId").performMouseInput { rightClick() }
            onNodeWithTag("tree_context_menu", useUnmergedTree = true).assertExists()
            onNodeWithTag("action_share", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("action_new_document", useUnmergedTree = true).assertExists()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("does not scroll when selected item is already fully visible") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val items =
                listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "Personal",
                        isShared = false,
                        isExpanded = true,
                        depth = 0,
                        isPinned = false,
                        isInheritedPin = false,
                        activeGuidelineDepths = emptySet(),
                        isLastSibling = true,
                    ),
                ) +
                    (1..12).map { i ->
                        TreeItemRow.DocRefRow(
                            id = "doc-$i",
                            rootId = "root-1",
                            parentId = null,
                            name = "Document $i",
                            docId = "doc-$i",
                            docTypeId = DocTypeIds.MARKDOWN,
                            depth = 1,
                            isPinned = false,
                            isInheritedPin = false,
                            activeGuidelineDepths = emptySet(),
                            isLastSibling = i == 12,
                        )
                    }
            val selectedNodeIdState = mutableStateOf<String?>(null)

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(
                            state =
                                TreeNavigatorScreen.State(
                                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Personal")),
                                    linearizedItems = items,
                                    selectedNodeId = selectedNodeIdState.value,
                                    selectedNodeIds = selectedNodeIdState.value?.let { setOf(it) } ?: emptySet(),
                                    eventSink = events::invoke,
                                ),
                            modifier = Modifier.height(400.dp),
                        )
                    }
                }
            }

            waitForIdle()
            val initialRootTop = onNodeWithTag("tree_row_root-1").fetchSemanticsNode().positionInRoot.y

            // Select an item that is already fully visible inside the 400dp viewport (44dp rows + 44dp header)
            selectedNodeIdState.value = "doc-3"
            waitForIdle()

            val afterRootTop = onNodeWithTag("tree_row_root-1").fetchSemanticsNode().positionInRoot.y
            assertEquals(initialRootTop, afterRootTop)
            onNodeWithTag("tree_row_doc-3").assertIsDisplayed()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("scrolls when selected item is outside the viewport") {
            val events = TestEventSink<TreeNavigatorScreen.Event>()
            val items =
                listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "Personal",
                        isShared = false,
                        isExpanded = true,
                        depth = 0,
                        isPinned = false,
                        isInheritedPin = false,
                        activeGuidelineDepths = emptySet(),
                        isLastSibling = true,
                    ),
                ) +
                    (1..20).map { i ->
                        TreeItemRow.DocRefRow(
                            id = "doc-$i",
                            rootId = "root-1",
                            parentId = null,
                            name = "Document $i",
                            docId = "doc-$i",
                            docTypeId = DocTypeIds.MARKDOWN,
                            depth = 1,
                            isPinned = false,
                            isInheritedPin = false,
                            activeGuidelineDepths = emptySet(),
                            isLastSibling = i == 20,
                        )
                    }
            val selectedNodeIdState = mutableStateOf<String?>(null)

            setContent {
                CompositionLocalProvider(
                    LocalLavaUiCapabilities provides
                        LavaUiCapabilities(
                            widthClass = LavaWidthClass.Compact,
                            isTouchPlatform = true,
                        ),
                ) {
                    LavaTheme {
                        TreeNavigatorUi(
                            state =
                                TreeNavigatorScreen.State(
                                    roots = listOf(RootItemState(rootId = RootId("root-1"), name = "Personal")),
                                    linearizedItems = items,
                                    selectedNodeId = selectedNodeIdState.value,
                                    selectedNodeIds = selectedNodeIdState.value?.let { setOf(it) } ?: emptySet(),
                                    eventSink = events::invoke,
                                ),
                            modifier = Modifier.height(300.dp),
                        )
                    }
                }
            }

            waitForIdle()
            selectedNodeIdState.value = "doc-18"
            waitForIdle()

            onNodeWithTag("tree_row_doc-18").assertIsDisplayed()
        }
    }
}
