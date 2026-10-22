package io.github.ptitjes.lava

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.DocumentEditorPresenter
import io.github.ptitjes.lava.core.circuit.DocumentEditorScreen
import io.github.ptitjes.lava.core.circuit.DocumentEditorUiEvent
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.session.DocumentSessionHandle
import io.github.ptitjes.lava.oldui.editor.computeBlockTextEditDiff
import io.github.ptitjes.lava.oldui.editor.syncBlockSelection
import io.github.ptitjes.lava.oldui.editor.syncBlockTextFieldValue
import io.github.ptitjes.lava.ui.theme.LavaColors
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private class FakeDocumentRepository(
    initialText: String = "",
) : DocumentRepository {
    private val _docState = MutableStateFlow(
        DocumentState(
            docId = "Doc1.md",
            rootId = "root-ed-1",
            title = "Doc1.md",
            text = initialText,
            isLoaded = true,
            canUndo = false,
            canRedo = false,
        )
    )

    private val _presenceState = MutableStateFlow(
        PresenceState(
            docId = "Doc1.md",
            localPeerId = "peer-local",
            remoteCarets = listOf(
                PresenceCaret(
                    peerId = "peer-remote-1",
                    displayName = "Alice",
                    offset = 5,
                    colorIndex = 1,
                )
            ),
        )
    )

    override fun observeDocument(rootId: String, docId: String): StateFlow<DocumentState> = _docState.asStateFlow()
    override fun observePresence(docId: String): StateFlow<PresenceState> = _presenceState.asStateFlow()
    override fun observePresenceFramePaced(docId: String, frameDurationMs: Long): Flow<PresenceState> = _presenceState.asStateFlow()

    override suspend fun insertText(rootId: String, docId: String, offset: Int, text: String) {
        val current = _docState.value.text
        val clamped = offset.coerceIn(0, current.length)
        val newText = current.substring(0, clamped) + text + current.substring(clamped)
        _docState.value = _docState.value.copy(text = newText, canUndo = true)
    }

    override suspend fun deleteText(rootId: String, docId: String, offset: Int, length: Int) {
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
        throw UnsupportedOperationException("Not needed in fake")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val DocumentEditorUiTest by testSuite {

    suspend fun waitUntil(timeoutMs: Long = 10000, condition: () -> Boolean) {
        val mark = TimeSource.Monotonic.markNow()
        while (mark.elapsedNow().inWholeMilliseconds < timeoutMs) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    testSuite("Document Editor Presenter UI Interaction & Block Virtualization") {
        test("loads document, decomposes blocks reactively, and handles dual-coordinate typing.") {
            val docRepo = FakeDocumentRepository()
            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = DocumentEditorScreen("root-ed-1", "Doc1.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.isLoaded }

            // Insert initial markdown content with Heading, Paragraph, and Task
            val initialDoc = "# Project Plan\nDrafting specification\n- [ ] Review architecture"
            flow.value.eventSink(DocumentEditorUiEvent.InsertText(0, initialDoc))

            waitUntil { flow.value.blocks.size >= 3 && flow.value.text == initialDoc }

            assertEquals(3, flow.value.blocks.size)
            assertTrue(flow.value.blocks[0].type is BlockType.Heading)
            assertEquals("Project Plan", flow.value.blocks[0].text)

            assertTrue(flow.value.blocks[1].type is BlockType.Paragraph)
            assertEquals("Drafting specification", flow.value.blocks[1].text)

            assertTrue(flow.value.blocks[2].type is BlockType.ListItem)
            val taskItem = flow.value.blocks[2].type as BlockType.ListItem
            assertEquals(ListItemType.Task, taskItem.itemType)
            assertEquals(false, taskItem.checked)

            // Update Caret position to offset 15 (inside paragraph)
            flow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(15))
            waitUntil { flow.value.caretUnicodeIndex == 15 }
            assertEquals(15, flow.value.caretUnicodeIndex)
            assertEquals(flow.value.blocks[1].id, flow.value.activeBlockId)

            // Apply Bold format span
            flow.value.eventSink(
                DocumentEditorUiEvent.ApplyFormat(
                    start = 15,
                    end = 23,
                    style = SpanStyleType.Bold,
                )
            )
            waitUntil { flow.value.spans.isNotEmpty() }
            assertEquals(1, flow.value.spans.size)
            assertEquals(SpanStyleType.Bold, flow.value.spans[0].style)

            // Toggle task item checkbox
            val taskId = flow.value.blocks[2].id
            flow.value.eventSink(DocumentEditorUiEvent.ToggleTaskItem(taskId))
            waitUntil {
                val block = flow.value.blocks.firstOrNull { it.id == taskId }
                block != null && (block.type as? BlockType.ListItem)?.checked == true
            }

            // Verify task was checked
            val updatedTaskBlock = flow.value.blocks.first { it.id == taskId }
            assertEquals(true, (updatedTaskBlock.type as BlockType.ListItem).checked)

            // Test floating selection toolbar trigger
            flow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(20, selectionStart = 15, selectionEnd = 20))
            waitUntil { flow.value.hasSelection }
            assertTrue(flow.value.hasSelection)
            assertEquals(15..20, flow.value.selectionRange)

            // Toggle format via floating toolbar action
            flow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Italic))
            waitUntil { flow.value.spans.any { it.style is SpanStyleType.Italic } }
            assertTrue(flow.value.spans.any { it.style is SpanStyleType.Italic })

            // Test IME transient composition in UI state
            flow.value.eventSink(
                DocumentEditorUiEvent.UpdateImeComposition(
                    blockId = flow.value.blocks[1].id,
                    offsetInBlock = 5,
                    composingText = "かんじ",
                    selectionStart = 0,
                    selectionEnd = 3,
                )
            )
            waitUntil { flow.value.imeComposition != null }
            val ime = flow.value.imeComposition
            assertNotNull(ime)
            assertEquals("かんじ", ime.composingText)
            assertEquals(0..3, ime.selectionRange)

            // Commit IME
            flow.value.eventSink(
                DocumentEditorUiEvent.CommitImeComposition(
                    blockId = flow.value.blocks[1].id,
                    offsetInBlock = 5,
                    text = "漢字",
                )
            )
            waitUntil { flow.value.imeComposition == null }
            assertNull(flow.value.imeComposition)

            // Test bold formatting on word in Heading ("Project", offset 2..9 in doc, 0..7 in heading block)
            flow.value.eventSink(DocumentEditorUiEvent.UpdateCaret(9, selectionStart = 2, selectionEnd = 9))
            waitUntil { flow.value.hasSelection }
            flow.value.eventSink(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Bold))
            waitUntil { flow.value.blocks[0].spans.any { it.style is SpanStyleType.Bold } }
            val headingSpan = flow.value.blocks[0].spans.first { it.style is SpanStyleType.Bold }
            assertEquals(0, headingSpan.start)
            assertEquals(7, headingSpan.end)

            scope.cancel()
        }

        test("preserves exact caret position when inserting text in the middle of existing block text.") {
            val pending = mutableListOf<String>()
            var lastBlockText = "Welcome to Lava"
            var tfv = TextFieldValue(text = "Welcome to Lava", selection = TextRange(7))

            // Simulate user typing 'X' at index 7 ("Welcome| to Lava" -> "WelcomeX| to Lava")
            val typed1 = TextFieldValue(text = "WelcomeX to Lava", selection = TextRange(8))
            val diff1 = computeBlockTextEditDiff(tfv, typed1)
            assertEquals(7, diff1.offsetInBlock)
            assertEquals(0, diff1.deletedLength)
            assertEquals("X", diff1.insertedText)

            tfv = typed1
            pending.add(typed1.text)

            // Immediate recomposition before presenter updates block.text (block.text is still "Welcome to Lava")
            tfv = syncBlockTextFieldValue(
                currentValue = tfv,
                newBlockText = "Welcome to Lava",
                lastBlockText = lastBlockText,
                pendingLocalTexts = pending,
            )
            assertEquals("WelcomeX to Lava", tfv.text)
            assertEquals(TextRange(8), tfv.selection)

            // Presenter catches up with "WelcomeX to Lava": caret must remain at 8 (not double-increment to 9)
            tfv = syncBlockTextFieldValue(
                currentValue = tfv,
                newBlockText = "WelcomeX to Lava",
                lastBlockText = lastBlockText,
                pendingLocalTexts = pending,
            )
            lastBlockText = "WelcomeX to Lava"
            assertEquals("WelcomeX to Lava", tfv.text)
            assertEquals(TextRange(8), tfv.selection)
            assertTrue(pending.isEmpty())

            // Simulate inserting a duplicate character in the middle of "Hello" at index 2 ("He|llo" -> "Hel|llo")
            val helloOld = TextFieldValue(text = "Hello", selection = TextRange(2))
            val helloNew = TextFieldValue(text = "Helllo", selection = TextRange(3))
            val dupDiff = computeBlockTextEditDiff(helloOld, helloNew)
            assertEquals(2, dupDiff.offsetInBlock)
            assertEquals(0, dupDiff.deletedLength)
            assertEquals("l", dupDiff.insertedText)

            // Simulate Backspace in the middle of "Hello" at index 3 ("Hel|lo" -> "He|lo")
            val bsOld = TextFieldValue(text = "Hello", selection = TextRange(3))
            val bsNew = TextFieldValue(text = "Helo", selection = TextRange(2))
            val bsDiff = computeBlockTextEditDiff(bsOld, bsNew)
            assertEquals(2, bsDiff.offsetInBlock)
            assertEquals(1, bsDiff.deletedLength)
            assertEquals("", bsDiff.insertedText)
        }

        test("applies distinct font weight for bold spans in heading vs paragraph blocks.") {
            val colors = LavaColors.Light
            val headingBlock = io.github.ptitjes.lava.core.editor.EditorBlock(
                id = "h1",
                type = BlockType.Heading(1),
                text = "Welcome to Lava",
                spans = listOf(
                    io.github.ptitjes.lava.core.editor.EditorSpan(
                        spanId = "s1",
                        start = 0,
                        end = 7,
                        style = SpanStyleType.Bold,
                    )
                ),
            )
            val headingAnnotated = io.github.ptitjes.lava.oldui.editor.buildAnnotatedBlockText(headingBlock, colors)
            val headingSpanStyles = headingAnnotated.spanStyles
            assertEquals(1, headingSpanStyles.size)
            assertEquals(androidx.compose.ui.text.font.FontWeight.Black, headingSpanStyles[0].item.fontWeight)

            val paraBlock = io.github.ptitjes.lava.core.editor.EditorBlock(
                id = "p1",
                type = BlockType.Paragraph,
                text = "Welcome to Lava",
                spans = listOf(
                    io.github.ptitjes.lava.core.editor.EditorSpan(
                        spanId = "s2",
                        start = 0,
                        end = 7,
                        style = SpanStyleType.Bold,
                    )
                ),
            )
            val paraAnnotated = io.github.ptitjes.lava.oldui.editor.buildAnnotatedBlockText(paraBlock, colors)
            val paraSpanStyles = paraAnnotated.spanStyles
            assertEquals(1, paraSpanStyles.size)
            assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, paraSpanStyles[0].item.fontWeight)
        }

        test("syncBlockSelection synchronizes document selection range with local text range and clears stale selections.") {
            // Active block with selection intersecting the block (base offset = 10, length = 15)
            val sel1 = syncBlockSelection(
                currentSelection = TextRange(0),
                blockTextLength = 15,
                baseOffset = 10,
                selectionRange = 12..18,
                isActiveBlock = true,
            )
            assertEquals(TextRange(2, 8), sel1)

            // Selection cleared in document state: local un-collapsed selection collapses to end
            val sel2 = syncBlockSelection(
                currentSelection = TextRange(2, 8),
                blockTextLength = 15,
                baseOffset = 10,
                selectionRange = null,
                isActiveBlock = true,
            )
            assertEquals(TextRange(8, 8), sel2)

            // Inactive block does not update to another block's selection
            val sel3 = syncBlockSelection(
                currentSelection = TextRange(5, 5),
                blockTextLength = 15,
                baseOffset = 10,
                selectionRange = 30..40,
                isActiveBlock = false,
            )
            assertEquals(TextRange(5, 5), sel3)

            // Non-active block intersecting a cross-block selection correctly slices its range
            val selCrossInactive = syncBlockSelection(
                currentSelection = TextRange(0),
                blockTextLength = 10,
                baseOffset = 0,
                selectionRange = 5..15,
                isActiveBlock = false,
            )
            assertEquals(TextRange(5, 10), selCrossInactive)

            val selCrossActive = syncBlockSelection(
                currentSelection = TextRange(0),
                blockTextLength = 10,
                baseOffset = 11,
                selectionRange = 5..15,
                isActiveBlock = true,
            )
            assertEquals(TextRange(0, 4), selCrossActive)
        }

        test("syncBlockTextFieldValue cleans up trailing newlines when no local edits are pending.") {
            val pending = mutableListOf<String>()
            val staleValue = TextFieldValue(text = "Hello\n", selection = TextRange(6))
            val synced = syncBlockTextFieldValue(
                currentValue = staleValue,
                newBlockText = "Hello",
                lastBlockText = "Hello",
                pendingLocalTexts = pending,
            )
            assertEquals("Hello", synced.text)
            assertEquals(TextRange(5), synced.selection)
        }

        test("splitting a list item in the middle splits at the exact caret offset and moves caret to next line.") {
            val docRepo = FakeDocumentRepository("- Hello world")
            val presenter = DocumentEditorPresenter(
                repository = docRepo,
                screen = DocumentEditorScreen("root-ed-1", "Doc1.md"),
            )

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val flow = presenter.present(scope)

            waitUntil { flow.value.isLoaded && flow.value.blocks.isNotEmpty() }

            val listBlock = flow.value.blocks[0]
            assertEquals(BlockType.ListItem(ListItemType.Bullet), listBlock.type)
            assertEquals("Hello world", listBlock.text)

            // Split in the middle after "Hello" (offset 5 in "Hello world")
            flow.value.eventSink(DocumentEditorUiEvent.SplitBlock(blockId = listBlock.id, offsetInBlock = 5))

            // The document text should split after "Hello", NOT two characters earlier:
            // "- Hello\n world", length 14, "- Hello" is at 0..7, "\n" is at 7, " world" starts at 8
            waitUntil { flow.value.blocks.size == 2 }

            assertEquals(2, flow.value.blocks.size)
            assertEquals("- Hello\n world", flow.value.text)
            assertEquals("Hello", flow.value.blocks[0].text)
            assertEquals(" world", flow.value.blocks[1].text)

            // Caret should be at index 8 (the next line / block-1), active block should be block-1
            assertEquals(8, flow.value.caretUnicodeIndex)
            assertEquals(flow.value.blocks[1].id, flow.value.activeBlockId)

            scope.cancel()
        }

        test("syncBlockSelection positions caret on active block when selection is collapsed.") {
            val sel = syncBlockSelection(
                currentSelection = TextRange(5, 5),
                blockTextLength = 10,
                baseOffset = 8,
                selectionRange = null,
                isActiveBlock = true,
                caretUnicodeIndex = 8,
            )
            // baseOffset 8, caretUnicodeIndex 8 -> caret should be at offset 0 in block
            assertEquals(TextRange(0, 0), sel)
        }

        test("syncBlockSelection retains multiline cross-block selection slices without collapsing.") {
            val block0Sel = syncBlockSelection(
                currentSelection = TextRange(5),
                blockTextLength = 10,
                baseOffset = 0,
                selectionRange = 5..15,
                isActiveBlock = false,
                caretUnicodeIndex = 15,
            )
            assertEquals(TextRange(5, 10), block0Sel)

            val block1Sel = syncBlockSelection(
                currentSelection = TextRange(10),
                blockTextLength = 10,
                baseOffset = 11,
                selectionRange = 5..15,
                isActiveBlock = true,
                caretUnicodeIndex = 15,
            )
            assertEquals(TextRange(0, 4), block1Sel)
        }
    }
}
