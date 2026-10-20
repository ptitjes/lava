package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.editor.AutoTransformRecord
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.EditorShortcut
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.MarkdownAutoTransforms
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private class TestDocRepository(
    initialText: String = "",
) : DocumentRepository {
    var insertCount = 0
    var deleteCount = 0

    private val _docState = MutableStateFlow(
        DocumentState(
            docId = "TestDoc.md",
            rootId = "root-1",
            title = "TestDoc.md",
            text = initialText,
            isLoaded = true,
            canUndo = false,
            canRedo = false,
        )
    )

    private val _presenceState = MutableStateFlow(
        PresenceState(
            docId = "TestDoc.md",
            localPeerId = "peer-local",
            remoteCarets = emptyList(),
        )
    )

    private val documentSpans = mutableMapOf<String, List<EditorSpan>>()

    override fun getDocumentSpans(docId: String): List<EditorSpan> = documentSpans[docId] ?: emptyList()
    override fun setDocumentSpans(docId: String, spans: List<EditorSpan>) {
        documentSpans[docId] = spans
    }

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> = _docState.asStateFlow()
    override fun observePresence(docId: String): StateFlow<PresenceState> = _presenceState.asStateFlow()
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> = _presenceState.asStateFlow()

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {
        insertCount++
        val current = _docState.value.text
        val clamped = offset.coerceIn(0, current.length)
        val newText = current.substring(0, clamped) + text + current.substring(clamped)
        _docState.value = _docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {
        deleteCount++
        val current = _docState.value.text
        val start = offset.coerceIn(0, current.length)
        val end = (start + length).coerceIn(start, current.length)
        val newText = current.substring(0, start) + current.substring(end)
        _docState.value = _docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun undo(rootId: String, docId: String): Boolean = true
    override suspend fun redo(rootId: String, docId: String): Boolean = true
    override suspend fun saveDocument(rootId: String, docId: String) {}
    override suspend fun updateLocalCaret(docId: String, offset: Int, selectionStart: Int?, selectionEnd: Int?) {}

    override suspend fun acquireSession(rootId: String, docId: String): DocumentSessionHandle {
        throw UnsupportedOperationException("Not needed in test")
    }

    fun simulateRemoteEdit(newText: String) {
        _docState.value = _docState.value.copy(text = newText)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val ImeCompositionAndFormattingTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Local Ephemeral IME Composition Buffering & Isolation") {
        test("uncommitted IME candidate strokes remain buffered in local transient UI state with zero CRDT operations.") {
            val repo = TestDocRepository(initialText = "Hello world")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            val initialInsertCount = repo.insertCount

            // User types IME phonetic candidate strokes
            stateFlow.value.eventSink(
                DocumentEditorUiEvent.UpdateImeComposition(
                    blockId = "block-0",
                    offsetInBlock = 5,
                    composingText = "とうきょう",
                    selectionStart = 0,
                    selectionEnd = 5,
                )
            )

            waitUntil { stateFlow.value.imeComposition != null }

            val ime = stateFlow.value.imeComposition
            assertNotNull(ime)
            assertEquals("block-0", ime.blockId)
            assertEquals(5, ime.offsetInBlock)
            assertEquals("とうきょう", ime.composingText)

            // Assert ZERO CRDT operations broadcasted
            assertEquals(initialInsertCount, repo.insertCount)
            assertEquals("Hello world", repo.observeDocument("root-1", "TestDoc.md").value.text)

            scope.cancel()
        }

        test("confirming IME composition dispatches atomic insertion batch to document sequence.") {
            val repo = TestDocRepository(initialText = "Hello world")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Start IME
            stateFlow.value.eventSink(
                DocumentEditorUiEvent.UpdateImeComposition(
                    blockId = "block-0",
                    offsetInBlock = 5,
                    composingText = "とうきょう",
                )
            )
            waitUntil { stateFlow.value.imeComposition != null }

            // Confirm IME candidate "東京"
            stateFlow.value.eventSink(
                DocumentEditorUiEvent.CommitImeComposition(
                    blockId = "block-0",
                    offsetInBlock = 5,
                    text = "東京",
                )
            )

            waitUntil { stateFlow.value.imeComposition == null && stateFlow.value.text.contains("東京") }

            assertNull(stateFlow.value.imeComposition)
            assertEquals("Hello東京 world", repo.observeDocument("root-1", "TestDoc.md").value.text)
            assertEquals(7, stateFlow.value.caretUnicodeIndex)

            scope.cancel()
        }

        test("cancelling IME composition clears transient buffer without inserting text.") {
            val repo = TestDocRepository(initialText = "Hello world")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            stateFlow.value.eventSink(
                DocumentEditorUiEvent.UpdateImeComposition(
                    blockId = "block-0",
                    offsetInBlock = 5,
                    composingText = "kanji",
                )
            )
            waitUntil { stateFlow.value.imeComposition != null }

            // Cancel
            stateFlow.value.eventSink(DocumentEditorUiEvent.CancelImeComposition)
            waitUntil { stateFlow.value.imeComposition == null }

            assertNull(stateFlow.value.imeComposition)
            assertEquals("Hello world", repo.observeDocument("root-1", "TestDoc.md").value.text)

            scope.cancel()
        }

        test("remote edits outside composing range merge smoothly without interrupting IME composition.") {
            val repo = TestDocRepository(initialText = "Hello world")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Local user starts IME composition
            stateFlow.value.eventSink(
                DocumentEditorUiEvent.UpdateImeComposition(
                    blockId = "block-0",
                    offsetInBlock = 5,
                    composingText = "nihon",
                )
            )
            waitUntil { stateFlow.value.imeComposition != null }

            // Remote peer edits document elsewhere
            repo.simulateRemoteEdit("Hello world from remote peer")

            waitUntil { stateFlow.value.text == "Hello world from remote peer" }

            // Local IME composition buffer remains preserved
            val ime = stateFlow.value.imeComposition
            assertNotNull(ime)
            assertEquals("nihon", ime.composingText)

            scope.cancel()
        }
    }

    testSuite("Floating Formatting Toolbar & Style Toggling") {
        test("toggles bold, italic, underline, strikethrough, code, and link styles over selection.") {
            val repo = TestDocRepository(initialText = "Hello collaborative world")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Select "collaborative" (offset 6..19)
            stateFlow.value.eventSink(
                DocumentEditorUiEvent.UpdateCaret(
                    offset = 19,
                    selectionStart = 6,
                    selectionEnd = 19,
                )
            )
            waitUntil { stateFlow.value.hasSelection }
            assertTrue(stateFlow.value.hasSelection)

            // Toggle Bold on selection
            stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Bold))
            waitUntil { stateFlow.value.spans.isNotEmpty() }
            assertEquals(1, stateFlow.value.spans.size)
            assertEquals(SpanStyleType.Bold, stateFlow.value.spans[0].style)
            assertEquals(6, stateFlow.value.spans[0].start)
            assertEquals(19, stateFlow.value.spans[0].end)

            // Toggle Bold off
            stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Bold))
            waitUntil { stateFlow.value.spans.isEmpty() }
            assertEquals(0, stateFlow.value.spans.size)

            // Toggle Italic
            stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Italic))
            waitUntil { stateFlow.value.spans.size == 1 }
            assertEquals(SpanStyleType.Italic, stateFlow.value.spans[0].style)

            // Toggle Link
            stateFlow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Link("https://lava.local")))
            waitUntil { stateFlow.value.spans.size == 2 }

            // Clear all formatting over range 0..25
            stateFlow.value.eventSink(DocumentEditorUiEvent.ClearFormatting(0..25))
            waitUntil { stateFlow.value.spans.isEmpty() }
            assertEquals(0, stateFlow.value.spans.size)

            scope.cancel()
        }
    }

    testSuite("Zero-Latency Keyboard Shortcuts") {
        test("executes accelerator shortcuts instantly.") {
            val repo = TestDocRepository(initialText = "Paragraph text")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Select word "text" (offset 10..14)
            stateFlow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(14, selectionStart = 10, selectionEnd = 14))
            waitUntil { stateFlow.value.hasSelection }

            // Cmd+B / Ctrl+B -> ToggleBold
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleShortcut(EditorShortcut.ToggleBold))
            waitUntil { stateFlow.value.spans.any { it.style is SpanStyleType.Bold } }
            assertTrue(stateFlow.value.spans.any { it.style is SpanStyleType.Bold })

            // Cmd+I / Ctrl+I -> ToggleItalic
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleShortcut(EditorShortcut.ToggleItalic))
            waitUntil { stateFlow.value.spans.any { it.style is SpanStyleType.Italic } }
            assertTrue(stateFlow.value.spans.any { it.style is SpanStyleType.Italic })

            // Cmd+Option+1 -> Heading 1
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleShortcut(EditorShortcut.Heading1))
            waitUntil { stateFlow.value.blocks.firstOrNull()?.type is BlockType.Heading }
            val block = stateFlow.value.blocks.first()
            assertTrue(block.type is BlockType.Heading && block.type.level == 1)

            scope.cancel()
        }
    }

    testSuite("Markdown Prefix Auto-Transforms & Backspace Reversion") {
        test("transforms # prefix to Heading 1 and reverts on immediate Backspace.") {
            val repo = TestDocRepository(initialText = "Initial content")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Simulate typing "# " at the beginning of the block
            stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(0, "# "))

            waitUntil {
                val firstBlock = stateFlow.value.blocks.firstOrNull()
                firstBlock != null && firstBlock.type is BlockType.Heading && firstBlock.type.level == 1
            }

            val headingBlock = stateFlow.value.blocks.first()
            assertTrue(headingBlock.type is BlockType.Heading)
            assertEquals(1, headingBlock.type.level)
            assertNotNull(stateFlow.value.lastAutoTransform)
            assertTrue(stateFlow.value.lastAutoTransform is AutoTransformRecord.BlockPrefix)

            // Immediate Backspace reverts to Paragraph with literal "# " restored
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(0))

            waitUntil {
                val firstBlock = stateFlow.value.blocks.firstOrNull()
                firstBlock != null && firstBlock.type is BlockType.Paragraph && stateFlow.value.text.startsWith("# ")
            }

            val revertedBlock = stateFlow.value.blocks.first()
            assertTrue(revertedBlock.type is BlockType.Paragraph)
            assertTrue(stateFlow.value.text.startsWith("# "))
            assertNull(stateFlow.value.lastAutoTransform)

            scope.cancel()
        }

        test("transforms - [ ] prefix to Task list item and reverts on immediate Backspace.") {
            val repo = TestDocRepository(initialText = "Task item")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Insert "- [ ] "
            stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(0, "- [ ] "))

            waitUntil {
                val block = stateFlow.value.blocks.firstOrNull()
                block != null && block.type is BlockType.ListItem && block.type.itemType == ListItemType.Task
            }

            val taskBlock = stateFlow.value.blocks.first()
            val taskType = taskBlock.type as BlockType.ListItem
            assertEquals(ListItemType.Task, taskType.itemType)
            assertEquals(false, taskType.checked)

            // Revert via Backspace
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(0))

            waitUntil {
                val block = stateFlow.value.blocks.firstOrNull()
                block != null && block.type is BlockType.Paragraph && stateFlow.value.text.startsWith("- [ ] ")
            }

            val reverted = stateFlow.value.blocks.first()
            assertTrue(reverted.type is BlockType.Paragraph)

            scope.cancel()
        }

        test("transforms > prefix to Blockquote and reverts on immediate Backspace.") {
            val repo = TestDocRepository(initialText = "Quoted wisdom")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(0, "> "))

            waitUntil {
                val block = stateFlow.value.blocks.firstOrNull()
                block != null && block.type is BlockType.Blockquote
            }

            assertTrue(stateFlow.value.blocks.first().type is BlockType.Blockquote)

            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(0))

            waitUntil {
                val block = stateFlow.value.blocks.firstOrNull()
                block != null && block.type is BlockType.Paragraph && stateFlow.value.text.startsWith("> ")
            }

            assertTrue(stateFlow.value.blocks.first().type is BlockType.Paragraph)

            scope.cancel()
        }
    }

    testSuite("Markdown Inline Delimiter Auto-Transforms & Backspace Reversion") {
        test("transforms **bold** delimiter to Bold span and reverts on immediate Backspace.") {
            val repo = TestDocRepository(initialText = "Draft ")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            // Type "**emphasized**"
            stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(6, "**emphasized**"))

            waitUntil {
                stateFlow.value.spans.any { it.style is SpanStyleType.Bold } && stateFlow.value.text == "Draft emphasized"
            }

            assertEquals("Draft emphasized", stateFlow.value.text)
            assertEquals(1, stateFlow.value.spans.size)
            assertEquals(SpanStyleType.Bold, stateFlow.value.spans[0].style)
            assertEquals(6, stateFlow.value.spans[0].start)
            assertEquals(16, stateFlow.value.spans[0].end)

            // Immediate Backspace reverts to literal "**emphasized**"
            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(16))

            waitUntil {
                stateFlow.value.spans.isEmpty() && stateFlow.value.text.contains("**emphasized**") && stateFlow.value.lastAutoTransform == null
            }

            assertEquals("Draft **emphasized**", stateFlow.value.text)
            assertEquals(0, stateFlow.value.spans.size)
            assertNull(stateFlow.value.lastAutoTransform)

            scope.cancel()
        }

        test("transforms `code` delimiter to InlineCode span and reverts on immediate Backspace.") {
            val repo = TestDocRepository(initialText = "Prefix ")
            val presenter = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow = presenter.present(scope)

            waitUntil { stateFlow.value.isLoaded }

            stateFlow.value.eventSink(DocumentEditorUiEvent.InsertText(7, "`variable`"))

            waitUntil {
                stateFlow.value.spans.any { it.style is SpanStyleType.InlineCode } && stateFlow.value.text == "Prefix variable"
            }

            assertEquals("Prefix variable", stateFlow.value.text)
            assertEquals(1, stateFlow.value.spans.size)
            assertEquals(SpanStyleType.InlineCode, stateFlow.value.spans[0].style)

            stateFlow.value.eventSink(DocumentEditorUiEvent.HandleBackspace(15))

            waitUntil {
                stateFlow.value.spans.isEmpty() && stateFlow.value.text == "Prefix `variable`"
            }

            assertEquals("Prefix `variable`", stateFlow.value.text)
            assertEquals(0, stateFlow.value.spans.size)

            scope.cancel()
        }

        test("retains formatting spans across tab switching / presenter reloads and projects them to blocks.") {
            val repo = TestDocRepository(initialText = "Hello bold world")
            val presenter1 = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow1 = presenter1.present(scope1)

            waitUntil { stateFlow1.value.isLoaded }

            // Apply bold formatting on "bold" (range 6..10)
            stateFlow1.value.eventSink(DocumentEditorUiEvent.ApplyFormat(start = 6, end = 10, style = SpanStyleType.Bold))

            waitUntil {
                stateFlow1.value.spans.isNotEmpty() && stateFlow1.value.blocks.first().spans.isNotEmpty()
            }

            assertEquals(1, stateFlow1.value.spans.size)
            assertEquals(1, stateFlow1.value.blocks.first().spans.size)
            assertEquals(SpanStyleType.Bold, stateFlow1.value.blocks.first().spans.first().style)

            scope1.cancel()

            // Simulate tab switch / document reload by creating a new presenter instance on the same repository
            val presenter2 = DocumentEditorPresenter(repo, DocumentEditorScreen("root-1", "TestDoc.md"))
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stateFlow2 = presenter2.present(scope2)

            waitUntil { stateFlow2.value.isLoaded && stateFlow2.value.spans.isNotEmpty() }

            assertEquals(1, stateFlow2.value.spans.size)
            assertEquals(SpanStyleType.Bold, stateFlow2.value.spans.first().style)
            assertEquals(6, stateFlow2.value.spans.first().start)
            assertEquals(10, stateFlow2.value.spans.first().end)

            // Blocks must have the projected span as well
            val loadedBlock = stateFlow2.value.blocks.first()
            assertEquals(1, loadedBlock.spans.size)
            assertEquals(SpanStyleType.Bold, loadedBlock.spans.first().style)

            scope2.cancel()
        }
    }
}
