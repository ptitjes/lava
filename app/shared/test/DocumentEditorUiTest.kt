package io.github.ptitjes.lava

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

            scope.cancel()
        }
    }
}
