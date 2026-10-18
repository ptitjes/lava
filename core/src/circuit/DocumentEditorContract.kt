package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.editor.BlockDecomposer
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.DualCoordinateTranslator
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.IncrementalTextLayoutCache
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data class DocumentEditorScreen(
    val rootId: String,
    val docId: String,
) : CircuitScreen

public sealed interface DocumentEditorUiEvent : CircuitUiEvent {
    public data class InsertText(val offset: Int, val text: String) : DocumentEditorUiEvent
    public data class DeleteText(val offset: Int, val length: Int) : DocumentEditorUiEvent
    public data class UpdateCaret(val offset: Int, val selectionStart: Int? = null, val selectionEnd: Int? = null) : DocumentEditorUiEvent
    public data class ApplyFormat(val start: Int, val end: Int, val style: SpanStyleType) : DocumentEditorUiEvent
    public data class RemoveFormat(val spanId: String) : DocumentEditorUiEvent
    public data class ToggleTaskItem(val blockId: String) : DocumentEditorUiEvent
    public data class ChangeBlockType(val blockId: String, val newType: BlockType) : DocumentEditorUiEvent
    public data class SplitBlock(val blockId: String, val offsetInBlock: Int) : DocumentEditorUiEvent
    public data object Undo : DocumentEditorUiEvent
    public data object Redo : DocumentEditorUiEvent
    public data object Save : DocumentEditorUiEvent
}

public data class DocumentEditorUiState(
    val docId: String,
    val rootId: String,
    val title: String,
    val text: String,
    val blocks: List<EditorBlock> = emptyList(),
    val spans: List<EditorSpan> = emptyList(),
    val activeBlockId: String? = null,
    val caretUnicodeIndex: Int = 0,
    val caretEntityIndex: Int = 0,
    val selectionRange: IntRange? = null,
    val layoutCache: IncrementalTextLayoutCache = IncrementalTextLayoutCache(),
    val translator: DualCoordinateTranslator = DualCoordinateTranslator(),
    val lamportClock: Long = 0L,
    val isLoaded: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val remoteCarets: List<PresenceCaret> = emptyList(),
    val eventSink: (DocumentEditorUiEvent) -> Unit,
) : CircuitUiState

public class DocumentEditorPresenter(
    private val repository: DocumentRepository,
    private val screen: DocumentEditorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<DocumentEditorUiState> {

    override fun present(scope: CoroutineScope): StateFlow<DocumentEditorUiState> {
        val layoutCache = IncrementalTextLayoutCache()
        val translator = DualCoordinateTranslator()
        var currentSpans = listOf<EditorSpan>()
        var previousBlocks = listOf<EditorBlock>()
        var caretOffset = 0
        var selStart: Int? = null
        var selEnd: Int? = null

        lateinit var stateFlow: MutableStateFlow<DocumentEditorUiState>

        val eventSink: (DocumentEditorUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is DocumentEditorUiEvent.InsertText -> {
                        // Resolve Peritext boundary expansion
                        val target = translator.resolveInsertion(event.offset)
                        repository.insertText(screen.rootId, screen.docId, event.offset, event.text)
                        caretOffset = event.offset + event.text.length
                        repository.updateLocalCaret(screen.docId, caretOffset)
                    }
                    is DocumentEditorUiEvent.DeleteText -> {
                        repository.deleteText(screen.rootId, screen.docId, event.offset, event.length)
                        caretOffset = event.offset
                        repository.updateLocalCaret(screen.docId, caretOffset)
                    }
                    is DocumentEditorUiEvent.UpdateCaret -> {
                        caretOffset = event.offset
                        selStart = event.selectionStart
                        selEnd = event.selectionEnd
                        repository.updateLocalCaret(screen.docId, event.offset, event.selectionStart, event.selectionEnd)
                        val entityIdx = translator.unicodeToEntityIndex(event.offset)
                        val blockCoord = translator.unicodeToBlockCoordinate(event.offset)
                        stateFlow.value = stateFlow.value.copy(
                            caretUnicodeIndex = event.offset,
                            caretEntityIndex = entityIdx,
                            activeBlockId = blockCoord.blockId,
                            selectionRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else null,
                        )
                    }
                    is DocumentEditorUiEvent.ApplyFormat -> {
                        val newSpan = EditorSpan(
                            spanId = "span-${(100000..999999).random()}",
                            start = event.start,
                            end = event.end,
                            style = event.style,
                        )
                        currentSpans = currentSpans + newSpan
                        val updatedBlocks = BlockDecomposer.decompose(stateFlow.value.text, currentSpans)
                        layoutCache.reconcileAndInvalidate(previousBlocks, updatedBlocks)
                        previousBlocks = updatedBlocks
                        translator.updateBlocks(updatedBlocks, currentSpans)
                        stateFlow.value = stateFlow.value.copy(
                            spans = currentSpans,
                            blocks = updatedBlocks,
                        )
                    }
                    is DocumentEditorUiEvent.RemoveFormat -> {
                        currentSpans = currentSpans.filter { it.spanId != event.spanId }
                        val updatedBlocks = BlockDecomposer.decompose(stateFlow.value.text, currentSpans)
                        layoutCache.reconcileAndInvalidate(previousBlocks, updatedBlocks)
                        previousBlocks = updatedBlocks
                        translator.updateBlocks(updatedBlocks, currentSpans)
                        stateFlow.value = stateFlow.value.copy(
                            spans = currentSpans,
                            blocks = updatedBlocks,
                        )
                    }
                    is DocumentEditorUiEvent.ToggleTaskItem -> {
                        val block = previousBlocks.firstOrNull { it.id == event.blockId }
                        if (block != null && block.type is BlockType.ListItem && block.type.itemType == ListItemType.Task) {
                            val newChecked = block.type.checked != true
                            val updatedType = block.type.copy(checked = newChecked)
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == event.blockId) it.copy(type = updatedType, revision = it.revision + 1) else it
                            }
                            val newText = BlockDecomposer.reconstructText(updatedBlocks)
                            repository.saveDocument(screen.rootId, screen.docId) // sync state
                            // Update whole document text
                            val oldLen = stateFlow.value.text.length
                            if (oldLen > 0) {
                                repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            }
                            repository.insertText(screen.rootId, screen.docId, 0, newText)
                        }
                    }
                    is DocumentEditorUiEvent.ChangeBlockType -> {
                        val updatedBlocks = previousBlocks.map {
                            if (it.id == event.blockId) it.copy(type = event.newType, revision = it.revision + 1) else it
                        }
                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                        val oldLen = stateFlow.value.text.length
                        if (oldLen > 0) {
                            repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                        }
                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                    }
                    is DocumentEditorUiEvent.SplitBlock -> {
                        val block = previousBlocks.firstOrNull { it.id == event.blockId }
                        if (block != null) {
                            val splitDocOffset = block.docStartIndex + event.offsetInBlock
                            repository.insertText(screen.rootId, screen.docId, splitDocOffset, "\n")
                        }
                    }
                    is DocumentEditorUiEvent.Undo -> {
                        repository.undo(screen.rootId, screen.docId)
                    }
                    is DocumentEditorUiEvent.Redo -> {
                        repository.redo(screen.rootId, screen.docId)
                    }
                    is DocumentEditorUiEvent.Save -> {
                        repository.saveDocument(screen.rootId, screen.docId)
                    }
                }
            }
        }

        val docFlow = repository.observeDocument(screen.rootId, screen.docId)
        val presenceFlow = repository.observePresence(screen.docId)

        val initialBlocks = BlockDecomposer.decompose("", currentSpans)
        previousBlocks = initialBlocks
        translator.updateBlocks(initialBlocks, currentSpans)

        stateFlow = MutableStateFlow(
            DocumentEditorUiState(
                docId = screen.docId,
                rootId = screen.rootId,
                title = screen.docId,
                text = "",
                blocks = initialBlocks,
                spans = currentSpans,
                layoutCache = layoutCache,
                translator = translator,
                isLoaded = false,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(docFlow, presenceFlow) { doc, presence ->
                val newBlocks = BlockDecomposer.decompose(doc.text, currentSpans)
                layoutCache.reconcileAndInvalidate(previousBlocks, newBlocks)
                previousBlocks = newBlocks
                translator.updateBlocks(newBlocks, currentSpans)

                val blockCoord = translator.unicodeToBlockCoordinate(caretOffset)
                val entityIdx = translator.unicodeToEntityIndex(caretOffset)

                DocumentEditorUiState(
                    docId = screen.docId,
                    rootId = screen.rootId,
                    title = doc.title,
                    text = doc.text,
                    blocks = newBlocks,
                    spans = currentSpans,
                    activeBlockId = blockCoord.blockId,
                    caretUnicodeIndex = caretOffset,
                    caretEntityIndex = entityIdx,
                    selectionRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else null,
                    layoutCache = layoutCache,
                    translator = translator,
                    lamportClock = doc.lamportClock,
                    isLoaded = doc.isLoaded,
                    canUndo = doc.canUndo,
                    canRedo = doc.canRedo,
                    remoteCarets = presence.remoteCarets,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
