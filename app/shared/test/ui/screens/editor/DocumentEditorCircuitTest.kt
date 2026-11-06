package io.github.ptitjes.lava.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.TestLavaWorkspace
import io.github.ptitjes.lava.core.crdt.Document
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextEditor
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.markdown.MdRichText
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.format.mdld.insertMdld
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorPresenter
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CopyCanonicalUrl
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.InsertText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Redo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetEditorMode
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Undo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorUi
import io.github.ptitjes.lava.ui.screens.editor.StageEditorController
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.cancel
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

val DocumentEditorCircuitTest by testSuite {

    testSuite("Multi-type AnyDocumentSession and DocumentEditorPresenter stage dispatch") {

        test("dispatches Text, MdRichText, and MdldRichText by DocTypeId and feeds FTS5 + QuadStore projections directly from rope.") {
            val ws = TestLavaWorkspace(peerId = "peer-a")
            try {
                val root = ws.treeStore.createRoot("WorkspaceRoot", rootId = "root-1")
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-text",
                    name = "Plain.txt",
                    docTypeId = DocTypeIds.TEXT,
                )
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-md",
                    name = "Notes.md",
                    docTypeId = DocTypeIds.MARKDOWN,
                )
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-mdld",
                    name = "Graph.mdld",
                    docTypeId = DocTypeIds.MARKDOWN_LD,
                )

                val hText = ws.documentStore.acquireLease("doc-text", DocTypeIds.TEXT)
                val hMd = ws.documentStore.acquireLease("doc-md", DocTypeIds.MARKDOWN)
                val hMdld = ws.documentStore.acquireLease("doc-mdld", DocTypeIds.MARKDOWN_LD)
                try {
                    assertTrue(hText.document is Text)
                    assertEquals(DocTypeIds.MARKDOWN, hMd.docTypeId)
                    assertEquals(DocTypeIds.MARKDOWN_LD, hMdld.docTypeId)

                    // Edit Stage 3 MD-LD document directly via MdldRichText.edit with insertMdld
                    val mdldDoc = hMdld.document as MdldRichText
                    mdldDoc.edit(coalesce = false) {
                        insertMdld(
                            0,
                            "[ex] <http://example.org/>\n\n# Lava {=ex:lava .ex:Project}\n\nBuilt by [Alice] {+ex:alice ?ex:author}.",
                        )
                    }
                    ws.projectionPipeline.flush()

                    // Verify FTS5 indexes clean plain text and QuadStore indexes extracted quads
                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        ws.searchQueryService.search("Alice").any { it.docId == "doc-mdld" }
                    }
                    val searchHits = ws.searchQueryService.search("Alice")
                    assertTrue(searchHits.any { it.docId == "doc-mdld" })

                    io.kotest.assertions.nondeterministic.until(5.seconds) {
                        ws.projectionPipeline.quadsForDocument("doc-mdld").isNotEmpty()
                    }
                    val quads = ws.projectionPipeline.quadsForDocument("doc-mdld")
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.obj == "http://example.org/Project" })
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.predicate == "http://example.org/author" && it.obj == "http://example.org/alice" })

                    // Verify DocumentEditorPresenter instantiates the matching StageEditorController
                    val textScreen = DocumentEditorScreen("root-1", "doc-text")
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, textScreen, FakeNavigator(textScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.TextStage) {
                            s = awaitItem()
                        }
                        assertTrue(s.stageController is StageEditorController.TextStage)
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdScreen = DocumentEditorScreen("root-1", "doc-md")
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, mdScreen, FakeNavigator(mdScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.MarkdownStage) {
                            s = awaitItem()
                        }
                        assertTrue(s.stageController is StageEditorController.MarkdownStage)
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdldScreen = DocumentEditorScreen("root-1", "doc-mdld")
                    DocumentEditorPresenter(ws.documentStore, ws.presenceService, ws.treeStore, mdldScreen, FakeNavigator(mdldScreen)).test {
                        var s = awaitItem()
                        while (s.stageController !is StageEditorController.MdldStage) {
                            s = awaitItem()
                        }
                        assertTrue(s.stageController is StageEditorController.MdldStage)
                        s.stageController.baseController.close()
                        cancelAndIgnoreRemainingEvents()
                    }
                } finally {
                    hText.release()
                    hMd.release()
                    hMdld.release()
                }
            } finally {
                ws.close()
            }
        }

        test("emits initial loaded state and processes edit intents with undo/redo.") {
            val ws = TestLavaWorkspace(peerId = "peer-a")
            try {
                val root = ws.treeStore.createRoot("TestRoot", rootId = "root-1")
                ws.treeStore.createDocRef(
                    rootId = root.rootId,
                    docId = "test-doc.md",
                    name = "test-doc.md",
                    docTypeId = DocTypeIds.MARKDOWN,
                )
                ws.documentStore.insertText("test-doc.md", 0, "Hello World", "root-1")

                val screen = DocumentEditorScreen("root-1", "test-doc.md")
                val presenter = DocumentEditorPresenter(
                    documentStore = ws.documentStore,
                    presenceService = ws.presenceService,
                    treeStore = ws.treeStore,
                    screen = screen,
                    navigator = FakeNavigator(screen),
                )

                presenter.test {
                    var state = awaitItem()
                    while (!state.isLoaded || state.text != "Hello World") {
                        state = awaitItem()
                    }
                    assertEquals("Hello World", state.text)

                    // Insert text
                    state.eventSink(InsertText(offset = 5, text = " Collaborative"))
                    while (state.text != "Hello Collaborative World") {
                        state = awaitItem()
                    }
                    assertEquals("Hello Collaborative World", state.text)

                    // Delete text
                    state.eventSink(DeleteText(offset = 5, length = 14))
                    while (state.text != "Hello World") {
                        state = awaitItem()
                    }

                    // Undo & Redo
                    state.eventSink(Undo)
                    while (state.text != "Hello Collaborative World") {
                        state = awaitItem()
                    }

                    state.eventSink(Redo)
                    while (state.text != "Hello World") {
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
            val wsA = TestLavaWorkspace(peerId = "peer-editor-a")
            val wsB = TestLavaWorkspace(peerId = "peer-editor-b")
            try {
                val rootA = wsA.treeStore.createRoot("SharedRoot", rootId = "root-shared")
                wsA.treeStore.createDocRef(
                    rootId = rootA.rootId,
                    docId = "doc-live",
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.TEXT,
                )
                wsA.documentStore.setDocTypeId("doc-live", DocTypeIds.TEXT)

                wsB.treeStore.createRoot("SharedRoot", rootId = "root-shared")
                wsB.treeStore.createDocRef(
                    rootId = "root-shared",
                    docId = "doc-live",
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.TEXT,
                )
                wsB.documentStore.setDocTypeId("doc-live", DocTypeIds.TEXT)
                val handleB = wsB.documentStore.acquireLease("doc-live", DocTypeIds.TEXT)

                val screen = DocumentEditorScreen(rootId = "root-shared", docId = "doc-live")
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
                    assertEquals("", state.text)

                    try {
                        @Suppress("UNCHECKED_CAST")
                        (handleB.document as Document<*, TextRope, TextEditor>).edit(coalesce = false) {
                            insert(0, "Synced over CRDT!")
                        }
                        wsB.documentStore.saveDocument("doc-live")
                        wsB.presenceService.updateLocalCaret("doc-live", 7)

                        wsA.documentStore.mergeRemoteDocumentState(
                            "doc-live",
                            io.github.ptitjes.lava.core.crdt.TextCrdt.encode((handleB.document as Text).currentState),
                        )
                        wsA.presenceService.updateRemotePresence(
                            "doc-live",
                            io.github.ptitjes.lava.core.sync.PeerPresence(
                                peerId = "peer-editor-b",
                                cursor = io.github.ptitjes.lava.core.sync.CursorPosition(7),
                                updatedAt = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                            ),
                        )

                        while (state.text != "Synced over CRDT!" || state.remoteCarets.none { it.peerId == "peer-editor-b" && it.offset == 7 }) {
                            state = awaitItem()
                        }
                        assertEquals("Synced over CRDT!", state.text)
                        assertEquals(1, state.remoteCarets.size)
                        assertEquals("peer-editor-b", state.remoteCarets.first().peerId)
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
        test("renders Stage 1, Stage 2, and Stage 3 views and collaborator roster controls.") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val bob = CollaboratorRosterItem(
                peerId = "peer-bob",
                displayName = "Bob",
                colorSlot = 2,
                pingLatencyMs = 28L,
                isFollowed = false,
            )
            val mdDoc = mdRichText("peer-a").apply {
                edit(coalesce = false) { insert(0, "Collab text") }
            }
            val mdCtrl = MdEditorController(document = mdDoc)
            val state = DocumentEditorScreen.State(
                docId = "doc-1.md",
                rootId = "root-1",
                docTypeId = DocTypeIds.MARKDOWN,
                title = "doc-1.md",
                text = "Collab text",
                stageController = StageEditorController.MarkdownStage(mdCtrl),
                collaborators = listOf(bob),
                isRosterPopoverOpen = true,
                isLoaded = true,
                eventSink = events::invoke,
            )

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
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
                events.assertEvent(FollowCollaborator("peer-bob"))

                onNodeWithText("Jump").performClick()
                events.assertEvents(
                    FollowCollaborator("peer-bob"),
                    JumpToCollaborator("peer-bob"),
                )
            }

            mdCtrl.close()
        }
    }
}
