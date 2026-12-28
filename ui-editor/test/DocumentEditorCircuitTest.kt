package io.github.ptitjes.lava.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import io.github.ptitjes.lava.core.document.DocumentStore
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.markdown.insertMarkdown
import io.github.ptitjes.lava.core.format.mdld.insertMdLd
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.LavaPresenceService
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.core.sync.PresenceState
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.MdLdRichText
import io.github.ptitjes.lava.core.text.MdRichText
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextEditor
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.core.tree.TreeStore
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.CopyCanonicalUrl
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.CopyPathAlias
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.InsertText
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.NavigateToFragment
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.Redo
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.SetEditorMode
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.ToggleIncognito
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.Undo
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.UpdateActiveHeading
import io.github.ptitjes.lava.ui.contracts.DocumentEditorScreen.Event.UpdateScrollPosition
import io.github.ptitjes.lava.ui.contracts.DocumentScrollPositionRegistry
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.DocumentStageRegistry
import io.github.ptitjes.lava.ui.contracts.EditorScrollPosition
import io.github.ptitjes.lava.ui.contracts.StageEditorController
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

val DocumentEditorCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {

    testSuite("Multi-type AnyDocumentSession and DocumentEditorPresenter stage dispatch") {

        test("dispatches Text, MdRichText, and MdLdRichText by DocTypeId and feeds FTS5 + QuadStore projections directly from rope.") {
            val ws = createTestCoreGraph(peerId = "peer-a")
            try {
                val root = ws.treeStore.createRoot("WorkspaceRoot", rootId = RootId("root-1"))
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-text"),
                    name = "Plain.txt",
                    docTypeId = DocTypeIds.Text,
                )
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-md"),
                    name = "Notes.md",
                    docTypeId = DocTypeIds.Markdown,
                )
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("doc-mdld"),
                    name = "Graph.mdld",
                    docTypeId = DocTypeIds.MarkdownLd,
                )

                val hText = ws.documentStore.acquireLease(DocId("doc-text"), DocTypeIds.Text)
                val hMd = ws.documentStore.acquireLease(DocId("doc-md"), DocTypeIds.Markdown)
                val hMdLd = ws.documentStore.acquireLease(DocId("doc-mdld"), DocTypeIds.MarkdownLd)
                try {
                    assertTrue(hText.document is Text)
                    assertEquals(DocTypeIds.Markdown, hMd.docTypeId)
                    assertEquals(DocTypeIds.MarkdownLd, hMdLd.docTypeId)

                    // Edit Stage 3 MD-LD document directly via MdLdRichText.edit with insertMdLd
                    @Suppress("UNCHECKED_CAST")
                    val mdldDoc = hMdLd.document as MdLdRichText
                    mdldDoc.edit(coalesce = false) {
                        insertMdLd(
                            0,
                            "[ex] <http://example.org/>\n\n# Lava {=ex:lava .ex:Project}\n\nBuilt by [Alice] {+ex:alice ?ex:author}.",
                        )
                    }
                    ws.projectionPipeline.flush()

                    // Verify FTS5 indexes clean plain text and QuadStore indexes extracted quads
                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        ws.searchQueryService.search("Alice").any { it.docId.value == "doc-mdld" }
                    }
                    val searchHits = ws.searchQueryService.search("Alice")
                    assertTrue(searchHits.any { it.docId.value == "doc-mdld" })

                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        ws.projectionPipeline.quadsForDocument(DocId("doc-mdld")).isNotEmpty()
                    }
                    val quads = ws.projectionPipeline.quadsForDocument(DocId("doc-mdld"))
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.obj == "http://example.org/Project" })
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.predicate == "http://example.org/author" && it.obj == "http://example.org/alice" })

                    // Verify DocumentEditorPresenter instantiates the matching StageEditorController
                    val textScreen = DocumentEditorScreen(RootId("root-1"), DocId("doc-text"))
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, textScreen, FakeNavigator(textScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.TextStage) {
                            s = awaitItem()
                        }
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdScreen = DocumentEditorScreen(RootId("root-1"), DocId("doc-md"))
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, mdScreen, FakeNavigator(mdScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.MarkdownStage) {
                            s = awaitItem()
                        }
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdldScreen = DocumentEditorScreen(RootId("root-1"), DocId("doc-mdld"))
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, mdldScreen, FakeNavigator(mdldScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.MdLdStage) {
                            s = awaitItem()
                        }
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    hText.release()
                    hMd.release()
                    hMdLd.release()
                }
            } finally {
                ws.close()
            }
        }

        test("emits initial loaded state and processes edit intents with undo/redo.") {
            val ws = createTestCoreGraph(peerId = "peer-a")
            try {
                val root = ws.treeStore.createRoot("TestRoot", rootId = RootId("root-1"))
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = DocId("test-doc.md"),
                    name = "test-doc.md",
                    docTypeId = DocTypeIds.Markdown,
                )
                ws.documentStore.insertText(DocId("test-doc.md"), 0, "Hello World", root.rootId)

                val screen = DocumentEditorScreen(RootId("root-1"), DocId("test-doc.md"))
                val presenter = DocumentEditorPresenter(
                    documentStore = ws.documentStore,
                    presenceService = ws.presenceService,
                    treeStore = ws.treeStore,
                    screen = screen,
                    navigator = FakeNavigator(screen),
                )

                presenter.test {
                    var state = awaitItem()
                    while (!state.isLoaded || state.stageController.baseController.rope.value.text() != "Hello World") {
                        state = awaitItem()
                    }
                    assertEquals("Hello World", state.stageController.baseController.rope.value.text())

                    // Insert text
                    state.eventSink(InsertText(offset = 5, text = " Collaborative"))
                    while (state.stageController.baseController.rope.value.text() != "Hello Collaborative World") {
                        state = awaitItem()
                    }
                    assertEquals("Hello Collaborative World", state.stageController.baseController.rope.value.text())

                    // Delete text
                    state.eventSink(DeleteText(offset = 5, length = 14))
                    while (state.stageController.baseController.rope.value.text() != "Hello World") {
                        state = awaitItem()
                    }

                    // Undo & Redo
                    state.eventSink(Undo)
                    while (state.stageController.baseController.rope.value.text() != "Hello Collaborative World") {
                        state = awaitItem()
                    }

                    state.eventSink(Redo)
                    while (state.stageController.baseController.rope.value.text() != "Hello World") {
                        state = awaitItem()
                    }

                    // Toggle EditorMode
                    state.eventSink(SetEditorMode(EditorMode.View))
                    while (state.mode != EditorMode.View) {
                        state = awaitItem()
                    }
                    assertEquals(EditorMode.View, state.mode)

                    // Rename Document
                    state.eventSink(RenameDocument("Renamed Document.md"))
                    while (state.title != "Renamed Document.md") {
                        state = awaitItem()
                    }
                    assertEquals("Renamed Document.md", state.title)

                    state.stageController.baseController.close()
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                ws.close()
            }
        }

        test("propagates remote DocumentReplicator edits and late-connected PresenceChannel carets to mounted DocumentEditorPresenter.") {
            val wsA = createTestCoreGraph(peerId = "peer-editor-a")
            val wsB = createTestCoreGraph(peerId = "peer-editor-b")
            try {
                val rootA = wsA.treeStore.createRoot("SharedRoot", rootId = RootId("root-shared"))
                wsA.treeStore.createDocRef(
                    rootId = rootA.rootId,
                    docId = DocId("doc-live"),
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.Text,
                )
                wsA.documentStore.setDocTypeId(DocId("doc-live"), DocTypeIds.Text)

                wsB.treeStore.createRoot("SharedRoot", rootId = RootId("root-shared"))
                wsB.treeStore.createDocRef(
                    rootId = RootId("root-shared"),
                    docId = DocId("doc-live"),
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.Text,
                )
                wsB.documentStore.setDocTypeId(DocId("doc-live"), DocTypeIds.Text)
                val handleB = wsB.documentStore.acquireLease(DocId("doc-live"), DocTypeIds.Text)

                val screen = DocumentEditorScreen(rootId = RootId("root-shared"), docId = DocId("doc-live"))
                val presenter = DocumentEditorPresenter(
                    documentStore = wsA.documentStore,
                    presenceService = wsA.presenceService,
                    treeStore = wsA.treeStore,
                    screen = screen,
                    navigator = FakeNavigator(screen),
                )

                presenter.test {
                    var state = awaitItem()
                    while (!state.isLoaded || state.title != "LiveDoc.md") {
                        state = awaitItem()
                    }
                    assertEquals("LiveDoc.md", state.title)
                    assertEquals("", state.stageController.baseController.rope.value.text())

                    try {
                        @Suppress("UNCHECKED_CAST")
                        (handleB.document as Document<*, TextRope<Unit>, TextEditor<Unit>>).edit(coalesce = false) {
                            insert(0, "Synced over CRDT!")
                        }
                        wsB.documentStore.saveDocument(DocId("doc-live"))
                        wsB.presenceService.updateLocalCaret(DocId("doc-live"), 7)

                        wsA.documentStore.mergeRemoteDocumentState(
                            DocId("doc-live"),
                            io.github.ptitjes.lava.core.text.TextCrdt.encode((handleB.document as Text).currentState),
                        )
                        wsA.presenceService.updateRemotePresence(
                            DocId("doc-live"),
                            io.github.ptitjes.lava.core.sync.PeerPresence(
                                peerId = ReplicaId("peer-editor-b"),
                                cursor = io.github.ptitjes.lava.core.sync.CursorPosition(7),
                                updatedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                            ),
                        )

                        while (state.stageController.baseController.rope.value.text() != "Synced over CRDT!" || state.remoteCarets.none { it.peerId == ReplicaId("peer-editor-b") && it.offset == 7 }) {
                            state = awaitItem()
                        }
                        assertEquals("Synced over CRDT!", state.stageController.baseController.rope.value.text())
                        assertEquals(1, state.remoteCarets.size)
                        assertEquals(ReplicaId("peer-editor-b"), state.remoteCarets.first().peerId)
                        assertEquals(7, state.remoteCarets.first().offset)
                    } finally {
                        handleB.release()
                    }

                    state.stageController.baseController.close()
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                wsB.close()
                wsA.close()
            }
        }
    }

    testSuite("DocumentEditorUi Compose UI rendering across Stage 1, Stage 2, and Stage 3") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders Stage 1, Stage 2, and Stage 3 views and collaborator roster controls.") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val bob = CollaboratorRosterItem(
                peerId = ReplicaId("peer-bob"),
                displayName = "Bob",
                colorSlot = 2,
                pingLatencyMs = 28L,
                isFollowed = false,
            )
            val mdDoc = MdRichText("peer-a").apply {
                edit(coalesce = false) { insert(0, "Collab text") }
            }
            val mdCtrl = MdEditorController(document = mdDoc)
            val state = DocumentEditorScreen.State(
                docId = DocId("doc-1.md"),
                rootId = RootId("root-1"),
                docTypeId = DocTypeIds.Markdown,
                title = "doc-1.md",
                stageAdapter = MarkdownDocumentStageAdapter(),
                stageController = StageEditorController.MarkdownStage(mdCtrl),
                collaborators = listOf(bob),
                isRosterPopoverOpen = true,
                isLoaded = true,
                eventSink = events::invoke,
            )

            
            try {
                setContent {
                    LavaTheme {
                        DocumentEditorUi(state = state)
                    }
                }

                waitForIdle()
                onNodeWithText("Collab text").assertExists()
                onNodeWithText("Active Collaborators (1)").assertExists()
                onNodeWithText("Bob").assertExists()

                onNodeWithText("Follow").performClick()
                events.assertEvent(FollowCollaborator(ReplicaId("peer-bob")))

                onNodeWithText("Jump").performClick()
                events.assertEvents(
                    FollowCollaborator(ReplicaId("peer-bob")),
                    JumpToCollaborator(ReplicaId("peer-bob")),
                )

            } finally {
                mdCtrl.close()
            }
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders verified acting-for badge for delegated agents on PresenceOverlay carets and CollaboratorHeaderRoster.") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val now = 10_000L
            val agentCaret = PresenceCaret(
                peerId = ReplicaId("peer-agent"),
                displayName = "EditBot",
                offset = 0,
                colorIndex = 1,
                lastActiveTimestamp = now,
                personaId = "persona:agent-edit",
                actingForPersonaId = "persona:alice",
                actingForDisplayName = "Alice",
            )
            val humanCaret = PresenceCaret(
                peerId = ReplicaId("peer-bob"),
                displayName = "Bob",
                offset = 4,
                colorIndex = 2,
                lastActiveTimestamp = now,
                personaId = "persona:bob",
            )
            val agentRosterItem = CollaboratorRosterItem(
                peerId = ReplicaId("peer-agent"),
                displayName = "EditBot",
                colorSlot = 1,
                pingLatencyMs = 12L,
                personaId = "persona:agent-edit",
                actingForPersonaId = "persona:alice",
                actingForDisplayName = "Alice",
            )
            val humanRosterItem = CollaboratorRosterItem(
                peerId = ReplicaId("peer-bob"),
                displayName = "Bob",
                colorSlot = 2,
                pingLatencyMs = 24L,
                personaId = "persona:bob",
            )

            setContent {
                LavaTheme {
                    androidx.compose.foundation.layout.Column {
                        CollaboratorHeaderRoster(
                            collaborators = listOf(agentRosterItem, humanRosterItem),
                            isPopoverOpen = true,
                            eventSink = events::invoke,
                        )
                        PresenceOverlay(
                            carets = listOf(agentCaret, humanCaret),
                            caretPositions = mapOf(
                                agentCaret.peerId to androidx.compose.ui.geometry.Offset(40f, 40f),
                                humanCaret.peerId to androidx.compose.ui.geometry.Offset(120f, 40f),
                            ),
                            currentTimeProvider = { now },
                        )
                    }
                }
            }

            waitForIdle()
            onAllNodes(androidx.compose.ui.test.hasText("EditBot")).fetchSemanticsNodes().let { nodes ->
                assertTrue(nodes.size >= 2, "Expected EditBot in both roster and presence caret")
            }
            onAllNodes(androidx.compose.ui.test.hasText("acting for Alice")).fetchSemanticsNodes().let { nodes ->
                assertTrue(nodes.size >= 2, "Expected 'acting for Alice' badge in both roster and presence caret")
            }
            onAllNodes(androidx.compose.ui.test.hasText("Bob")).fetchSemanticsNodes().let { nodes ->
                assertTrue(nodes.size >= 2, "Expected Bob in both roster and presence caret")
            }
        }
    }

    testSuite("CollaboratorPresenceStateProducer output, density filtering, and follow tracking") {
        test("computes collaborator roster and scrollbar markers over Rope blocks and supports density filtering and incognito toggling") {
            val peerId = ReplicaId("peer-local")
            val docId = DocId("doc-test-collab")
            val presenceFlow = MutableStateFlow(
                PresenceState(
                    docId = docId,
                    localPeerId = peerId,
                    remoteCarets = emptyList(),
                )
            )
            val densityFlow = MutableStateFlow(PresenceDensity.FullAwareness)
            val incognitoFlow = MutableStateFlow(false)
            val presenceService = mock<PresenceService> {
                every { localPeerId } returns peerId
                every { observePresenceState(docId) } returns presenceFlow
                every { presenceDensity } returns densityFlow
                every { isIncognito } returns incognitoFlow
                every { setPresenceDensity(any()) } calls { (density: PresenceDensity) ->
                    densityFlow.value = density
                }
                every { setIncognito(any()) } calls { (enabled: Boolean) ->
                    incognitoFlow.value = enabled
                }
                everySuspend { updateLocalCaret(any(), any(), any(), any(), any(), any(), any()) } returns Unit
                everySuspend { removePeerPresence(any(), any()) } returns Unit
            }
            val producer = RealCollaboratorPresenceStateProducer(presenceService)
            val textDoc = Text("peer-local").apply {
                edit(coalesce = false) {
                    insert(0, "First Line Heading\nSecond Line Body\nThird Line Footnote\n")
                }
            }

            var lastRevealedBlockId: BlockId? = null
            val testPresenter = object : Presenter<CollaboratorPresenceStateProducer.State> {
                @Composable
                override fun present(): CollaboratorPresenceStateProducer.State {
                    return producer.produce(
                        docId = docId,
                        rope = textDoc.currentView,
                        onRevealBlock = { lastRevealedBlockId = it },
                    )
                }
            }

            testPresenter.test {
                var state = awaitItem()
                assertTrue(state.collaborators.isEmpty())
                assertTrue(state.scrollbarMarkers.isEmpty())
                assertEquals(PresenceDensity.FullAwareness, state.presenceDensity)
                assertEquals(false, state.isIncognito)

                // Emit remote presence at offset 22 (inside second block)
                presenceFlow.value = PresenceState(
                    docId = docId,
                    localPeerId = peerId,
                    remoteCarets = listOf(
                        PresenceCaret(
                            peerId = ReplicaId("peer-carol"),
                            displayName = "Carol",
                            offset = 22,
                            lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                        )
                    ),
                )

                while (state.collaborators.isEmpty()) {
                    state = awaitItem()
                }
                assertEquals(1, state.collaborators.size)
                val carol = state.collaborators.first()
                assertEquals(ReplicaId("peer-carol"), carol.peerId)
                assertEquals(22, carol.cursorOffset)
                assertNotNull(carol.activeBlockId)
                assertEquals(PresenceLifecycleState.Active, carol.lifecycleState)

                assertEquals(1, state.scrollbarMarkers.size)
                val marker = state.scrollbarMarkers.first()
                assertEquals(ReplicaId("peer-carol"), marker.peerId)
                assertTrue(marker.normalizedPosition > 0f)

                // Test PresenceDensity.DistractionFree filtering
                state.onSetPresenceDensity(PresenceDensity.DistractionFree)
                while (state.presenceDensity != PresenceDensity.DistractionFree) {
                    state = awaitItem()
                }
                assertEquals(PresenceDensity.DistractionFree, state.presenceDensity)
                assertTrue(state.scrollbarMarkers.isEmpty())

                // Restore to SubtleGutter
                state.onSetPresenceDensity(PresenceDensity.SubtleGutter)
                while (state.presenceDensity != PresenceDensity.SubtleGutter) {
                    state = awaitItem()
                }
                assertEquals(1, state.scrollbarMarkers.size)

                // Toggle Incognito mode
                state.onToggleIncognito(true)
                while (!state.isIncognito) {
                    state = awaitItem()
                }
                assertTrue(state.isIncognito)

                state.onToggleIncognito(false)
                while (state.isIncognito) {
                    state = awaitItem()
                }
                assertEquals(false, state.isIncognito)

                // Follow mode leader scroll tracking
                state.onFollowCollaborator(ReplicaId("peer-carol"))
                while (state.followingPeerId != ReplicaId("peer-carol")) {
                    state = awaitItem()
                }
                assertEquals(ReplicaId("peer-carol"), state.followingPeerId)

                // Move Carol's cursor to third block (offset 40)
                presenceFlow.value = PresenceState(
                    docId = docId,
                    localPeerId = peerId,
                    remoteCarets = listOf(
                        PresenceCaret(
                            peerId = ReplicaId("peer-carol"),
                            displayName = "Carol",
                            offset = 40,
                            lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                        )
                    ),
                )

                while (lastRevealedBlockId == null) {
                    state = awaitItem()
                }
                assertNotNull(lastRevealedBlockId)

                // Disengage follow mode on local interaction
                state.onDisengageFollow()
                while (state.followingPeerId != null) {
                    state = awaitItem()
                }
                assertNull(state.followingPeerId)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("propagates actingForPersonaId and actingForDisplayName into CollaboratorRosterItem") {
            val peerId = ReplicaId("peer-local")
            val docId = DocId("doc-agent-prop")
            val presenceFlow = MutableStateFlow(
                PresenceState(
                    docId = docId,
                    localPeerId = peerId,
                    remoteCarets = listOf(
                        PresenceCaret(
                            peerId = ReplicaId("peer-agent"),
                            displayName = "EditBot",
                            offset = 5,
                            lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                            personaId = "persona:agent-edit",
                            actingForPersonaId = "persona:alice",
                            actingForDisplayName = "Alice",
                        ),
                    ),
                ),
            )
            val presenceService = mock<PresenceService> {
                every { localPeerId } returns peerId
                every { observePresenceState(docId) } returns presenceFlow
                every { presenceDensity } returns MutableStateFlow(PresenceDensity.FullAwareness)
                every { isIncognito } returns MutableStateFlow(false)
            }
            val producer = RealCollaboratorPresenceStateProducer(presenceService)
            val testPresenter = object : Presenter<CollaboratorPresenceStateProducer.State> {
                @Composable
                override fun present(): CollaboratorPresenceStateProducer.State =
                    producer.produce(docId = docId)
            }

            testPresenter.test {
                var state = awaitItem()
                while (state.collaborators.isEmpty()) {
                    state = awaitItem()
                }
                val item = state.collaborators.single()
                assertEquals("EditBot", item.displayName)
                assertEquals("persona:agent-edit", item.personaId)
                assertEquals("persona:alice", item.actingForPersonaId)
                assertEquals("Alice", item.actingForDisplayName)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("DocumentEditorPresenter rich-text and plain-text editing, Table of Contents, and fragment navigation") {
        test("edits plain-text and rich-text with undo/redo, updates TOC, resolves initial fragments and generates URLs") {
            val peerId = ReplicaId("peer-editor")
            val rootId = RootId("root-docs")
            val plainDocId = DocId("plain.txt")
            val mdDocId = DocId("spec.md")

            val plainDoc = Text(peerId.value).apply {
                edit(coalesce = false) { insert(0, "Initial plain text") }
            }
            val mdDoc = MdRichText(peerId.value).apply {
                edit(coalesce = false) {
                    insertMarkdown(0, "# Introduction\nWelcome text.\n\n## Architecture\nSystem design details.\n")
                }
            }

            val plainDocState = MutableStateFlow(
                DocumentState(
                    docId = plainDocId,
                    rootId = rootId,
                    docTypeId = DocTypeIds.Text,
                    title = "plain.txt",
                    text = plainDoc.currentView.text(),
                    canUndo = plainDoc.canUndo(),
                    canRedo = plainDoc.canRedo(),
                    isLoaded = true,
                )
            )
            val mdDocState = MutableStateFlow(
                DocumentState(
                    docId = mdDocId,
                    rootId = rootId,
                    docTypeId = DocTypeIds.Markdown,
                    title = "spec.md",
                    text = mdDoc.currentView.text(),
                    canUndo = mdDoc.canUndo(),
                    canRedo = mdDoc.canRedo(),
                    isLoaded = true,
                )
            )

            val treeNodes = MutableStateFlow(
                listOf<TreeNodeItemState>(
                    TreeNodeItemState.DocRef(
                        nodeId = "node-plain",
                        rootId = rootId,
                        parentId = null,
                        name = "plain.txt",
                        sortOrder = 0.0,
                        docId = plainDocId,
                        docTypeId = DocTypeIds.Text,
                    ),
                    TreeNodeItemState.DocRef(
                        nodeId = "node-md",
                        rootId = rootId,
                        parentId = null,
                        name = "spec.md",
                        sortOrder = 1.0,
                        docId = mdDocId,
                        docTypeId = DocTypeIds.Markdown,
                    ),
                )
            )

            val treeStore = mock<TreeStore> {
                every { observeTree(rootId) } returns treeNodes
            }

            val plainPresenceFlow = MutableStateFlow(PresenceState(plainDocId, peerId, emptyList()))
            val mdPresenceFlow = MutableStateFlow(PresenceState(mdDocId, peerId, emptyList()))
            val densityFlow = MutableStateFlow(PresenceDensity.FullAwareness)
            val incognitoFlow = MutableStateFlow(false)
            val presenceService = mock<PresenceService> {
                every { localPeerId } returns peerId
                every { observePresenceState(plainDocId) } returns plainPresenceFlow
                every { observePresenceState(mdDocId) } returns mdPresenceFlow
                every { presenceDensity } returns densityFlow
                every { isIncognito } returns incognitoFlow
                every { setPresenceDensity(any()) } calls { (density: PresenceDensity) ->
                    densityFlow.value = density
                }
                every { setIncognito(any()) } calls { (enabled: Boolean) ->
                    incognitoFlow.value = enabled
                }
                everySuspend { updateLocalCaret(any(), any(), any(), any(), any(), any(), any()) } returns Unit
                everySuspend { removePeerPresence(any(), any()) } returns Unit
            }

            val documentStore = mock<DocumentStore> {
                every { peekDocument(plainDocId) } returns plainDoc
                every { peekDocument(mdDocId) } returns mdDoc
                every { peekDocTypeId(plainDocId) } returns DocTypeIds.Text
                every { peekDocTypeId(mdDocId) } returns DocTypeIds.Markdown
                every { observeDocument(plainDocId, any()) } returns plainDocState
                every { observeDocument(mdDocId, any()) } returns mdDocState
                everySuspend { insertText(any(), any(), any(), any()) } calls { (id: DocId, offset: Int, text: String, _: RootId?) ->
                    val doc = if (id == plainDocId) plainDoc else mdDoc
                    val stateFlow = if (id == plainDocId) plainDocState else mdDocState
                    doc.edit(coalesce = false) { insert(offset, text) }
                    stateFlow.value = stateFlow.value.copy(
                        text = doc.currentView.text(),
                        canUndo = doc.canUndo(),
                        canRedo = doc.canRedo(),
                    )
                }
                everySuspend { deleteText(any(), any(), any(), any()) } calls { (id: DocId, offset: Int, length: Int, _: RootId?) ->
                    val doc = if (id == plainDocId) plainDoc else mdDoc
                    val stateFlow = if (id == plainDocId) plainDocState else mdDocState
                    doc.edit(coalesce = false) { delete(offset until offset + length) }
                    stateFlow.value = stateFlow.value.copy(
                        text = doc.currentView.text(),
                        canUndo = doc.canUndo(),
                        canRedo = doc.canRedo(),
                    )
                }
                everySuspend { undo(any()) } calls { (id: DocId) ->
                    val doc = if (id == plainDocId) plainDoc else mdDoc
                    val stateFlow = if (id == plainDocId) plainDocState else mdDocState
                    doc.undo()
                    stateFlow.value = stateFlow.value.copy(
                        text = doc.currentView.text(),
                        canUndo = doc.canUndo(),
                        canRedo = doc.canRedo(),
                    )
                    true
                }
                everySuspend { redo(any()) } calls { (id: DocId) ->
                    val doc = if (id == plainDocId) plainDoc else mdDoc
                    val stateFlow = if (id == plainDocId) plainDocState else mdDocState
                    doc.redo()
                    stateFlow.value = stateFlow.value.copy(
                        text = doc.currentView.text(),
                        canUndo = doc.canUndo(),
                        canRedo = doc.canRedo(),
                    )
                    true
                }
            }

            // 1. Plain-text document: verify editing and empty TOC without dummy flow allocations
            val plainScreen = DocumentEditorScreen(rootId, plainDocId)
            val plainPresenter = DocumentEditorPresenter(
                documentStore = documentStore,
                presenceService = presenceService,
                treeStore = treeStore,
                screen = plainScreen,
                navigator = FakeNavigator(plainScreen),
            )

            plainPresenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.stageController.baseController.rope.value.text() != "Initial plain text") {
                    state = awaitItem()
                }
                assertTrue(state.stageController is StageEditorController.TextStage)
                assertTrue(state.toc.isEmpty())
                assertTrue(state.tocTree.isEmpty())
                assertNull(state.activeTocEntry)

                // Edit Plain Text
                state.eventSink(InsertText(0, "Prefixed: "))
                while (state.stageController.baseController.rope.value.text() != "Prefixed: Initial plain text") {
                    state = awaitItem()
                }

                state.eventSink(DeleteText(0, 10))
                while (state.stageController.baseController.rope.value.text() != "Initial plain text") {
                    state = awaitItem()
                }

                state.eventSink(Undo)
                while (state.stageController.baseController.rope.value.text() != "Prefixed: Initial plain text") {
                    state = awaitItem()
                }

                state.eventSink(Redo)
                while (state.stageController.baseController.rope.value.text() != "Initial plain text") {
                    state = awaitItem()
                }

                state.stageController.baseController.close()
                cancelAndIgnoreRemainingEvents()
            }

            // 2. Rich-text Markdown document: verify TOC observation, fragment navigation, URL generation, and presence density/follow mode
            val mdScreen = DocumentEditorScreen(
                rootId = rootId,
                docId = mdDocId,
                initialFragment = "#introduction",
            )
            val mdPresenter = DocumentEditorPresenter(
                documentStore = documentStore,
                presenceService = presenceService,
                treeStore = treeStore,
                screen = mdScreen,
                navigator = FakeNavigator(mdScreen),
            )

            mdPresenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.toc.size < 2) {
                    state = awaitItem()
                }
                assertTrue(state.stageController is StageEditorController.MarkdownStage)
                assertEquals(2, state.toc.size)
                assertEquals("introduction", state.toc[0].slug)
                assertEquals("architecture", state.toc[1].slug)
                assertTrue(state.tocTree.isNotEmpty())
                assertEquals("#introduction", state.activeFragment)

                // Navigate to fragment
                state.eventSink(NavigateToFragment("#architecture"))
                while (state.activeFragment != "#architecture") {
                    state = awaitItem()
                }
                assertEquals("#architecture", state.activeFragment)

                // Copy canonical URL
                state.eventSink(CopyCanonicalUrl("#architecture"))
                while (state.lastCopiedUrl != "lava:doc:spec.md#architecture") {
                    state = awaitItem()
                }
                assertEquals("lava:doc:spec.md#architecture", state.lastCopiedUrl)

                // Copy path alias
                state.eventSink(CopyPathAlias("#architecture"))
                while (state.lastCopiedUrl != "lava:root-docs/spec.md#architecture") {
                    state = awaitItem()
                }
                assertEquals("lava:root-docs/spec.md#architecture", state.lastCopiedUrl)

                // Update active heading
                state.eventSink(UpdateActiveHeading("Custom Section Heading"))
                while (state.activeHeading != "Custom Section Heading") {
                    state = awaitItem()
                }
                assertEquals("Custom Section Heading", state.activeHeading)

                // Remote collaborator presence & follow mode in presenter
                mdPresenceFlow.value = PresenceState(
                    docId = mdDocId,
                    localPeerId = peerId,
                    remoteCarets = listOf(
                        PresenceCaret(
                            peerId = ReplicaId("peer-dave"),
                            displayName = "Dave",
                            offset = 20,
                            lastActiveTimestamp = Clock.System.now().toEpochMilliseconds(),
                        )
                    ),
                )

                while (state.collaborators.none { it.peerId == ReplicaId("peer-dave") }) {
                    state = awaitItem()
                }
                assertEquals(1, state.collaborators.size)
                assertEquals(ReplicaId("peer-dave"), state.collaborators.first().peerId)
                assertEquals(1, state.scrollbarMarkers.size)

                // Engage Follow Mode
                state.eventSink(FollowCollaborator(ReplicaId("peer-dave")))
                while (state.followingPeerId != ReplicaId("peer-dave")) {
                    state = awaitItem()
                }
                assertEquals(ReplicaId("peer-dave"), state.followingPeerId)

                // Disengage Follow Mode on local edit
                state.eventSink(InsertText(0, "Edit: "))
                while (state.followingPeerId != null) {
                    state = awaitItem()
                }
                assertNull(state.followingPeerId)

                // Density mode change suppresses markers
                state.eventSink(SetPresenceDensity(PresenceDensity.DistractionFree))
                while (state.presenceDensity != PresenceDensity.DistractionFree) {
                    state = awaitItem()
                }
                assertTrue(state.scrollbarMarkers.isEmpty())

                // Toggle Incognito
                state.eventSink(ToggleIncognito(true))
                while (!state.isIncognito) {
                    state = awaitItem()
                }
                assertTrue(state.isIncognito)

                state.stageController.baseController.close()
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Remote cursor anchoring across local insertions") {
        test("broadcasts CaretAnchors so remote carets after an insertion shift forward instead of moving before.") {
            val peerId = ReplicaId("peer-local")
            val docId = DocId("doc-caret-anchor")
            val presenceFlow = MutableStateFlow(PresenceState(docId, peerId, emptyList()))

            data class CapturedUpdate(
                val offset: Int,
                val anchor: CaretAnchor?,
                val selStart: Int?,
                val selEnd: Int?,
                val selStartAnchor: CaretAnchor?,
                val selEndAnchor: CaretAnchor?,
            )
            val captured = mutableListOf<CapturedUpdate>()
            val densityFlow = MutableStateFlow(PresenceDensity.FullAwareness)
            val incognitoFlow = MutableStateFlow(false)
            val presenceService = mock<PresenceService> {
                every { localPeerId } returns peerId
                every { observePresenceState(docId) } returns presenceFlow
                every { presenceDensity } returns densityFlow
                every { isIncognito } returns incognitoFlow
                every { setPresenceDensity(any()) } calls { (density: PresenceDensity) ->
                    densityFlow.value = density
                }
                every { setIncognito(any()) } calls { (enabled: Boolean) ->
                    incognitoFlow.value = enabled
                }
                everySuspend { updateLocalCaret(any(), any(), any(), any(), any(), any(), any()) } calls { args ->
                    captured.add(
                        CapturedUpdate(
                            offset = args.arg<Int>(1),
                            anchor = args.arg<CaretAnchor?>(2),
                            selStart = args.arg<Int?>(3),
                            selEnd = args.arg<Int?>(4),
                            selStartAnchor = args.arg<CaretAnchor?>(5),
                            selEndAnchor = args.arg<CaretAnchor?>(6),
                        )
                    )
                }
                everySuspend { removePeerPresence(any(), any()) } returns Unit
            }

            val producer = RealCollaboratorPresenceStateProducer(presenceService)
            val textDoc = Text("peer-local").apply {
                edit(coalesce = false) { insert(0, "Hello world") }
            }
            val controller = TextEditorController(document = textDoc)

            val testPresenter = object : Presenter<CollaboratorPresenceStateProducer.State> {
                @Composable
                override fun present(): CollaboratorPresenceStateProducer.State {
                    return producer.produce(
                        docId = docId,
                        rope = controller.rope.value,
                        getCurrentSelection = { controller.selection.value },
                    )
                }
            }

            try {
                testPresenter.test {
                    val state = awaitItem()
                    controller.onSelectionBroadcast =
                        { offset, start, end, anchor, startAnchor, endAnchor ->
                            state.broadcastCaret(offset, start, end, anchor, startAnchor, endAnchor)
                        }

                    // Place remote caret at index 8 (after "Hello wo")
                    controller.setCollapsedCaret(8)
                    val collapsedUpdate = captured.lastOrNull()
                    assertNotNull(collapsedUpdate)
                    assertEquals(8, collapsedUpdate.offset)
                    assertNotNull(collapsedUpdate.anchor)

                    val remoteCaret = PresenceCaret(
                        peerId = ReplicaId("peer-other"),
                        displayName = "Other",
                        offset = collapsedUpdate.offset,
                        caretAnchor = collapsedUpdate.anchor,
                    )

                    // Type a letter before the remote caret
                    controller.setCollapsedCaret(0)
                    controller.typeText("X")
                    assertEquals("XHello world", controller.rope.value.text())
                    assertEquals(9, remoteCaret.resolveOffset(controller.rope.value))

                    // Reverse selection preserves start/end anchor ordering
                    controller.setSelection(anchorIndex = 9, focusIndex = 3)
                    val reverseUpdate = captured.lastOrNull()
                    assertNotNull(reverseUpdate)
                    assertEquals(3, reverseUpdate.selStart)
                    assertEquals(9, reverseUpdate.selEnd)
                    assertEquals(controller.selection.value.focus.anchor, reverseUpdate.selStartAnchor)
                    assertEquals(controller.selection.value.anchor.anchor, reverseUpdate.selEndAnchor)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                controller.close()
            }
        }

        test("shares presence density and incognito state across independent producers and re-broadcasts selection on resume") {
            val docId = DocId("doc-shared-prefs")
            val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-local"))
            val textDoc = Text("peer-local").apply {
                edit(coalesce = false) { insert(0, "Hello world") }
            }
            val controller = TextEditorController(document = textDoc)
            controller.setCollapsedCaret(5)

            val workbenchProducer = RealCollaboratorPresenceStateProducer(presenceService)
            val editorProducer = RealCollaboratorPresenceStateProducer(presenceService)

            data class DualPresenceState(
                val workbench: CollaboratorPresenceStateProducer.State,
                val editor: CollaboratorPresenceStateProducer.State,
            ) : com.slack.circuit.runtime.CircuitUiState

            val combinedPresenter = object : Presenter<DualPresenceState> {
                @Composable
                override fun present(): DualPresenceState =
                    DualPresenceState(
                        workbench = workbenchProducer.produce(docId = docId),
                        editor =
                            editorProducer.produce(
                                docId = docId,
                                rope = controller.rope.value,
                                getCurrentSelection = { controller.selection.value },
                            ),
                    )
            }

            try {
                combinedPresenter.test {
                    var (workbenchState, editorState) = awaitItem()
                    assertEquals(PresenceDensity.FullAwareness, workbenchState.presenceDensity)
                    assertEquals(PresenceDensity.FullAwareness, editorState.presenceDensity)
                    assertEquals(false, workbenchState.isIncognito)
                    assertEquals(false, editorState.isIncognito)

                    // Workbench updates density -> editor sees it immediately
                    workbenchState.onSetPresenceDensity(PresenceDensity.SubtleGutter)
                    while (editorState.presenceDensity != PresenceDensity.SubtleGutter) {
                        val next = awaitItem()
                        workbenchState = next.workbench
                        editorState = next.editor
                    }
                    assertEquals(PresenceDensity.SubtleGutter, workbenchState.presenceDensity)
                    assertEquals(PresenceDensity.SubtleGutter, editorState.presenceDensity)

                    // Publish an initial caret, then disable broadcast from workbench producer
                    editorState.broadcastCaret(5, null, null, controller.selection.value.focus.anchor, null, null)
                    var attempts = 0
                    while (presenceService.currentLocalPresence()[docId] == null && attempts < 50) {
                        kotlinx.coroutines.delay(10)
                        attempts++
                    }
                    assertNotNull(presenceService.currentLocalPresence()[docId])

                    workbenchState.onToggleIncognito(true)
                    while (!editorState.isIncognito) {
                        val next = awaitItem()
                        workbenchState = next.workbench
                        editorState = next.editor
                    }
                    assertTrue(workbenchState.isIncognito)
                    assertNull(presenceService.currentLocalPresence()[docId])

                    // Re-enable broadcast from workbench producer -> editor re-broadcasts its selection
                    workbenchState.onToggleIncognito(false)
                    while (editorState.isIncognito) {
                        val next = awaitItem()
                        workbenchState = next.workbench
                        editorState = next.editor
                    }
                    var resumed = 0
                    while (presenceService.currentLocalPresence()[docId] == null && resumed < 50) {
                        kotlinx.coroutines.delay(10)
                        resumed++
                    }
                    assertEquals(5, presenceService.currentLocalPresence()[docId]?.cursor?.index)

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                controller.close()
                presenceService.close()
            }
        }

        test("advertises local presence on document open once loaded, respects incognito, and ignores observers without a selection provider") {
            val peerId = ReplicaId("peer-local")
            val docId = DocId("doc-open-presence")
            val rootId = RootId("root-1")
            val presenceService = LavaPresenceService(localPeerId = peerId)
            val textDoc = Text("peer-local").apply {
                edit(coalesce = false) { insert(0, "Hello world") }
            }
            val docStateFlow = MutableStateFlow(
                DocumentState(
                    docId = docId,
                    rootId = rootId,
                    title = "Open.txt",
                    text = "",
                    isLoaded = false,
                    docTypeId = DocTypeIds.Text,
                ),
            )
            val documentStore = mock<DocumentStore> {
                every { peekDocument(docId) } returns null
                every { peekDocTypeId(docId) } returns DocTypeIds.Text
                every { observeDocument(docId, any()) } returns docStateFlow
            }
            val treeStore = mock<TreeStore> {
                every { observeTree(rootId) } returns MutableStateFlow(emptyList())
            }
            val screen = DocumentEditorScreen(rootId = rootId, docId = docId)
            val presenter = DocumentEditorPresenter(
                documentStore = documentStore,
                presenceService = presenceService,
                treeStore = treeStore,
                screen = screen,
                navigator = FakeNavigator(screen),
            )

            try {
                // Read-only consumer (no getCurrentSelection) must never advertise local presence
                val readOnlyProducer = RealCollaboratorPresenceStateProducer(presenceService)
                val readOnlyPresenter = object : Presenter<CollaboratorPresenceStateProducer.State> {
                    @Composable
                    override fun present(): CollaboratorPresenceStateProducer.State =
                        readOnlyProducer.produce(docId = docId)
                }
                readOnlyPresenter.test {
                    awaitItem()
                    kotlinx.coroutines.delay(30)
                    assertNull(presenceService.currentLocalPresence()[docId])
                    cancelAndIgnoreRemainingEvents()
                }

                // DocumentEditorPresenter waits until isLoaded is true, then advertises offset 0
                presenter.test {
                    var state = awaitItem()
                    kotlinx.coroutines.delay(30)
                    assertNull(presenceService.currentLocalPresence()[docId])

                    every { documentStore.peekDocument(docId) } returns textDoc
                    docStateFlow.value = docStateFlow.value.copy(
                        text = textDoc.currentView.text(),
                        isLoaded = true,
                    )
                    while (!state.isLoaded) {
                        state = awaitItem()
                    }
                    var attempts = 0
                    while (presenceService.currentLocalPresence()[docId] == null && attempts < 50) {
                        kotlinx.coroutines.delay(10)
                        attempts++
                    }
                    val initial = presenceService.currentLocalPresence()[docId]
                    assertNotNull(initial)
                    assertEquals(0, initial.cursor.index)
                    assertNotNull(initial.cursor.anchor)

                    state.stageController.baseController.close()
                    cancelAndIgnoreRemainingEvents()
                }

                // Opening while incognito suppresses initial presence advertisement
                presenceService.setIncognito(true)
                val incognitoDocId = DocId("doc-open-incognito")
                val incognitoDocState = MutableStateFlow(
                    DocumentState(
                        docId = incognitoDocId,
                        rootId = rootId,
                        title = "Secret.txt",
                        text = "Secret",
                        isLoaded = true,
                        docTypeId = DocTypeIds.Text,
                    ),
                )
                val incognitoStore = mock<DocumentStore> {
                    every { peekDocument(incognitoDocId) } returns textDoc
                    every { peekDocTypeId(incognitoDocId) } returns DocTypeIds.Text
                    every { observeDocument(incognitoDocId, any()) } returns incognitoDocState
                }
                val incognitoScreen = DocumentEditorScreen(rootId = rootId, docId = incognitoDocId)
                val incognitoPresenter = DocumentEditorPresenter(
                    documentStore = incognitoStore,
                    presenceService = presenceService,
                    treeStore = treeStore,
                    screen = incognitoScreen,
                    navigator = FakeNavigator(incognitoScreen),
                )
                incognitoPresenter.test {
                    var state = awaitItem()
                    while (!state.isLoaded) {
                        state = awaitItem()
                    }
                    kotlinx.coroutines.delay(30)
                    assertNull(presenceService.currentLocalPresence()[incognitoDocId])

                    state.eventSink(ToggleIncognito(false))
                    var resumed = 0
                    while (presenceService.currentLocalPresence()[incognitoDocId] == null && resumed < 50) {
                        kotlinx.coroutines.delay(10)
                        resumed++
                    }
                    assertEquals(0, presenceService.currentLocalPresence()[incognitoDocId]?.cursor?.index)

                    state.stageController.baseController.close()
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                presenceService.close()
            }
        }
    }

    testSuite("Editor scroll position persistence") {
        test("DocumentEditorPresenter saves and restores scroll position per document.") {
            val scrollRegistry = DocumentScrollPositionRegistry()
            val rootId = RootId("root-scroll")
            val docId1 = DocId("doc-scroll-1")
            val docId2 = DocId("doc-scroll-2")
            val textDoc1 = Text(replicaId = "peer-a")
            val textDoc2 = Text(replicaId = "peer-a")
            val presenceService = LavaPresenceService(localPeerId = ReplicaId("peer-a"))
            val treeStore = mock<TreeStore> {
                every { observeTree(rootId) } returns MutableStateFlow(emptyList())
            }
            val documentStore = mock<DocumentStore> {
                every { peekDocument(docId1) } returns textDoc1
                every { peekDocument(docId2) } returns textDoc2
                every { peekDocTypeId(docId1) } returns DocTypeIds.Text
                every { peekDocTypeId(docId2) } returns DocTypeIds.Text
                every { observeDocument(docId1, any()) } returns MutableStateFlow(
                    DocumentState(
                        docId = docId1,
                        rootId = rootId,
                        title = "One.txt",
                        text = "",
                        isLoaded = true,
                        docTypeId = DocTypeIds.Text,
                    ),
                )
                every { observeDocument(docId2, any()) } returns MutableStateFlow(
                    DocumentState(
                        docId = docId2,
                        rootId = rootId,
                        title = "Two.txt",
                        text = "",
                        isLoaded = true,
                        docTypeId = DocTypeIds.Text,
                    ),
                )
            }
            val presenceProducer = RealCollaboratorPresenceStateProducer(presenceService)
            val stageRegistry = DocumentStageRegistry(DEFAULT_STAGE_ADAPTERS)

            fun presenterFor(docId: DocId): DocumentEditorPresenter {
                val screen = DocumentEditorScreen(rootId = rootId, docId = docId)
                return DocumentEditorPresenter(
                    documentStore = documentStore,
                    presenceService = presenceService,
                    treeStore = treeStore,
                    collaboratorPresenceProducer = presenceProducer,
                    stageRegistry = stageRegistry,
                    scrollPositionRegistry = scrollRegistry,
                    screen = screen,
                    navigator = FakeNavigator(screen),
                )
            }

            try {
                presenterFor(docId1).test {
                    val state = awaitItem()
                    assertEquals(EditorScrollPosition.ZERO, state.initialScrollPosition)
                    state.eventSink(UpdateScrollPosition(firstVisibleItemIndex = 7, firstVisibleItemScrollOffset = 42))
                    cancelAndIgnoreRemainingEvents()
                }

                presenterFor(docId2).test {
                    val state = awaitItem()
                    assertEquals(EditorScrollPosition.ZERO, state.initialScrollPosition)
                    state.eventSink(UpdateScrollPosition(firstVisibleItemIndex = 3, firstVisibleItemScrollOffset = 12))
                    cancelAndIgnoreRemainingEvents()
                }

                presenterFor(docId1).test {
                    val state = awaitItem()
                    assertEquals(EditorScrollPosition(7, 42), state.initialScrollPosition)
                    cancelAndIgnoreRemainingEvents()
                }

                presenterFor(docId2).test {
                    val state = awaitItem()
                    assertEquals(EditorScrollPosition(3, 12), state.initialScrollPosition)
                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                presenceService.close()
            }
        }

        composeUiTest("DocumentEditorView remembers scroll position while switching between opened documents.") {
            val scrollRegistry = DocumentScrollPositionRegistry()
            val rootId = RootId("root-scroll-ui")
            val docId1 = DocId("doc-scroll-ui-1")
            val docId2 = DocId("doc-scroll-ui-2")
            val capturedListStates = mutableMapOf<DocId, LazyListState>()

            fun fakeAdapterFor(docId: DocId) = object : DocumentStageAdapter {
                override val docTypeId: String = DocTypeIds.TEXT
                override val displayName: String = "Text"
                override val defaultUntitledName: String = "Untitled"
                override val menuItemTestTag: String = "new_text"
                override fun createStageController(
                    docId: String,
                    document: Document<*, *, *>?,
                    fallbackText: String,
                ): StageEditorController = error("Not used")

                @Composable
                override fun observeTocSnapshot(stageController: StageEditorController): TocSnapshot = TocSnapshot()

                @Composable
                override fun RenderStage(
                    stageController: StageEditorController,
                    listState: LazyListState,
                    layoutRegistry: VisibleBlockLayoutRegistry,
                    viewportOverlayContent: @Composable BoxScope.() -> Unit,
                    trailingToolbarActions: @Composable RowScope.() -> Unit,
                    modifier: Modifier,
                ) {
                    capturedListStates[docId] = listState
                    LazyColumn(state = listState, modifier = modifier) {
                        items(50) {
                            Box(modifier = Modifier.height(60.dp))
                        }
                    }
                }

                @Composable
                override fun RenderIcon(tint: Color, modifier: Modifier) {}
            }

            val ctrl1 = StageEditorController.TextStage(TextEditorController(Text(replicaId = "peer-a")))
            val ctrl2 = StageEditorController.TextStage(TextEditorController(Text(replicaId = "peer-a")))
            val adapter1 = fakeAdapterFor(docId1)
            val adapter2 = fakeAdapterFor(docId2)
            var activeDocId by mutableStateOf(docId1)

            setContent {
                LavaTheme {
                    val docId = activeDocId
                    val ctrl = if (docId == docId1) ctrl1 else ctrl2
                    val adapter = if (docId == docId1) adapter1 else adapter2
                    DocumentEditorView(
                        state = DocumentEditorScreen.State(
                            docId = docId,
                            rootId = rootId,
                            docTypeId = DocTypeIds.Text,
                            title = docId.value,
                            stageController = ctrl,
                            stageAdapter = adapter,
                            isLoaded = true,
                            initialScrollPosition = scrollRegistry.get(docId),
                            eventSink = { event ->
                                if (event is UpdateScrollPosition) {
                                    scrollRegistry.update(
                                        docId = docId,
                                        position = EditorScrollPosition(
                                            firstVisibleItemIndex = event.firstVisibleItemIndex,
                                            firstVisibleItemScrollOffset = event.firstVisibleItemScrollOffset,
                                        ),
                                    )
                                }
                            },
                        ),
                    )
                }
            }

            waitForIdle()
            val firstListState = capturedListStates.getValue(docId1)
            assertEquals(0, firstListState.firstVisibleItemIndex)
            assertEquals(0, firstListState.firstVisibleItemScrollOffset)

            // Scroll doc1 down, switch to doc2 (must start at top), scroll doc2 to a different offset
            firstListState.scrollToItem(5, 24)
            waitForIdle()
            activeDocId = docId2
            waitForIdle()
            val secondListState = capturedListStates.getValue(docId2)
            assertEquals(0, secondListState.firstVisibleItemIndex)
            assertEquals(0, secondListState.firstVisibleItemScrollOffset)

            secondListState.scrollToItem(2, 10)
            waitForIdle()

            // Switch back to doc1 -> saved scroll position is restored
            activeDocId = docId1
            waitForIdle()
            assertEquals(5, capturedListStates.getValue(docId1).firstVisibleItemIndex)
            assertEquals(24, capturedListStates.getValue(docId1).firstVisibleItemScrollOffset)

            // Switch back to doc2 -> saved scroll position is restored
            activeDocId = docId2
            waitForIdle()
            assertEquals(2, capturedListStates.getValue(docId2).firstVisibleItemIndex)
            assertEquals(10, capturedListStates.getValue(docId2).firstVisibleItemScrollOffset)
        }
    }
}
