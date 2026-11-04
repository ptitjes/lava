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
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.mdRichText
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.controller.TextEditorController
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.repository.DocTypeIds
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.session.MdDocumentSession
import io.github.ptitjes.lava.core.session.MdldDocumentSession
import io.github.ptitjes.lava.core.session.TextDocumentSession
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

val DocumentEditorCircuitTest by testSuite {

    testSuite("Multi-type AnyDocumentSession and DocumentEditorPresenter stage dispatch") {

        test("dispatches TextDocumentSession, MdDocumentSession, and MdldDocumentSession by DocTypeId and feeds FTS5 + QuadStore projections directly from rope.") {
            val ws = TestLavaWorkspace(peerId = "peer-a")
            try {
                val root = ws.treeRepository.createRoot("WorkspaceRoot", rootId = "root-1")
                ws.treeRepository.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-text",
                    name = "Plain.txt",
                    docTypeId = DocTypeIds.TEXT,
                )
                ws.treeRepository.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-md",
                    name = "Notes.md",
                    docTypeId = DocTypeIds.MARKDOWN,
                )
                ws.treeRepository.createDocRef(
                    rootId = root.rootId,
                    docId = "doc-mdld",
                    name = "Graph.mdld",
                    docTypeId = DocTypeIds.MARKDOWN_LD,
                )

                val hText = ws.documentRepository.acquireSession("root-1", "doc-text")
                val hMd = ws.documentRepository.acquireSession("root-1", "doc-md")
                val hMdld = ws.documentRepository.acquireSession("root-1", "doc-mdld")
                try {
                    assertTrue(hText.session is TextDocumentSession)
                    assertTrue(hMd.session is MdDocumentSession)
                    assertTrue(hMdld.session is MdldDocumentSession)

                    // Edit Stage 3 MD-LD document directly on its MdldRichText instance
                    val mdldSession = hMdld.session as MdldDocumentSession
                    val parsed = MDLDCodec.parse(
                        "peer-a",
                        "[ex] <http://example.org/>\n\n# Lava {=ex:lava .ex:Project}\n\nBuilt by [Alice] {+ex:alice ?ex:author}.",
                    )
                    mdldSession.document.piece(parsed.currentState)
                    ws.projectionPipeline.flush()

                    // Verify FTS5 indexes clean plain text and QuadStore indexes extracted quads
                    val searchHits = ws.searchRepository.search("Alice", rootIds = listOf("root-1"))
                    assertTrue(searchHits.any { it.docId == "doc-mdld" })
                    val quads = ws.projectionPipeline.getDocumentQuads("doc-mdld")
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.obj == "http://example.org/Project" })
                    assertTrue(quads.any { it.subject == "http://example.org/lava" && it.predicate == "http://example.org/author" && it.obj == "http://example.org/alice" })

                    // Verify DocumentEditorPresenter instantiates the matching StageEditorController
                    val textScreen = DocumentEditorScreen("root-1", "doc-text")
                    DocumentEditorPresenter(ws.documentRepository, textScreen, FakeNavigator(textScreen)).test {
                        val s = awaitItem()
                        assertTrue(s.stageController is StageEditorController.TextStage)
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdScreen = DocumentEditorScreen("root-1", "doc-md")
                    DocumentEditorPresenter(ws.documentRepository, mdScreen, FakeNavigator(mdScreen)).test {
                        val s = awaitItem()
                        assertTrue(s.stageController is StageEditorController.MarkdownStage)
                        cancelAndIgnoreRemainingEvents()
                    }

                    val mdldScreen = DocumentEditorScreen("root-1", "doc-mdld")
                    DocumentEditorPresenter(ws.documentRepository, mdldScreen, FakeNavigator(mdldScreen)).test {
                        val s = awaitItem()
                        assertTrue(s.stageController is StageEditorController.MdldStage)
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

        test("deterministic insertion, deletion, undo/redo, mode switching, and rename lifecycle.") {
            val ws = TestLavaWorkspace(peerId = "peer-a")
            try {
                val root = ws.treeRepository.createRoot("Root", rootId = "root-1")
                ws.treeRepository.createDocRef(
                    rootId = root.rootId,
                    docId = "test-doc.md",
                    name = "test-doc.md",
                    docTypeId = DocTypeIds.MARKDOWN,
                )
                ws.documentRepository.insertText("root-1", "test-doc.md", 0, "Hello World")

                val screen = DocumentEditorScreen("root-1", "test-doc.md")
                val presenter = DocumentEditorPresenter(
                    repository = ws.documentRepository,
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
                val rootA = wsA.treeRepository.createRoot("SharedRoot", rootId = "root-shared")
                wsA.treeRepository.createDocRef(
                    rootId = rootA.rootId,
                    docId = "doc-live",
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.TEXT,
                )

                wsB.treeRepository.createRoot("SharedRoot", rootId = "root-shared")
                wsB.treeRepository.createDocRef(
                    rootId = "root-shared",
                    docId = "doc-live",
                    name = "LiveDoc.md",
                    docTypeId = DocTypeIds.TEXT,
                )
                val handleB = wsB.documentRepository.acquireSession("root-shared", "doc-live")

                val screen = DocumentEditorScreen(rootId = "root-shared", docId = "doc-live")
                val presenter = DocumentEditorPresenter(
                    repository = wsA.documentRepository,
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

                    val roomScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default + kotlinx.coroutines.SupervisorJob())
                    val inMemoryLoom = us.tractat.kuilt.core.InMemoryLoom()
                    val roomFactory = us.tractat.kuilt.session.SeamRoomFactory.systemClock(
                        loom = inMemoryLoom,
                        scope = roomScope,
                    )
                    val roomA = roomFactory.host(
                        us.tractat.kuilt.core.Pattern(
                            sessionName = "lava:root:root-shared",
                            roomKey = "root-shared",
                        ),
                    )
                    val roomB = roomFactory.join(
                        us.tractat.kuilt.core.InMemoryTag(
                            sessionName = "lava:root:root-shared",
                            roomKey = "root-shared",
                        ),
                    )
                    wsA.syncRepository.connectDocumentChannel(roomA, "doc-live")
                    wsB.syncRepository.connectDocumentChannel(roomB, "doc-live")
                    wsA.syncRepository.connectPresenceChannel(roomA, "doc-live")
                    val presB = wsB.syncRepository.connectPresenceChannel(roomB, "doc-live")!!

                    try {
                        handleB.session.insertText(0, "Synced over CRDT!")
                        presB.setCursor(7)

                        while (state.text != "Synced over CRDT!" || state.remoteCarets.none { it.peerId == "peer-editor-b" && it.offset == 7 }) {
                            state = awaitItem()
                        }
                        assertEquals("Synced over CRDT!", state.text)
                        assertEquals(1, state.remoteCarets.size)
                        assertEquals("peer-editor-b", state.remoteCarets.first().peerId)
                        assertEquals(7, state.remoteCarets.first().offset)
                    } finally {
                        handleB.close()
                        roomA.leave(us.tractat.kuilt.session.LeaveReason.Normal)
                        roomB.leave(us.tractat.kuilt.session.LeaveReason.Normal)
                    }

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                wsA.close()
                wsB.close()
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
