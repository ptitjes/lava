package io.github.ptitjes.lava.editor

import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.TestEventSink
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.EditorShortcut
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SlashAction
import io.github.ptitjes.lava.core.editor.SlashMenuItem
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorPresenter
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorScreen
import io.github.ptitjes.lava.ui.screens.editor.DocumentEditorUiEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
                state.eventSink(DocumentEditorUiEvent.InsertText(offset = 5, text = " Collaborative"))
                var insertedState = awaitItem()
                while (insertedState.text != "Hello Collaborative World") {
                    insertedState = awaitItem()
                }
                assertEquals("Hello Collaborative World", insertedState.text)

                // Delete text
                insertedState.eventSink(DocumentEditorUiEvent.DeleteText(offset = 5, length = 14))
                var deletedState = awaitItem()
                while (deletedState.text != "Hello World") {
                    deletedState = awaitItem()
                }
                assertEquals("Hello World", deletedState.text)

                // Undo
                deletedState.eventSink(DocumentEditorUiEvent.Undo)
                var undoneState = awaitItem()
                while (undoneState.text != "Hello Collaborative World") {
                    undoneState = awaitItem()
                }
                assertEquals("Hello Collaborative World", undoneState.text)

                // Redo
                undoneState.eventSink(DocumentEditorUiEvent.Redo)
                var redoneState = awaitItem()
                while (redoneState.text != "Hello World") {
                    redoneState = awaitItem()
                }
                assertEquals("Hello World", redoneState.text)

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
                state.eventSink(DocumentEditorUiEvent.UpdateCaret(offset = 10, selectionStart = 0, selectionEnd = 9))
                var caretState = awaitItem()
                while (caretState.selectionRange != 0..9) {
                    caretState = awaitItem()
                }
                assertEquals(10, caretState.caretUnicodeIndex)
                assertEquals(0..9, caretState.selectionRange)
                assertTrue(caretState.hasSelection)

                // Apply Bold formatting
                caretState.eventSink(DocumentEditorUiEvent.ApplyFormat(start = 0, end = 9, style = SpanStyleType.Bold))
                var boldState = awaitItem()
                while (boldState.spans.none { it.style is SpanStyleType.Bold }) {
                    boldState = awaitItem()
                }
                assertEquals(1, boldState.spans.size)
                assertEquals(SpanStyleType.Bold, boldState.spans.first().style)

                // Toggle Italic
                boldState.eventSink(DocumentEditorUiEvent.ToggleFormat(style = SpanStyleType.Italic, range = 10..14))
                var italicState = awaitItem()
                while (italicState.spans.none { it.style is SpanStyleType.Italic }) {
                    italicState = awaitItem()
                }
                assertEquals(2, italicState.spans.size)

                // Clear Formatting in range 0..9
                italicState.eventSink(DocumentEditorUiEvent.ClearFormatting(range = 0..9))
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
                    DocumentEditorUiEvent.UpdateImeComposition(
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
                imeState.eventSink(DocumentEditorUiEvent.CancelImeComposition)
                var cancelledState = awaitItem()
                while (cancelledState.imeComposition != null) {
                    cancelledState = awaitItem()
                }
                assertNull(cancelledState.imeComposition)
                assertEquals("Base ", cancelledState.text)

                // Update IME and Commit
                cancelledState.eventSink(
                    DocumentEditorUiEvent.UpdateImeComposition(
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
                    DocumentEditorUiEvent.CommitImeComposition(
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
                state.eventSink(DocumentEditorUiEvent.OpenSlashMenu(blockId = blockId, offsetInBlock = 0))
                var menuState = awaitItem()
                while (menuState.slashMenu == null) {
                    menuState = awaitItem()
                }
                val slashMenu = menuState.slashMenu
                assertNotNull(slashMenu)
                assertTrue(slashMenu.items.isNotEmpty())

                // Filter query
                menuState.eventSink(DocumentEditorUiEvent.UpdateSlashQuery("h1"))
                var filteredState = awaitItem()
                while (filteredState.slashMenu?.query != "h1") {
                    filteredState = awaitItem()
                }
                val filteredMenu = filteredState.slashMenu
                assertNotNull(filteredMenu)
                assertEquals(1, filteredMenu.items.size)

                // Execute Heading 1 item
                filteredState.eventSink(DocumentEditorUiEvent.SelectSlashItem(filteredMenu.items.first()))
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
                h1State.eventSink(DocumentEditorUiEvent.SelectSlashItem(subjectItem))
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
                pillState.eventSink(DocumentEditorUiEvent.CloseQuadInspector)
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
                state.eventSink(DocumentEditorUiEvent.FollowCollaborator("peer-bob"))
                var followingState = awaitItem()
                while (followingState.followingPeerId != "peer-bob") {
                    followingState = awaitItem()
                }
                assertEquals("peer-bob", followingState.followingPeerId)
                assertTrue(followingState.collaborators.first().isFollowed)

                // Soft detachment on local typing
                followingState.eventSink(DocumentEditorUiEvent.InsertText(offset = 0, text = "Local edit "))
                var detachedState = awaitItem()
                while (detachedState.followingPeerId != null) {
                    detachedState = awaitItem()
                }
                assertNull(detachedState.followingPeerId)

                // Presence density change
                detachedState.eventSink(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.DistractionFree))
                var densityState = awaitItem()
                while (densityState.presenceDensity != PresenceDensity.DistractionFree) {
                    densityState = awaitItem()
                }
                assertEquals(PresenceDensity.DistractionFree, densityState.presenceDensity)

                // Copy canonical URL and path alias
                densityState.eventSink(DocumentEditorUiEvent.CopyCanonicalUrl(fragment = "heading-1"))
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
    }

    testSuite("DocumentEditorUi Event Sink validation") {
        test("dispatches UI events for shortcuts, presence toggles, and formatting") {
            val events = TestEventSink<DocumentEditorUiEvent>()

            events.invoke(DocumentEditorUiEvent.HandleShortcut(EditorShortcut.ToggleBold))
            events.invoke(DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.SubtleGutter))
            events.invoke(DocumentEditorUiEvent.ToggleIncognito(true))
            events.invoke(DocumentEditorUiEvent.ToggleTaskItem("block-1"))

            events.assertEvents(
                DocumentEditorUiEvent.HandleShortcut(EditorShortcut.ToggleBold),
                DocumentEditorUiEvent.SetPresenceDensity(PresenceDensity.SubtleGutter),
                DocumentEditorUiEvent.ToggleIncognito(true),
                DocumentEditorUiEvent.ToggleTaskItem("block-1"),
            )
        }
    }
}
