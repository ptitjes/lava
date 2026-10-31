package io.github.ptitjes.lava.editor


import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.command.QuadInspectorState
import io.github.ptitjes.lava.core.editor.command.QuadPreview
import io.github.ptitjes.lava.core.editor.command.SlashAction
import io.github.ptitjes.lava.core.editor.command.SlashMenuItem
import io.github.ptitjes.lava.core.editor.command.SlashMenuState
import io.github.ptitjes.lava.core.editor.model.BlockType
import io.github.ptitjes.lava.core.editor.model.EditorBlock
import io.github.ptitjes.lava.core.editor.model.EditorSpan
import io.github.ptitjes.lava.core.editor.model.ListItemType
import io.github.ptitjes.lava.core.editor.model.SpanStyleType
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorPresenter
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ApplyFormat
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CancelImeComposition
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ClearFormatting
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CloseQuadInspector
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CommitImeComposition
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.CopyCanonicalUrl
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.DeleteText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.FollowCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.InsertText
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.JumpToCollaborator
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.OpenSlashMenu
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Redo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.RenameDocument
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SelectSlashItem
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.SetPresenceDensity
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.ToggleFormat
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.Undo
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateCaret
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateImeComposition
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen.Event.UpdateSlashQuery
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorUi
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

private class TestDocumentRepository(
    initialText: String = "",
) : DocumentRepository {
    private val docStateFlow = MutableStateFlow(
        DocumentState(
            docId = "test-doc.md",
            rootId = "root-1",
            title = "test-doc.md",
            text = initialText,
            isLoaded = true,
            canUndo = false,
            canRedo = false,
        )
    )

    private val presenceStateFlow = MutableStateFlow(
        PresenceState(
            docId = "test-doc.md",
            localPeerId = "peer-local",
            remoteCarets = emptyList(),
        )
    )

    private val spansMap = mutableMapOf<String, List<EditorSpan>>()
    private val undoStack = mutableListOf<String>()
    private val redoStack = mutableListOf<String>()

    fun setRemoteCarets(carets: List<PresenceCaret>) {
        presenceStateFlow.value = presenceStateFlow.value.copy(remoteCarets = carets)
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> = docStateFlow.asStateFlow()
    override fun observePresence(docId: String): StateFlow<PresenceState> = presenceStateFlow.asStateFlow()
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> = presenceStateFlow.asStateFlow()

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {
        val current = docStateFlow.value.text
        undoStack.add(current)
        redoStack.clear()
        val clamped = offset.coerceIn(0, current.length)
        val newText = current.substring(0, clamped) + text + current.substring(clamped)
        docStateFlow.value = docStateFlow.value.copy(
            text = newText,
            canUndo = undoStack.isNotEmpty(),
            canRedo = false,
        )
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {
        val current = docStateFlow.value.text
        undoStack.add(current)
        redoStack.clear()
        val start = offset.coerceIn(0, current.length)
        val end = (start + length).coerceIn(start, current.length)
        val newText = current.substring(0, start) + current.substring(end)
        docStateFlow.value = docStateFlow.value.copy(
            text = newText,
            canUndo = undoStack.isNotEmpty(),
            canRedo = false,
        )
    }

    override suspend fun undo(rootId: String, docId: String): Boolean {
        if (undoStack.isEmpty()) return false
        val prev = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(docStateFlow.value.text)
        docStateFlow.value = docStateFlow.value.copy(
            text = prev,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
        )
        return true
    }

    override suspend fun redo(rootId: String, docId: String): Boolean {
        if (redoStack.isEmpty()) return false
        val next = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(docStateFlow.value.text)
        docStateFlow.value = docStateFlow.value.copy(
            text = next,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
        )
        return true
    }

    override suspend fun renameDocument(rootId: String, docId: String, newName: String): Boolean {
        docStateFlow.value = docStateFlow.value.copy(title = newName)
        return true
    }

    override suspend fun saveDocument(rootId: String, docId: String) {}
    override suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int?, selectionEnd: Int?) {}

    override fun getDocumentSpans(docId: String): List<EditorSpan> = spansMap[docId] ?: emptyList()
    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        spansMap[docId] = spans
    }

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        throw UnsupportedOperationException("Not needed in test repository")
    }
}

val DocumentEditorCircuitTest by testSuite {

    testSuite("DocumentEditorPresenter state emissions and reactive authoring") {

        test("deterministic rich-text insertion, deletion, and undo/redo lifecycle") {
            val docRepo = TestDocumentRepository("Hello World")
            val screen = DocumentEditorScreen("root-1", "test-doc.md")
            val navigator = FakeNavigator(screen)

            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.text.isEmpty()) {
                    state = awaitItem()
                }

                assertEquals("Hello World", state.text)
                assertEquals(1, state.blocks.size)

                // Insert text
                state.eventSink(InsertText(offset = 5, text = " Collaborative"))
                var insertedState = awaitItem()
                while (insertedState.text != "Hello Collaborative World") {
                    insertedState = awaitItem()
                }
                assertEquals("Hello Collaborative World", insertedState.text)

                // Delete text
                insertedState.eventSink(DeleteText(offset = 5, length = 14))
                var deletedState = awaitItem()
                while (deletedState.text != "Hello World") {
                    deletedState = awaitItem()
                }
                assertEquals("Hello World", deletedState.text)

                // Undo
                deletedState.eventSink(Undo)
                var undoneState = awaitItem()
                while (undoneState.text != "Hello Collaborative World") {
                    undoneState = awaitItem()
                }
                assertEquals("Hello Collaborative World", undoneState.text)

                // Redo
                undoneState.eventSink(Redo)
                var redoneState = awaitItem()
                while (redoneState.text != "Hello World") {
                    redoneState = awaitItem()
                }
                assertEquals("Hello World", redoneState.text)

                // Rename Document
                redoneState.eventSink(RenameDocument("Renamed Document.md"))
                var renamedState = awaitItem()
                while (renamedState.title != "Renamed Document.md") {
                    renamedState = awaitItem()
                }
                assertEquals("Renamed Document.md", renamedState.title)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Dual-Coordinate Caret mapping and Paired Anchor inline formatting") {
            val docRepo = TestDocumentRepository("Formatted text with entities")
            val screen = DocumentEditorScreen("root-1", "test-doc.md")
            val navigator = FakeNavigator(screen)

            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.text.isEmpty()) {
                    state = awaitItem()
                }

                // Update Caret position
                state.eventSink(UpdateCaret(offset = 10, selectionStart = 0, selectionEnd = 9))
                var caretState = awaitItem()
                while (caretState.selectionRange != 0..9) {
                    caretState = awaitItem()
                }
                assertEquals(10, caretState.caretUnicodeIndex)
                assertEquals(0..9, caretState.selectionRange)
                assertTrue(caretState.hasSelection)

                // Apply Bold formatting
                caretState.eventSink(ApplyFormat(start = 0, end = 9, style = SpanStyleType.Bold))
                var boldState = awaitItem()
                while (boldState.spans.none { it.style is SpanStyleType.Bold }) {
                    boldState = awaitItem()
                }
                assertEquals(1, boldState.spans.size)
                assertEquals(SpanStyleType.Bold, boldState.spans.first().style)

                // Toggle Italic
                boldState.eventSink(ToggleFormat(style = SpanStyleType.Italic, range = 10..14))
                var italicState = awaitItem()
                while (italicState.spans.none { it.style is SpanStyleType.Italic }) {
                    italicState = awaitItem()
                }
                assertEquals(2, italicState.spans.size)

                // Clear Formatting in range 0..9
                italicState.eventSink(ClearFormatting(range = 0..9))
                var clearedState = awaitItem()
                while (clearedState.spans.any { it.style is SpanStyleType.Bold }) {
                    clearedState = awaitItem()
                }
                assertEquals(1, clearedState.spans.size)
                assertEquals(SpanStyleType.Italic, clearedState.spans.first().style)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Local IME Composition Buffer commit and cancellation isolation") {
            val docRepo = TestDocumentRepository("Base ")
            val screen = DocumentEditorScreen("root-1", "test-doc.md")
            val navigator = FakeNavigator(screen)

            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.blocks.isEmpty()) {
                    state = awaitItem()
                }
                val blockId = state.blocks.first().id

                // Update IME composition (transient strokes in progress)
                state.eventSink(
                    UpdateImeComposition(
                        blockId = blockId,
                        offsetInBlock = 5,
                        composingText = "nihon",
                        selectionStart = 0,
                        selectionEnd = 5,
                    )
                )
                var imeState = awaitItem()
                while (imeState.imeComposition == null) {
                    imeState = awaitItem()
                }
                val comp = imeState.imeComposition
                assertNotNull(comp)
                assertEquals("nihon", comp.composingText)
                assertEquals("Base ", imeState.text) // CRDT text remains untouched during buffer phase

                // Cancel IME Composition
                imeState.eventSink(CancelImeComposition)
                var cancelledState = awaitItem()
                while (cancelledState.imeComposition != null) {
                    cancelledState = awaitItem()
                }
                assertNull(cancelledState.imeComposition)
                assertEquals("Base ", cancelledState.text)

                // Update IME and Commit
                cancelledState.eventSink(
                    UpdateImeComposition(
                        blockId = blockId,
                        offsetInBlock = 5,
                        composingText = "日本",
                    )
                )
                var newImeState = awaitItem()
                while (newImeState.imeComposition == null) {
                    newImeState = awaitItem()
                }

                newImeState.eventSink(
                    CommitImeComposition(
                        blockId = blockId,
                        offsetInBlock = 5,
                        text = "日本",
                    )
                )
                var committedState = awaitItem()
                while (committedState.text != "Base 日本" || committedState.imeComposition != null) {
                    committedState = awaitItem()
                }
                assertNull(committedState.imeComposition)
                assertEquals("Base 日本", committedState.text)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Slash command execution, block conversion, and Semantic Pill quad inspection") {
            val docRepo = TestDocumentRepository("Paragraph item")
            val screen = DocumentEditorScreen("root-1", "test-doc.md")
            val navigator = FakeNavigator(screen)

            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.blocks.isEmpty()) {
                    state = awaitItem()
                }
                val blockId = state.blocks.first().id

                // Open slash menu
                state.eventSink(OpenSlashMenu(blockId = blockId, offsetInBlock = 0))
                var menuState = awaitItem()
                while (menuState.slashMenu == null) {
                    menuState = awaitItem()
                }
                val slashMenu = menuState.slashMenu
                assertNotNull(slashMenu)
                assertTrue(slashMenu.items.isNotEmpty())

                // Filter query
                menuState.eventSink(UpdateSlashQuery("h1"))
                var filteredState = awaitItem()
                while (filteredState.slashMenu?.query != "h1") {
                    filteredState = awaitItem()
                }
                val filteredMenu = filteredState.slashMenu
                assertNotNull(filteredMenu)
                assertEquals(1, filteredMenu.items.size)

                // Execute Heading 1 item
                filteredState.eventSink(SelectSlashItem(filteredMenu.items.first()))
                var h1State = awaitItem()
                while (h1State.slashMenu != null || h1State.blocks.first().type !is BlockType.Heading) {
                    h1State = awaitItem()
                }
                assertNull(h1State.slashMenu)
                val firstBlock = h1State.blocks.first()
                assertTrue(firstBlock.type is BlockType.Heading)
                assertEquals(1, (firstBlock.type as BlockType.Heading).level)

                // Insert Semantic Pill via Slash Command
                val subjectItem = SlashMenuItem(
                    id = "subject",
                    title = "Subject Entity",
                    description = "Tag as subject entity",
                    icon = "{=}",
                    category = "Linked Data",
                    action = SlashAction.InsertSemanticPill(SpanStyleType.Subject("lava:entity/project-1"), "ProjectX"),
                )
                h1State.eventSink(SelectSlashItem(subjectItem))
                var pillState = awaitItem()
                while (pillState.quadInspector == null) {
                    pillState = awaitItem()
                }

                val inspector = pillState.quadInspector
                assertNotNull(inspector)
                assertEquals("ProjectX", inspector.textCarrier)
                assertTrue(inspector.emittedQuads.isNotEmpty())
                assertEquals(2, inspector.emittedQuads.size)

                // Close Quad Inspector
                pillState.eventSink(CloseQuadInspector)
                var closedQuadState = awaitItem()
                while (closedQuadState.quadInspector != null) {
                    closedQuadState = awaitItem()
                }
                assertNull(closedQuadState.quadInspector)

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("Collaborator Header Roster, Follow Mode soft detachment, and fragment navigation") {
            val docRepo = TestDocumentRepository("# Heading 1\nFirst paragraph\n## Heading 2\nSecond paragraph")
            val screen = DocumentEditorScreen("root-1", "test-doc.md", initialFragment = "heading-2")
            val navigator = FakeNavigator(screen)

            // Inject remote collaborator presence
            val now = Clock.System.now().toEpochMilliseconds()
            docRepo.setRemoteCarets(
                listOf(
                    PresenceCaret(
                        peerId = "peer-bob",
                        displayName = "Bob",
                        colorIndex = 2,
                        offset = 20,
                        lastActiveTimestamp = now,
                        pingLatencyMs = 42L,
                    )
                )
            )

            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = screen,
                navigator = navigator,
            )

            presenter.test {
                var state = awaitItem()
                while (!state.isLoaded || state.collaborators.isEmpty() || state.blocks.size < 4) {
                    state = awaitItem()
                }

                // Collaborator roster verification
                assertEquals(1, state.collaborators.size)
                val bob = state.collaborators.first()
                assertEquals("peer-bob", bob.peerId)
                assertEquals("Bob", bob.displayName)
                assertEquals(42L, bob.pingLatencyMs)
                assertEquals(1, state.scrollbarMarkers.size)

                // Follow mode activation
                state.eventSink(FollowCollaborator("peer-bob"))
                var followingState = awaitItem()
                while (followingState.followingPeerId != "peer-bob") {
                    followingState = awaitItem()
                }
                assertEquals("peer-bob", followingState.followingPeerId)
                assertTrue(followingState.collaborators.first().isFollowed)

                // Soft detachment on local typing
                followingState.eventSink(InsertText(offset = 0, text = "Local edit "))
                var detachedState = awaitItem()
                while (detachedState.followingPeerId != null) {
                    detachedState = awaitItem()
                }
                assertNull(detachedState.followingPeerId)

                // Presence density change
                detachedState.eventSink(SetPresenceDensity(PresenceDensity.DistractionFree))
                var densityState = awaitItem()
                while (densityState.presenceDensity != PresenceDensity.DistractionFree) {
                    densityState = awaitItem()
                }
                assertEquals(PresenceDensity.DistractionFree, densityState.presenceDensity)

                // Copy canonical URL and path alias
                densityState.eventSink(CopyCanonicalUrl(fragment = "heading-1"))
                var copiedState = awaitItem()
                while (copiedState.lastCopiedUrl == null) {
                    copiedState = awaitItem()
                }
                val copiedUrl = copiedState.lastCopiedUrl
                assertNotNull(copiedUrl)
                assertTrue(copiedUrl.contains("test-doc.md#heading-1"))

                cancelAndIgnoreRemainingEvents()
            }
        }

        test("propagates remote DocumentReplicator edits and late-connected PresenceChannel carets to mounted DocumentEditorPresenter") {
            val wsA = io.github.ptitjes.lava.core.TestLavaWorkspace(peerId = "peer-editor-a")
            val wsB = io.github.ptitjes.lava.core.TestLavaWorkspace(peerId = "peer-editor-b")
            try {
                val treeRepoA = wsA.treeRepository
                val docRepoA = wsA.documentRepository
                val syncRepoA = wsA.syncRepository
                val rootA = treeRepoA.createRoot("SharedRoot", rootId = "root-shared")
                treeRepoA.createDocRef(rootId = rootA.rootId, docId = "doc-live", name = "LiveDoc.md")

                val treeRepoB = wsB.treeRepository
                val docRepoB = wsB.documentRepository
                val syncRepoB = wsB.syncRepository
                treeRepoB.createRoot("SharedRoot", rootId = "root-shared")
                val handleB = docRepoB.acquireSession("root-shared", "doc-live")

                val screen = DocumentEditorScreen(rootId = "root-shared", docId = "doc-live")
                val navigator = FakeNavigator(screen)
                val presenter = DocumentEditorPresenter(
                    repository = docRepoA,
                    screen = screen,
                    navigator = navigator,
                )

                presenter.test {
                    var state = awaitItem()
                    while (!state.isLoaded || state.title != "LiveDoc.md") {
                        state = awaitItem()
                    }
                    assertEquals("LiveDoc.md", state.title)
                    assertEquals("", state.text)
                    assertTrue(state.remoteCarets.isEmpty())

                    // Connect room and channels AFTER DocumentEditorPresenter is already mounted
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
                        )
                    )
                    val roomB = roomFactory.join(
                        us.tractat.kuilt.core.InMemoryTag(
                            sessionName = "lava:root:root-shared",
                            roomKey = "root-shared",
                        )
                    )
                    syncRepoA.connectDocumentChannel(roomA, "doc-live")
                    syncRepoB.connectDocumentChannel(roomB, "doc-live")
                    syncRepoA.connectPresenceChannel(roomA, "doc-live")
                    val presB = syncRepoB.connectPresenceChannel(roomB, "doc-live")!!

                    try {
                        // Peer B types text and sets cursor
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

    testSuite("DocumentEditorUi Compose UI rendering and interactions") {
        test("renders document blocks and content") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val state = DocumentEditorScreen.State(
                docId = "roadmap.md",
                rootId = "root-1",
                title = "roadmap.md",
                text = "# Roadmap\nCollaborative CRDT Editor\n[ ] Review pull requests",
                blocks = listOf(
                    EditorBlock(id = "b1", type = BlockType.Heading(1), text = "Roadmap", docStartIndex = 0),
                    EditorBlock(id = "b2", type = BlockType.Paragraph, text = "Collaborative CRDT Editor", docStartIndex = 10),
                    EditorBlock(id = "b3", type = BlockType.ListItem(itemType = ListItemType.Task, checked = false), text = "Review pull requests", docStartIndex = 37),
                ),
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

                onNodeWithText("Roadmap").assertExists()
                onNodeWithText("Collaborative CRDT Editor").assertExists()
                onNodeWithText("Review pull requests").assertExists()
            }
        }

        test("displays floating formatting toolbar on selection and dispatches formatting events") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val state = DocumentEditorScreen.State(
                docId = "doc-1.md",
                rootId = "root-1",
                title = "doc-1.md",
                text = "Selected phrase in text",
                blocks = listOf(
                    EditorBlock(id = "b1", type = BlockType.Paragraph, text = "Selected phrase in text", docStartIndex = 0),
                ),
                selectionRange = 0..15,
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

                // Format buttons
                onNodeWithText("B").performClick()
                events.assertEvent(ToggleFormat(SpanStyleType.Bold, 0..15))

                onNodeWithText("I").performClick()
                events.assertEvents(
                    ToggleFormat(SpanStyleType.Bold, 0..15),
                    ToggleFormat(SpanStyleType.Italic, 0..15),
                )

                onNodeWithText("Tx").performClick()
                events.assertEvents(
                    ToggleFormat(SpanStyleType.Bold, 0..15),
                    ToggleFormat(SpanStyleType.Italic, 0..15),
                    ClearFormatting(0..15),
                )
            }
        }

        test("displays slash command menu and dispatches command selection") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val slashItems = listOf(
                SlashMenuItem("h1", "Heading 1", "Large heading", "H1", "Headings", SlashAction.ChangeBlockType(BlockType.Heading(1))),
                SlashMenuItem("bullet", "Bullet List", "Unordered list", "•", "Lists", SlashAction.ChangeBlockType(BlockType.ListItem(ListItemType.Bullet))),
            )
            val state = DocumentEditorScreen.State(
                docId = "doc-1.md",
                rootId = "root-1",
                title = "doc-1.md",
                text = "/",
                blocks = listOf(
                    EditorBlock(id = "b1", type = BlockType.Paragraph, text = "/", docStartIndex = 0),
                ),
                slashMenu = SlashMenuState(
                    blockId = "b1",
                    triggerOffsetInBlock = 0,
                    query = "",
                    selectedIndex = 0,
                    items = slashItems,
                ),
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

                onNodeWithText("Heading 1").performClick()
                events.assertEvent(SelectSlashItem(slashItems.first()))
            }
        }

        test("displays Quad Inspector and dispatches close event") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val state = DocumentEditorScreen.State(
                docId = "doc-1.md",
                rootId = "root-1",
                title = "doc-1.md",
                text = "TargetEntity",
                blocks = listOf(
                    EditorBlock(id = "b1", type = BlockType.Paragraph, text = "TargetEntity", docStartIndex = 0),
                ),
                quadInspector = QuadInspectorState(
                    spanId = "span-1",
                    blockId = "b1",
                    style = SpanStyleType.Subject("lava:Doc"),
                    textCarrier = "TargetEntity",
                    emittedQuads = listOf(
                        QuadPreview(
                            subject = "lava:Doc",
                            predicate = "rdf:type",
                            obj = "schema:Article",
                            graph = "urn:lava:graph",
                        ),
                    ),
                ),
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

                onNodeWithText("Linked Data Inspector").assertExists()
                onNodeWithText("TargetEntity").assertExists()

                onNodeWithText("✕").performClick()
                events.assertEvent(CloseQuadInspector)
            }
        }

        test("displays collaborator roster and dispatches follow and jump intents") {
            val events = TestEventSink<DocumentEditorScreen.Event>()
            val bob = CollaboratorRosterItem(
                peerId = "peer-bob",
                displayName = "Bob",
                colorSlot = 2,
                pingLatencyMs = 28L,
                isFollowed = false,
            )
            val state = DocumentEditorScreen.State(
                docId = "doc-1.md",
                rootId = "root-1",
                title = "doc-1.md",
                text = "Collab text",
                blocks = listOf(
                    EditorBlock(id = "b1", type = BlockType.Paragraph, text = "Collab text", docStartIndex = 0),
                ),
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
        }
    }
}
