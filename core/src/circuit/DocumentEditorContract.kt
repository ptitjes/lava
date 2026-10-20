package io.github.ptitjes.lava.core.circuit

import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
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
import io.github.ptitjes.lava.core.editor.QuadInspectorState
import io.github.ptitjes.lava.core.editor.QuadPreview
import io.github.ptitjes.lava.core.editor.SlashAction
import io.github.ptitjes.lava.core.editor.SlashCommandCatalog
import io.github.ptitjes.lava.core.editor.SlashMenuItem
import io.github.ptitjes.lava.core.editor.SlashMenuState
import io.github.ptitjes.lava.core.editor.SpanStyleType
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.PresenceCaret
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.time.Clock

@Serializable
public data class DocumentEditorScreen(
    val rootId: String,
    val docId: String,
    val initialFragment: String? = null,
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
    public data class OpenSlashMenu(val blockId: String, val offsetInBlock: Int) : DocumentEditorUiEvent
    public data class UpdateSlashQuery(val query: String) : DocumentEditorUiEvent
    public data class SelectSlashItem(val item: SlashMenuItem) : DocumentEditorUiEvent
    public data class MoveSlashSelection(val delta: Int) : DocumentEditorUiEvent
    public data object ExecuteSelectedSlashItem : DocumentEditorUiEvent
    public data object CloseSlashMenu : DocumentEditorUiEvent
    public data class InspectQuad(val spanId: String) : DocumentEditorUiEvent
    public data class UpdateQuadSpan(val spanId: String, val newStyle: SpanStyleType) : DocumentEditorUiEvent
    public data object CloseQuadInspector : DocumentEditorUiEvent
    public data class JumpToCollaborator(val peerId: String) : DocumentEditorUiEvent
    public data class FollowCollaborator(val peerId: String) : DocumentEditorUiEvent
    public data object StopFollowingCollaborator : DocumentEditorUiEvent
    public data class SetPresenceDensity(val density: PresenceDensity) : DocumentEditorUiEvent
    public data class ToggleIncognito(val enabled: Boolean) : DocumentEditorUiEvent
    public data object ToggleRosterPopover : DocumentEditorUiEvent
    public data object ClearJumpHighlight : DocumentEditorUiEvent
    public data class NavigateToFragment(val fragment: String) : DocumentEditorUiEvent
    public data class CopyCanonicalUrl(val fragment: String? = null) : DocumentEditorUiEvent
    public data class CopyPathAlias(val fragment: String? = null) : DocumentEditorUiEvent
    public data class UpdateActiveHeading(val heading: String?) : DocumentEditorUiEvent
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
    val slashMenu: SlashMenuState? = null,
    val quadInspector: QuadInspectorState? = null,
    val layoutCache: IncrementalTextLayoutCache = IncrementalTextLayoutCache(),
    val translator: DualCoordinateTranslator = DualCoordinateTranslator(),
    val lamportClock: Long = 0L,
    val isLoaded: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val remoteCarets: List<PresenceCaret> = emptyList(),
    val collaborators: List<CollaboratorRosterItem> = emptyList(),
    val presenceDensity: PresenceDensity = PresenceDensity.FullAwareness,
    val isIncognito: Boolean = false,
    val followingPeerId: String? = null,
    val jumpTargetBlockId: String? = null,
    val focusPulseTimestamp: Long = 0L,
    val isRosterPopoverOpen: Boolean = false,
    val scrollbarMarkers: List<ScrollbarMarker> = emptyList(),
    val activeHeading: String? = null,
    val activeFragment: String? = null,
    val lastCopiedUrl: String? = null,
    val eventSink: (DocumentEditorUiEvent) -> Unit,
) : CircuitUiState {
    public val hasSelection: Boolean
        get() = selectionRange != null && !selectionRange.isEmpty()
}

public class DocumentEditorPresenter @AssistedInject constructor(
    private val repository: DocumentRepository,
    @Assisted private val screen: DocumentEditorScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<DocumentEditorUiState> {

    public constructor(
        repository: DocumentRepository,
        screen: DocumentEditorScreen,
    ) : this(repository, screen, Dispatchers.Default)

    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: DocumentEditorScreen): DocumentEditorPresenter
    }

    private var localSpans: List<EditorSpan>? = null

    override fun present(scope: CoroutineScope): StateFlow<DocumentEditorUiState> {
        val layoutCache = IncrementalTextLayoutCache()
        val translator = DualCoordinateTranslator()
        var currentSpans = localSpans ?: repository.getDocumentSpans(screen.docId)
        var previousBlocks = listOf<EditorBlock>()
        var caretOffset = 0
        var selStart: Int? = null
        var selEnd: Int? = null
        var activeAutoTransform: AutoTransformRecord? = null
        var activeImeComposition: ImeCompositionState? = null
        var activeSlashMenu: SlashMenuState? = null
        var activeQuadInspector: QuadInspectorState? = null
        var pendingOverrideBlocks: List<EditorBlock>? = null

        var currentDensity = PresenceDensity.FullAwareness
        var isIncognitoMode = false
        var currentFollowingPeerId: String? = null
        var currentJumpTargetBlockId: String? = null
        var currentFocusPulseTimestamp: Long = 0L
        var isRosterPopoverOpenState = false
        var currentActiveHeading: String? = null
        var currentActiveFragment: String? = screen.initialFragment
        var lastCopiedUrlState: String? = null

        lateinit var stateFlow: MutableStateFlow<DocumentEditorUiState>
        lateinit var eventSink: (DocumentEditorUiEvent) -> Unit

        fun computeActiveHeading(blocks: List<EditorBlock>, currentCaret: Int): String? {
            val blockCoord = translator.unicodeToBlockCoordinate(currentCaret)
            val activeBlockIndex = blocks.indexOfFirst { it.id == blockCoord.blockId }.takeIf { it >= 0 } ?: 0
            for (i in activeBlockIndex downTo 0) {
                val b = blocks.getOrNull(i) ?: continue
                if (b.type is BlockType.Heading) {
                    return b.text
                }
            }
            return null
        }

        fun resolveAndJumpToFragment(fragment: String, currentText: String, blocks: List<EditorBlock>) {
            val parser = io.github.ptitjes.lava.core.MDLDParser()
            val richText = parser.parse("local-resolver", currentText)
            val resolution = io.github.ptitjes.lava.core.FragmentResolver.resolve(richText, fragment)
            if (resolution != null) {
                val targetPos = resolution.unicodePosition
                val targetBlock = blocks.find { block ->
                    targetPos >= block.docStartIndex && targetPos <= (block.docStartIndex + block.text.length)
                } ?: blocks.firstOrNull()
                if (targetBlock != null) {
                    currentJumpTargetBlockId = targetBlock.id
                    currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                    currentActiveFragment = fragment
                }
            }
        }

        fun computeEmittedQuads(style: SpanStyleType, spanId: String, carrier: String): List<QuadPreview> {
            val quads = mutableListOf<QuadPreview>()
            if (carrier.isEmpty()) return emptyList()
            when (style) {
                is SpanStyleType.Subject -> {
                    val subjectIri = style.iri.ifEmpty { "lava:entity/$spanId" }
                    quads.add(QuadPreview(subjectIri, "http://www.w3.org/1999/02/22-rdf-syntax-ns#type", "http://www.w3.org/2000/01/rdf-schema#Resource", screen.docId))
                    quads.add(QuadPreview(subjectIri, "http://www.w3.org/2000/01/rdf-schema#label", carrier, screen.docId))
                }
                is SpanStyleType.Predicate -> {
                    val subjectIri = style.iri.ifEmpty { "lava:entity/$spanId" }
                    val predIri = style.predicate.ifEmpty { "lava:property/predicate" }
                    quads.add(QuadPreview(subjectIri, predIri, carrier, screen.docId))
                }
                is SpanStyleType.ClassAnnotation -> {
                    val subjectIri = "lava:entity/$spanId"
                    val classIri = style.className.ifEmpty { "http://schema.org/Thing" }
                    quads.add(QuadPreview(subjectIri, "http://www.w3.org/1999/02/22-rdf-syntax-ns#type", classIri, screen.docId))
                    quads.add(QuadPreview(subjectIri, "http://www.w3.org/2000/01/rdf-schema#label", carrier, screen.docId))
                }
                else -> {}
            }
            return quads
        }

        fun adjustSpansOnInsert(spans: List<EditorSpan>, insertOffset: Int, insertLength: Int): List<EditorSpan> {
            if (insertLength <= 0 || spans.isEmpty()) return spans
            return spans.map { s ->
                when {
                    insertOffset < s.start -> s.copy(start = s.start + insertLength, end = s.end + insertLength)
                    insertOffset == s.start -> {
                        if (translator.shouldExpandSpanAt(s, insertOffset)) {
                            s.copy(end = s.end + insertLength)
                        } else {
                            s.copy(start = s.start + insertLength, end = s.end + insertLength)
                        }
                    }
                    insertOffset < s.end -> s.copy(end = s.end + insertLength)
                    insertOffset == s.end -> {
                        if (translator.shouldExpandSpanAt(s, insertOffset)) {
                            s.copy(end = s.end + insertLength)
                        } else {
                            s
                        }
                    }
                    else -> s
                }
            }
        }

        fun adjustSpansOnDelete(spans: List<EditorSpan>, deleteStart: Int, deleteLength: Int): List<EditorSpan> {
            val deleteEnd = deleteStart + deleteLength
            val remainingSpans = mutableListOf<EditorSpan>()
            for (s in spans) {
                if (deleteStart <= s.start && deleteEnd >= s.end) {
                    // Full text carrier deleted -> tombstone span
                    continue
                }
                if (deleteEnd <= s.start) {
                    // Deleted strictly before span -> shift left
                    remainingSpans.add(s.copy(start = s.start - deleteLength, end = s.end - deleteLength))
                } else if (deleteStart >= s.end) {
                    // Deleted strictly after span -> keep unchanged
                    remainingSpans.add(s)
                } else {
                    // Overlapping deletion: compute new bounds
                    val newStart = if (deleteStart <= s.start) deleteStart else s.start
                    val overlapWithin = (deleteEnd.coerceAtMost(s.end) - deleteStart.coerceAtLeast(s.start)).coerceAtLeast(0)
                    val newEnd = (s.end - overlapWithin - (if (deleteStart < s.start) (s.start - deleteStart) else 0)).coerceAtLeast(newStart)
                    if (newEnd > newStart) {
                        remainingSpans.add(s.copy(start = newStart, end = newEnd))
                    }
                    // If newEnd <= newStart, carrier is empty -> tombstone span
                }
            }
            return remainingSpans
        }

        fun computeCollaboratorsAndMarkers(
            carets: List<PresenceCaret>,
            blocks: List<EditorBlock>,
            text: String,
            followedPeerId: String?,
        ): Pair<List<CollaboratorRosterItem>, List<ScrollbarMarker>> {
            val blockRanges = blocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
            val now = Clock.System.now().toEpochMilliseconds()

            val roster = carets.map { caret ->
                val lifecycle = PresenceLifecycleCalculator.computeState(caret.lastActiveTimestamp, now)
                val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                CollaboratorRosterItem(
                    peerId = caret.peerId,
                    displayName = caret.displayName,
                    colorSlot = caret.colorIndex,
                    pingLatencyMs = caret.pingLatencyMs,
                    activeBlockId = targetBlock,
                    cursorOffset = caret.offset,
                    lastActiveTimestamp = caret.lastActiveTimestamp,
                    lifecycleState = lifecycle,
                    isFollowed = (caret.peerId == followedPeerId),
                )
            }

            val markers = carets.map { caret ->
                val normalizedPos = ScrollbarMarkerCalculator.calculateNormalizedPosition(caret.offset, text.length)
                val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                ScrollbarMarker(
                    peerId = caret.peerId,
                    colorSlot = caret.colorIndex,
                    normalizedPosition = normalizedPos,
                    blockId = targetBlock,
                )
            }
            return roster to markers
        }

        fun updateEditorState(
            text: String,
            spans: List<EditorSpan>,
            ime: ImeCompositionState? = activeImeComposition,
            autoTransform: AutoTransformRecord? = activeAutoTransform,
            slashMenu: SlashMenuState? = activeSlashMenu,
            quadInspector: QuadInspectorState? = activeQuadInspector,
            activeBlock: String? = null,
            overrideBlocks: List<EditorBlock>? = null,
        ) {
            localSpans = spans
            repository.setDocumentSpans(screen.docId, spans)
            if (overrideBlocks != null) {
                pendingOverrideBlocks = overrideBlocks
            }
            val updatedBlocks = overrideBlocks ?: BlockDecomposer.decompose(text, spans)
            layoutCache.reconcileAndInvalidate(previousBlocks, updatedBlocks)
            previousBlocks = updatedBlocks
            translator.updateBlocks(updatedBlocks, spans)

            val blockCoord = translator.unicodeToBlockCoordinate(caretOffset)
            val entityIdx = translator.unicodeToEntityIndex(caretOffset)

            val currentCarets = stateFlow.value.remoteCarets
            val (roster, markers) = computeCollaboratorsAndMarkers(
                currentCarets,
                updatedBlocks,
                text,
                currentFollowingPeerId,
            )

            val activeHeadingValue = currentActiveHeading ?: computeActiveHeading(updatedBlocks, caretOffset)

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
                slashMenu = slashMenu,
                quadInspector = quadInspector,
                collaborators = roster,
                presenceDensity = currentDensity,
                isIncognito = isIncognitoMode,
                followingPeerId = currentFollowingPeerId,
                jumpTargetBlockId = currentJumpTargetBlockId,
                focusPulseTimestamp = currentFocusPulseTimestamp,
                isRosterPopoverOpen = isRosterPopoverOpenState,
                scrollbarMarkers = markers,
                activeHeading = activeHeadingValue,
                activeFragment = currentActiveFragment,
                lastCopiedUrl = lastCopiedUrlState,
            )
        }

        suspend fun handleEvent(event: DocumentEditorUiEvent) {
            val isLocalModification = when (event) {
                is DocumentEditorUiEvent.InsertText,
                is DocumentEditorUiEvent.DeleteText,
                is DocumentEditorUiEvent.UpdateCaret,
                is DocumentEditorUiEvent.ApplyFormat,
                is DocumentEditorUiEvent.RemoveFormat,
                is DocumentEditorUiEvent.ToggleFormat,
                is DocumentEditorUiEvent.ClearFormatting,
                is DocumentEditorUiEvent.ToggleTaskItem,
                is DocumentEditorUiEvent.ChangeBlockType,
                is DocumentEditorUiEvent.SplitBlock,
                is DocumentEditorUiEvent.CommitImeComposition,
                is DocumentEditorUiEvent.HandleShortcut,
                is DocumentEditorUiEvent.HandleBackspace,
                is DocumentEditorUiEvent.Undo,
                is DocumentEditorUiEvent.Redo,
                is DocumentEditorUiEvent.SelectSlashItem,
                is DocumentEditorUiEvent.ExecuteSelectedSlashItem -> true
                else -> false
            }

            if (isLocalModification && currentFollowingPeerId != null && FollowModeCoordinator.shouldDisengage(true)) {
                currentFollowingPeerId = null
            }

            suspend fun broadcastCaret(offset: Int, start: Int? = selStart, end: Int? = selEnd) {
                if (!isIncognitoMode) {
                    repository.updateLocalCaret(screen.docId, offset, start, end)
                }
            }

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
                            broadcastCaret(caretOffset)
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
                            broadcastCaret(caretOffset)
                            updateEditorState(inlineResult.newDocText, currentSpans, autoTransform = activeAutoTransform)
                            transformHandled = true
                        }
                    }

                    if (!transformHandled) {
                        // Check for Slash Command menu trigger on typing '/'
                        val isTriggerChar = event.text == "/"
                        val isBlockStart = blockCoord.offsetInBlock == 0
                        val isWordBoundary = isBlockStart || (activeBlock != null && blockCoord.offsetInBlock > 0 && activeBlock.text.getOrNull(blockCoord.offsetInBlock - 1)?.isWhitespace() == true)

                        if (activeSlashMenu == null && isTriggerChar && isWordBoundary) {
                            activeSlashMenu = SlashMenuState(
                                blockId = blockCoord.blockId,
                                triggerOffsetInBlock = blockCoord.offsetInBlock,
                                query = "",
                                items = SlashCommandCatalog.filter(""),
                                selectedIndex = 0,
                            )
                        } else if (activeSlashMenu != null) {
                            if (event.text == "\n" || event.text == "\r") {
                                handleEvent(DocumentEditorUiEvent.ExecuteSelectedSlashItem)
                                return
                            } else if (event.text.any { it.isWhitespace() }) {
                                activeSlashMenu = null
                            } else {
                                val newQuery = activeSlashMenu!!.query + event.text
                                val filtered = SlashCommandCatalog.filter(newQuery)
                                activeSlashMenu = activeSlashMenu!!.copy(
                                    query = newQuery,
                                    items = filtered,
                                    selectedIndex = 0,
                                )
                            }
                        }

                        activeAutoTransform = null
                        currentSpans = adjustSpansOnInsert(currentSpans, clampedOffset, event.text.length)
                        caretOffset = clampedOffset + event.text.length
                        selStart = null
                        selEnd = null
                        repository.insertText(screen.rootId, screen.docId, clampedOffset, event.text)
                        updateEditorState(insertedDocText, currentSpans, autoTransform = null)
                        broadcastCaret(caretOffset)
                    }
                }
                is DocumentEditorUiEvent.DeleteText -> {
                    if (activeSlashMenu != null) {
                        if (activeSlashMenu!!.query.isNotEmpty()) {
                            val newQuery = activeSlashMenu!!.query.dropLast(1)
                            activeSlashMenu = activeSlashMenu!!.copy(
                                query = newQuery,
                                items = SlashCommandCatalog.filter(newQuery),
                                selectedIndex = 0,
                            )
                        } else {
                            activeSlashMenu = null
                        }
                    }

                    currentSpans = adjustSpansOnDelete(currentSpans, event.offset, event.length)
                    if (activeQuadInspector != null && currentSpans.none { it.spanId == activeQuadInspector!!.spanId }) {
                        activeQuadInspector = null
                    }

                    val oldText = stateFlow.value.text
                    val start = event.offset.coerceIn(0, oldText.length)
                    val end = (start + event.length).coerceIn(start, oldText.length)
                    val newText = oldText.substring(0, start) + oldText.substring(end)

                    caretOffset = start
                    selStart = null
                    selEnd = null
                    activeAutoTransform = null
                    repository.deleteText(screen.rootId, screen.docId, start, end - start)
                    updateEditorState(newText, currentSpans)
                    broadcastCaret(caretOffset)
                }
                is DocumentEditorUiEvent.UpdateCaret -> {
                    caretOffset = event.offset
                    selStart = event.selectionStart
                    selEnd = event.selectionEnd
                    broadcastCaret(event.offset, event.selectionStart, event.selectionEnd)
                    val entityIdx = translator.unicodeToEntityIndex(event.offset)
                    val blockCoord = translator.unicodeToBlockCoordinate(event.offset)
                    val currentCarets = stateFlow.value.remoteCarets
                    val (roster, markers) = computeCollaboratorsAndMarkers(
                        currentCarets,
                        previousBlocks,
                        stateFlow.value.text,
                        currentFollowingPeerId,
                    )
                    stateFlow.value = stateFlow.value.copy(
                        caretUnicodeIndex = event.offset,
                        caretEntityIndex = entityIdx,
                        activeBlockId = blockCoord.blockId,
                        selectionRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else null,
                        collaborators = roster,
                        presenceDensity = currentDensity,
                        isIncognito = isIncognitoMode,
                        followingPeerId = currentFollowingPeerId,
                        jumpTargetBlockId = currentJumpTargetBlockId,
                        focusPulseTimestamp = currentFocusPulseTimestamp,
                        isRosterPopoverOpen = isRosterPopoverOpenState,
                        scrollbarMarkers = markers,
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
                    if (targetRange.first <= targetRange.last && targetRange.first >= 0) {
                        val start = targetRange.first
                        val end = if (event.range != null || stateFlow.value.selectionRange != null) targetRange.last else targetRange.first + 1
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
                    val end = if (event.range != null || stateFlow.value.selectionRange != null) targetRange.last else stateFlow.value.text.length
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
                        val contentStart = BlockDecomposer.contentDocStart(block.type, block.docStartIndex)
                        val splitDocOffset = contentStart + event.offsetInBlock
                        caretOffset = splitDocOffset + 1
                        selStart = null
                        selEnd = null
                        val oldText = stateFlow.value.text
                        val clampedOffset = splitDocOffset.coerceIn(0, oldText.length)
                        val insertedDocText = oldText.substring(0, clampedOffset) + "\n" + oldText.substring(clampedOffset)
                        currentSpans = adjustSpansOnInsert(currentSpans, clampedOffset, 1)
                        repository.insertText(screen.rootId, screen.docId, clampedOffset, "\n")
                        updateEditorState(insertedDocText, currentSpans, autoTransform = null)
                        broadcastCaret(caretOffset)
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

                    currentSpans = adjustSpansOnInsert(currentSpans, clampedOffset, event.text.length)
                    caretOffset = clampedOffset + event.text.length
                    repository.insertText(screen.rootId, screen.docId, clampedOffset, event.text)
                    updateEditorState(insertedDocText, currentSpans, ime = null)
                    broadcastCaret(caretOffset)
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
                                    broadcastCaret(caretOffset)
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
                                broadcastCaret(caretOffset)
                                updateEditorState(restored, currentSpans, autoTransform = null)
                            }
                        }
                    } else {
                        if (event.offset > 0) {
                            if (activeSlashMenu != null) {
                                if (activeSlashMenu!!.query.isNotEmpty()) {
                                    val newQuery = activeSlashMenu!!.query.dropLast(1)
                                    activeSlashMenu = activeSlashMenu!!.copy(
                                        query = newQuery,
                                        items = SlashCommandCatalog.filter(newQuery),
                                        selectedIndex = 0,
                                    )
                                } else {
                                    activeSlashMenu = null
                                }
                            }

                            currentSpans = adjustSpansOnDelete(currentSpans, event.offset - 1, 1)
                            if (activeQuadInspector != null && currentSpans.none { it.spanId == activeQuadInspector!!.spanId }) {
                                activeQuadInspector = null
                            }

                            val oldText = stateFlow.value.text
                            val start = (event.offset - 1).coerceIn(0, oldText.length)
                            val end = event.offset.coerceIn(start, oldText.length)
                            val newText = oldText.substring(0, start) + oldText.substring(end)

                            repository.deleteText(screen.rootId, screen.docId, event.offset - 1, 1)
                            caretOffset = event.offset - 1
                            broadcastCaret(caretOffset)
                            updateEditorState(newText, currentSpans)
                        }
                    }
                }
                is DocumentEditorUiEvent.OpenSlashMenu -> {
                    activeSlashMenu = SlashMenuState(
                        blockId = event.blockId,
                        triggerOffsetInBlock = event.offsetInBlock,
                        query = "",
                        items = SlashCommandCatalog.filter(""),
                        selectedIndex = 0,
                    )
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.UpdateSlashQuery -> {
                    if (activeSlashMenu != null) {
                        val filtered = SlashCommandCatalog.filter(event.query)
                        activeSlashMenu = activeSlashMenu!!.copy(
                            query = event.query,
                            items = filtered,
                            selectedIndex = 0,
                        )
                        updateEditorState(stateFlow.value.text, currentSpans)
                    }
                }
                is DocumentEditorUiEvent.MoveSlashSelection -> {
                    if (activeSlashMenu != null && activeSlashMenu!!.items.isNotEmpty()) {
                        val count = activeSlashMenu!!.items.size
                        val newIndex = (activeSlashMenu!!.selectedIndex + event.delta).mod(count)
                        activeSlashMenu = activeSlashMenu!!.copy(selectedIndex = newIndex)
                        updateEditorState(stateFlow.value.text, currentSpans)
                    }
                }
                is DocumentEditorUiEvent.SelectSlashItem -> {
                    val menu = activeSlashMenu
                    val targetBlock = if (menu != null) previousBlocks.firstOrNull { it.id == menu.blockId } else (stateFlow.value.activeBlockId?.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull())

                    val trigOffset = menu?.triggerOffsetInBlock ?: 0
                    val queryLen = menu?.query?.length ?: 0

                    val blockTextWithoutSlash = if (targetBlock != null && trigOffset in 0..targetBlock.text.length) {
                        val before = targetBlock.text.substring(0, trigOffset)
                        val after = if (trigOffset + 1 + queryLen <= targetBlock.text.length) targetBlock.text.substring(trigOffset + 1 + queryLen) else ""
                        before + after
                    } else {
                        targetBlock?.text ?: ""
                    }

                    activeSlashMenu = null

                    when (val action = event.item.action) {
                        is SlashAction.ChangeBlockType -> {
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                            }
                            val newText = BlockDecomposer.reconstructText(updatedBlocks)
                            pendingOverrideBlocks = updatedBlocks
                            updateEditorState(newText, currentSpans, overrideBlocks = updatedBlocks)
                            val oldLen = stateFlow.value.text.length
                            if (oldLen > 0) {
                                repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            }
                            repository.insertText(screen.rootId, screen.docId, 0, newText)
                            caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                            broadcastCaret(caretOffset)
                        }
                        is SlashAction.InsertBlock -> {
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                            }
                            val newText = BlockDecomposer.reconstructText(updatedBlocks)
                            pendingOverrideBlocks = updatedBlocks
                            updateEditorState(newText, currentSpans, overrideBlocks = updatedBlocks)
                            val oldLen = stateFlow.value.text.length
                            if (oldLen > 0) {
                                repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            }
                            repository.insertText(screen.rootId, screen.docId, 0, newText)
                            caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                            broadcastCaret(caretOffset)
                        }
                        is SlashAction.InsertTable -> {
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == targetBlock?.id) it.copy(type = BlockType.Table(action.headers, action.rows), text = "", revision = it.revision + 1) else it
                            }
                            val newText = BlockDecomposer.reconstructText(updatedBlocks)
                            pendingOverrideBlocks = updatedBlocks
                            updateEditorState(newText, currentSpans, overrideBlocks = updatedBlocks)
                            val oldLen = stateFlow.value.text.length
                            if (oldLen > 0) {
                                repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            }
                            repository.insertText(screen.rootId, screen.docId, 0, newText)
                            caretOffset = targetBlock?.docStartIndex ?: 0
                            broadcastCaret(caretOffset)
                        }
                        is SlashAction.InsertSemanticPill -> {
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == targetBlock?.id) it.copy(text = blockTextWithoutSlash, revision = it.revision + 1) else it
                            }
                            val initialText = action.initialText.ifEmpty { "Entity" }
                            val insertPos = (targetBlock?.docStartIndex ?: 0) + trigOffset
                            val baseText = BlockDecomposer.reconstructText(updatedBlocks)
                            val clampedPos = insertPos.coerceIn(0, baseText.length)
                            val newDocText = baseText.substring(0, clampedPos) + initialText + baseText.substring(clampedPos)

                            val oldLen = stateFlow.value.text.length
                            if (oldLen > 0) {
                                repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            }
                            repository.insertText(screen.rootId, screen.docId, 0, newDocText)

                            val spanId = "span-${(100000..999999).random()}"
                            val newSpan = EditorSpan(
                                spanId = spanId,
                                start = clampedPos,
                                end = clampedPos + initialText.length,
                                style = action.style,
                            )
                            currentSpans = currentSpans + newSpan
                            caretOffset = clampedPos + initialText.length
                            broadcastCaret(caretOffset)
                            updateEditorState(newDocText, currentSpans)
                            handleEvent(DocumentEditorUiEvent.InspectQuad(spanId))
                        }
                    }
                }
                is DocumentEditorUiEvent.ExecuteSelectedSlashItem -> {
                    val item = activeSlashMenu?.selectedItem
                    if (item != null) {
                        handleEvent(DocumentEditorUiEvent.SelectSlashItem(item))
                    } else {
                        activeSlashMenu = null
                        updateEditorState(stateFlow.value.text, currentSpans)
                    }
                }
                is DocumentEditorUiEvent.CloseSlashMenu -> {
                    activeSlashMenu = null
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.InspectQuad -> {
                    val span = currentSpans.firstOrNull { it.spanId == event.spanId }
                    if (span != null) {
                        val text = stateFlow.value.text
                        val carrier = text.substring(span.start.coerceIn(0, text.length), span.end.coerceIn(0, text.length))
                        val quads = computeEmittedQuads(span.style, span.spanId, carrier)
                        val blockCoord = translator.unicodeToBlockCoordinate(span.start)
                        activeQuadInspector = QuadInspectorState(
                            spanId = span.spanId,
                            blockId = blockCoord.blockId,
                            style = span.style,
                            textCarrier = carrier,
                            emittedQuads = quads,
                            docId = screen.docId,
                        )
                    }
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.UpdateQuadSpan -> {
                    currentSpans = currentSpans.map { if (it.spanId == event.spanId) it.copy(style = event.newStyle) else it }
                    val span = currentSpans.firstOrNull { it.spanId == event.spanId }
                    if (span != null) {
                        val text = stateFlow.value.text
                        val carrier = text.substring(span.start.coerceIn(0, text.length), span.end.coerceIn(0, text.length))
                        val quads = computeEmittedQuads(span.style, span.spanId, carrier)
                        val blockCoord = translator.unicodeToBlockCoordinate(span.start)
                        activeQuadInspector = QuadInspectorState(
                            spanId = span.spanId,
                            blockId = blockCoord.blockId,
                            style = span.style,
                            textCarrier = carrier,
                            emittedQuads = quads,
                            docId = screen.docId,
                        )
                    }
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.CloseQuadInspector -> {
                    activeQuadInspector = null
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.JumpToCollaborator -> {
                    val caret = stateFlow.value.remoteCarets.firstOrNull { it.peerId == event.peerId }
                    if (caret != null) {
                        val blockRanges = previousBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                        val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                        currentJumpTargetBlockId = targetBlock
                        currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        updateEditorState(stateFlow.value.text, currentSpans)
                    }
                }
                is DocumentEditorUiEvent.FollowCollaborator -> {
                    if (currentFollowingPeerId == event.peerId) {
                        currentFollowingPeerId = null
                    } else {
                        currentFollowingPeerId = event.peerId
                        val caret = stateFlow.value.remoteCarets.firstOrNull { it.peerId == event.peerId }
                        if (caret != null) {
                            val blockRanges = previousBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                            val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                            currentJumpTargetBlockId = targetBlock
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        }
                    }
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.StopFollowingCollaborator -> {
                    currentFollowingPeerId = null
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.SetPresenceDensity -> {
                    currentDensity = event.density
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.ToggleIncognito -> {
                    isIncognitoMode = event.enabled
                    if (!isIncognitoMode) {
                        broadcastCaret(caretOffset, selStart, selEnd)
                    }
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.ToggleRosterPopover -> {
                    isRosterPopoverOpenState = !isRosterPopoverOpenState
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.ClearJumpHighlight -> {
                    currentJumpTargetBlockId = null
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.NavigateToFragment -> {
                    resolveAndJumpToFragment(event.fragment, stateFlow.value.text, previousBlocks)
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.CopyCanonicalUrl -> {
                    val url = io.github.ptitjes.lava.core.navigation.DocumentUrlHelper.buildCanonicalUrl(screen.docId, event.fragment ?: currentActiveFragment)
                    lastCopiedUrlState = url
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.CopyPathAlias -> {
                    val url = io.github.ptitjes.lava.core.navigation.DocumentUrlHelper.buildPathAlias(screen.rootId, listOf(screen.docId), event.fragment ?: currentActiveFragment)
                    lastCopiedUrlState = url
                    updateEditorState(stateFlow.value.text, currentSpans)
                }
                is DocumentEditorUiEvent.UpdateActiveHeading -> {
                    currentActiveHeading = event.heading
                    updateEditorState(stateFlow.value.text, currentSpans)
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

        val eventChannel = Channel<DocumentEditorUiEvent>(Channel.UNLIMITED)
        eventSink = { event ->
            eventChannel.trySend(event)
        }
        scope.launch(dispatcher) {
            for (event in eventChannel) {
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
                presenceDensity = currentDensity,
                isIncognito = isIncognitoMode,
                followingPeerId = currentFollowingPeerId,
                jumpTargetBlockId = currentJumpTargetBlockId,
                focusPulseTimestamp = currentFocusPulseTimestamp,
                isRosterPopoverOpen = isRosterPopoverOpenState,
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
                        BlockDecomposer.projectSpansToBlocks(blocks, currentSpans)
                    }
                    currentBlocks.isNotEmpty() && BlockDecomposer.reconstructText(currentBlocks) == doc.text -> {
                        BlockDecomposer.projectSpansToBlocks(currentBlocks, currentSpans)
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

                if (currentFollowingPeerId != null) {
                    val followedCaret = presence.remoteCarets.firstOrNull { it.peerId == currentFollowingPeerId }
                    if (followedCaret != null) {
                        val blockRanges = newBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                        val targetBlock = FollowModeCoordinator.findTargetBlockId(followedCaret.offset, blockRanges)
                        if (targetBlock != null && targetBlock != currentJumpTargetBlockId) {
                            currentJumpTargetBlockId = targetBlock
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        }
                    }
                }

                val (roster, markers) = computeCollaboratorsAndMarkers(
                    presence.remoteCarets,
                    newBlocks,
                    doc.text,
                    currentFollowingPeerId,
                )

                if (screen.initialFragment != null && currentJumpTargetBlockId == null && newBlocks.isNotEmpty()) {
                    resolveAndJumpToFragment(screen.initialFragment, doc.text, newBlocks)
                }

                val activeHeadingValue = currentActiveHeading ?: computeActiveHeading(newBlocks, caretOffset)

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
                    slashMenu = activeSlashMenu,
                    quadInspector = activeQuadInspector,
                    layoutCache = layoutCache,
                    translator = translator,
                    lamportClock = doc.lamportClock,
                    isLoaded = doc.isLoaded,
                    canUndo = doc.canUndo,
                    canRedo = doc.canRedo,
                    remoteCarets = presence.remoteCarets,
                    collaborators = roster,
                    presenceDensity = currentDensity,
                    isIncognito = isIncognitoMode,
                    followingPeerId = currentFollowingPeerId,
                    jumpTargetBlockId = currentJumpTargetBlockId,
                    focusPulseTimestamp = currentFocusPulseTimestamp,
                    isRosterPopoverOpen = isRosterPopoverOpenState,
                    scrollbarMarkers = markers,
                    activeHeading = activeHeadingValue,
                    activeFragment = currentActiveFragment,
                    lastCopiedUrl = lastCopiedUrlState,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
