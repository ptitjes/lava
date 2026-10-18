package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.editor.AutoTransformRecord
import io.github.ptitjes.lava.core.editor.BlockDecomposer
import io.github.ptitjes.lava.core.editor.BlockType
import io.github.ptitjes.lava.core.editor.DualCoordinateTranslator
import io.github.ptitjes.lava.core.editor.EditorBlock
import io.github.ptitjes.lava.core.editor.EditorShortcut
import io.github.ptitjes.lava.core.editor.EditorSpan
import io.github.ptitjes.lava.core.editor.ImeCompositionState
import io.github.ptitjes.lava.core.editor.IncrementalTextLayoutCache
import io.github.ptitjes.lava.core.editor.ListItemType
import io.github.ptitjes.lava.core.editor.MarkdownAutoTransforms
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
    public data class ToggleFormat(val style: SpanStyleType, val range: IntRange? = null) : DocumentEditorUiEvent
    public data class ClearFormatting(val range: IntRange? = null) : DocumentEditorUiEvent
    public data class ToggleTaskItem(val blockId: String) : DocumentEditorUiEvent
    public data class ChangeBlockType(val blockId: String, val newType: BlockType) : DocumentEditorUiEvent
    public data class SplitBlock(val blockId: String, val offsetInBlock: Int) : DocumentEditorUiEvent
    public data class UpdateImeComposition(val blockId: String, val offsetInBlock: Int, val composingText: String, val selectionStart: Int? = null, val selectionEnd: Int? = null) : DocumentEditorUiEvent
    public data class CommitImeComposition(val blockId: String, val offsetInBlock: Int, val text: String) : DocumentEditorUiEvent
    public data object CancelImeComposition : DocumentEditorUiEvent
    public data class HandleShortcut(val shortcut: EditorShortcut) : DocumentEditorUiEvent
    public data class HandleBackspace(val offset: Int) : DocumentEditorUiEvent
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
    val imeComposition: ImeCompositionState? = null,
    val lastAutoTransform: AutoTransformRecord? = null,
    val layoutCache: IncrementalTextLayoutCache = IncrementalTextLayoutCache(),
    val translator: DualCoordinateTranslator = DualCoordinateTranslator(),
    val lamportClock: Long = 0L,
    val isLoaded: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val remoteCarets: List<PresenceCaret> = emptyList(),
    val eventSink: (DocumentEditorUiEvent) -> Unit,
) : CircuitUiState {
    public val hasSelection: Boolean
        get() = selectionRange != null && !selectionRange.isEmpty()
}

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
        var activeAutoTransform: AutoTransformRecord? = null
        var activeImeComposition: ImeCompositionState? = null
        var pendingOverrideBlocks: List<EditorBlock>? = null

        lateinit var stateFlow: MutableStateFlow<DocumentEditorUiState>
        lateinit var eventSink: (DocumentEditorUiEvent) -> Unit

        fun updateEditorState(
            text: String,
            spans: List<EditorSpan>,
            ime: ImeCompositionState? = activeImeComposition,
            autoTransform: AutoTransformRecord? = activeAutoTransform,
            activeBlock: String? = null,
            overrideBlocks: List<EditorBlock>? = null,
        ) {
            if (overrideBlocks != null) {
                pendingOverrideBlocks = overrideBlocks
            }
            val updatedBlocks = overrideBlocks ?: BlockDecomposer.decompose(text, spans)
            layoutCache.reconcileAndInvalidate(previousBlocks, updatedBlocks)
            previousBlocks = updatedBlocks
            translator.updateBlocks(updatedBlocks, spans)

            val blockCoord = translator.unicodeToBlockCoordinate(caretOffset)
            val entityIdx = translator.unicodeToEntityIndex(caretOffset)

            stateFlow.value = stateFlow.value.copy(
                text = text,
                blocks = updatedBlocks,
                spans = spans,
                activeBlockId = activeBlock ?: blockCoord.blockId,
                caretUnicodeIndex = caretOffset,
                caretEntityIndex = entityIdx,
                selectionRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else null,
                imeComposition = ime,
                lastAutoTransform = autoTransform,
            )
        }

        suspend fun handleEvent(event: DocumentEditorUiEvent) {
            when (event) {
                is DocumentEditorUiEvent.InsertText -> {
                    val oldText = stateFlow.value.text
                    val clampedOffset = event.offset.coerceIn(0, oldText.length)
                    val insertedDocText = oldText.substring(0, clampedOffset) + event.text + oldText.substring(clampedOffset)

                    val blockCoord = translator.unicodeToBlockCoordinate(event.offset)
                    val activeBlock = previousBlocks.firstOrNull { it.id == blockCoord.blockId }

                    var transformHandled = false
                    if (activeBlock != null) {
                        val prefixResult = MarkdownAutoTransforms.checkBlockPrefixTransform(activeBlock, blockCoord.offsetInBlock, event.text)
                        if (prefixResult is MarkdownAutoTransforms.PrefixTransformResult.Transformed) {
                            val candidateBlocks = BlockDecomposer.decompose(insertedDocText, currentSpans)
                            val strippedBlocks = candidateBlocks.map {
                                if (it.id == activeBlock.id) it.copy(type = prefixResult.newType, text = prefixResult.remainingText, revision = it.revision + 1) else it
                            }
                            val transformedDocText = BlockDecomposer.reconstructText(strippedBlocks)
                            activeAutoTransform = prefixResult.record
                            caretOffset = activeBlock.docStartIndex
                            repository.updateLocalCaret(screen.docId, caretOffset)
                            updateEditorState(transformedDocText, currentSpans, autoTransform = activeAutoTransform, overrideBlocks = strippedBlocks)
                            transformHandled = true
                        }
                    }

                    if (!transformHandled) {
                        val inlineResult = MarkdownAutoTransforms.checkInlineDelimiterTransform(insertedDocText, event.offset + event.text.length)
                        if (inlineResult is MarkdownAutoTransforms.InlineDelimiterResult.Transformed) {
                            currentSpans = currentSpans + inlineResult.newSpan
                            activeAutoTransform = inlineResult.record
                            caretOffset = inlineResult.newCaretOffset
                            repository.insertText(screen.rootId, screen.docId, inlineResult.contentStart, inlineResult.content)
                            repository.updateLocalCaret(screen.docId, caretOffset)
                            updateEditorState(inlineResult.newDocText, currentSpans, autoTransform = activeAutoTransform)
                            transformHandled = true
                        }
                    }

                    if (!transformHandled) {
                        activeAutoTransform = null
                        caretOffset = event.offset + event.text.length
                        repository.insertText(screen.rootId, screen.docId, event.offset, event.text)
                        repository.updateLocalCaret(screen.docId, caretOffset)
                        updateEditorState(insertedDocText, currentSpans, autoTransform = null)
                    }
                }
                is DocumentEditorUiEvent.DeleteText -> {
                    repository.deleteText(screen.rootId, screen.docId, event.offset, event.length)
                    caretOffset = event.offset
                    repository.updateLocalCaret(screen.docId, caretOffset)
                    activeAutoTransform = null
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
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.RemoveFormat -> {
                    currentSpans = currentSpans.filter { it.spanId != event.spanId }
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.ToggleFormat -> {
                    val targetRange = event.range ?: stateFlow.value.selectionRange ?: IntRange(caretOffset, caretOffset)
                    if (targetRange.first < targetRange.last + 1 || (targetRange.first == targetRange.last && targetRange.first >= 0)) {
                        val start = targetRange.first
                        val end = if (targetRange.first == targetRange.last) targetRange.first + 1 else targetRange.last + 1
                        val existing = currentSpans.firstOrNull { it.style == event.style && !(it.end <= start || it.start >= end) }
                        currentSpans = if (existing != null) {
                            currentSpans.filter { it.spanId != existing.spanId }
                        } else {
                            currentSpans + EditorSpan(
                                spanId = "span-${(100000..999999).random()}",
                                start = start,
                                end = end,
                                style = event.style,
                            )
                        }
                        updateEditorState(stateFlow.value.text, currentSpans)
                    }
                }
                is DocumentEditorUiEvent.ClearFormatting -> {
                    val targetRange = event.range ?: stateFlow.value.selectionRange ?: IntRange(0, stateFlow.value.text.length)
                    val start = targetRange.first
                    val end = targetRange.last + 1
                    currentSpans = currentSpans.filter { it.end <= start || it.start >= end }
                    updateEditorState(stateFlow.value.text, currentSpans)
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
                is DocumentEditorUiEvent.UpdateImeComposition -> {
                    // Transient local buffer only - 0 CRDT operations broadcasted
                    activeImeComposition = ImeCompositionState(
                        blockId = event.blockId,
                        offsetInBlock = event.offsetInBlock,
                        composingText = event.composingText,
                        selectionStart = event.selectionStart,
                        selectionEnd = event.selectionEnd,
                    )
                    updateEditorState(stateFlow.value.text, currentSpans, ime = activeImeComposition)
                }
                is DocumentEditorUiEvent.CommitImeComposition -> {
                    activeImeComposition = null
                    val block = previousBlocks.firstOrNull { it.id == event.blockId }
                    val docOffset = (block?.docStartIndex ?: 0) + event.offsetInBlock
                    val oldText = stateFlow.value.text
                    val clampedOffset = docOffset.coerceIn(0, oldText.length)
                    val insertedDocText = oldText.substring(0, clampedOffset) + event.text + oldText.substring(clampedOffset)

                    caretOffset = docOffset + event.text.length
                    repository.insertText(screen.rootId, screen.docId, docOffset, event.text)
                    repository.updateLocalCaret(screen.docId, caretOffset)
                    updateEditorState(insertedDocText, currentSpans, ime = null)
                }
                is DocumentEditorUiEvent.CancelImeComposition -> {
                    activeImeComposition = null
                    updateEditorState(stateFlow.value.text, currentSpans, ime = null)
                }
                is DocumentEditorUiEvent.HandleShortcut -> {
                    when (event.shortcut) {
                        EditorShortcut.ToggleBold -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Bold))
                        }
                        EditorShortcut.ToggleItalic -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Italic))
                        }
                        EditorShortcut.ToggleUnderline -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Underline))
                        }
                        EditorShortcut.ToggleStrikethrough -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Strikethrough))
                        }
                        EditorShortcut.ToggleInlineCode -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.InlineCode))
                        }
                        EditorShortcut.InsertLink -> {
                            handleEvent(DocumentEditorUiEvent.ToggleFormat(SpanStyleType.Link("https://lava.local")))
                        }
                        EditorShortcut.Heading1 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(1)))
                        }
                        EditorShortcut.Heading2 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(2)))
                        }
                        EditorShortcut.Heading3 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(3)))
                        }
                        EditorShortcut.Heading4 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(4)))
                        }
                        EditorShortcut.Heading5 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(5)))
                        }
                        EditorShortcut.Heading6 -> {
                            val targetBlock = stateFlow.value.activeBlockId ?: previousBlocks.firstOrNull()?.id
                            if (targetBlock != null) handleEvent(DocumentEditorUiEvent.ChangeBlockType(targetBlock, BlockType.Heading(6)))
                        }
                    }
                }
                is DocumentEditorUiEvent.HandleBackspace -> {
                    val autoTransform = activeAutoTransform
                    if (autoTransform != null) {
                        when (autoTransform) {
                            is AutoTransformRecord.BlockPrefix -> {
                                val block = previousBlocks.firstOrNull { it.id == autoTransform.blockId }
                                if (block != null) {
                                    // Revert block type and restore literal prefix text
                                    val updatedBlocks = previousBlocks.map {
                                        if (it.id == autoTransform.blockId) it.copy(type = autoTransform.previousType, text = autoTransform.prefix + it.text, revision = it.revision + 1) else it
                                    }
                                    val restoredText = BlockDecomposer.reconstructText(updatedBlocks)
                                    repository.insertText(screen.rootId, screen.docId, autoTransform.offsetInDoc, autoTransform.prefix)

                                    caretOffset = autoTransform.offsetInDoc + autoTransform.prefix.length
                                    activeAutoTransform = null
                                    repository.updateLocalCaret(screen.docId, caretOffset)
                                    updateEditorState(restoredText, currentSpans, autoTransform = null, overrideBlocks = updatedBlocks)
                                }
                            }
                            is AutoTransformRecord.InlineDelimiter -> {
                                // Remove span and restore literal delimiters
                                currentSpans = currentSpans.filter { it.spanId != autoTransform.spanId }
                                val currentText = stateFlow.value.text
                                val before = currentText.substring(0, autoTransform.textStartInDoc)
                                val content = currentText.substring(autoTransform.textStartInDoc, autoTransform.textStartInDoc + autoTransform.textLength)
                                val after = currentText.substring(autoTransform.textStartInDoc + autoTransform.textLength)
                                val restored = before + autoTransform.prefixDelimiter + content + autoTransform.suffixDelimiter + after

                                val pos = autoTransform.textStartInDoc
                                repository.deleteText(screen.rootId, screen.docId, pos, autoTransform.textLength)
                                repository.insertText(screen.rootId, screen.docId, pos, autoTransform.prefixDelimiter + content + autoTransform.suffixDelimiter)

                                caretOffset = autoTransform.textStartInDoc + autoTransform.prefixDelimiter.length + autoTransform.textLength + autoTransform.suffixDelimiter.length
                                activeAutoTransform = null
                                repository.updateLocalCaret(screen.docId, caretOffset)
                                updateEditorState(restored, currentSpans, autoTransform = null)
                            }
                        }
                    } else {
                        if (event.offset > 0) {
                            repository.deleteText(screen.rootId, screen.docId, event.offset - 1, 1)
                            caretOffset = event.offset - 1
                            repository.updateLocalCaret(screen.docId, caretOffset)
                        }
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

        eventSink = { event ->
            scope.launch(dispatcher) {
                handleEvent(event)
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
                val currentBlocks = stateFlow.value.blocks
                val newBlocks = when {
                    pendingOverrideBlocks != null && BlockDecomposer.reconstructText(pendingOverrideBlocks!!) == doc.text -> {
                        val blocks = pendingOverrideBlocks!!
                        pendingOverrideBlocks = null
                        blocks
                    }
                    currentBlocks.isNotEmpty() && BlockDecomposer.reconstructText(currentBlocks) == doc.text -> {
                        currentBlocks
                    }
                    else -> {
                        BlockDecomposer.decompose(doc.text, currentSpans)
                    }
                }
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
                    imeComposition = activeImeComposition,
                    lastAutoTransform = activeAutoTransform,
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
