package io.github.ptitjes.lava.ui.screens.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.core.FragmentResolver
import io.github.ptitjes.lava.core.MDLDParser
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
import io.github.ptitjes.lava.core.navigation.DocumentUrlHelper
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.FollowModeCoordinator
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.core.presence.ScrollbarMarkerCalculator
import io.github.ptitjes.lava.core.repository.DocumentRepository
import io.github.ptitjes.lava.core.repository.DocumentState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.ui.utils.rememberStableCoroutineScope
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.launch
import kotlin.time.Clock

@AssistedInject
public class DocumentEditorPresenter(
    private val repository: DocumentRepository,
    @Assisted private val screen: DocumentEditorScreen,
    @Assisted private val navigator: Navigator,
) : Presenter<DocumentEditorUiState> {

    @CircuitInject(DocumentEditorScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(
            screen: DocumentEditorScreen,
            navigator: Navigator,
        ): DocumentEditorPresenter
    }

    @Composable
    override fun present(): DocumentEditorUiState {
        val scope = rememberStableCoroutineScope()

        val layoutCache = retain { IncrementalTextLayoutCache() }
        val translator = retain { DualCoordinateTranslator() }

        var currentSpans by retain {
            mutableStateOf(repository.getDocumentSpans(screen.docId))
        }
        var caretOffset by retain { mutableStateOf(0) }
        var selStart by retain { mutableStateOf<Int?>(null) }
        var selEnd by retain { mutableStateOf<Int?>(null) }
        var activeAutoTransform by retain { mutableStateOf<AutoTransformRecord?>(null) }
        var activeImeComposition by retain { mutableStateOf<ImeCompositionState?>(null) }
        var activeSlashMenu by retain { mutableStateOf<SlashMenuState?>(null) }
        var activeQuadInspector by retain { mutableStateOf<QuadInspectorState?>(null) }
        var pendingOverrideBlocks by retain { mutableStateOf<List<EditorBlock>?>(null) }
        var previousBlocks by retain { mutableStateOf(listOf<EditorBlock>()) }

        var currentDensity by retain { mutableStateOf(PresenceDensity.FullAwareness) }
        var isIncognitoMode by retain { mutableStateOf(false) }
        var currentFollowingPeerId by retain { mutableStateOf<String?>(null) }
        var currentJumpTargetBlockId by retain { mutableStateOf<String?>(null) }
        var currentFocusPulseTimestamp by retain { mutableStateOf(0L) }
        var isRosterPopoverOpenState by retain { mutableStateOf(false) }
        var currentActiveHeading by retain { mutableStateOf<String?>(null) }
        var currentActiveFragment by retain { mutableStateOf(screen.initialFragment) }
        var lastCopiedUrlState by retain { mutableStateOf<String?>(null) }

        val docState by repository.observeDocument(screen.rootId, screen.docId).collectAsRetainedState(
            DocumentState(
                docId = screen.docId,
                rootId = screen.rootId,
                title = screen.docId,
                text = "",
                isLoaded = false,
            )
        )

        val presenceState by repository.observePresence(screen.docId).collectAsRetainedState(
            PresenceState(
                docId = screen.docId,
                localPeerId = "local",
                remoteCarets = emptyList(),
            )
        )

        val currentBlocks = when {
            pendingOverrideBlocks != null && BlockDecomposer.reconstructText(pendingOverrideBlocks!!) == docState.text -> {
                val blocks = pendingOverrideBlocks!!
                pendingOverrideBlocks = null
                BlockDecomposer.projectSpansToBlocks(blocks, currentSpans)
            }
            previousBlocks.isNotEmpty() && BlockDecomposer.reconstructText(previousBlocks) == docState.text -> {
                BlockDecomposer.projectSpansToBlocks(previousBlocks, currentSpans)
            }
            else -> {
                BlockDecomposer.decompose(docState.text, currentSpans)
            }
        }

        layoutCache.reconcileAndInvalidate(previousBlocks, currentBlocks)
        previousBlocks = currentBlocks
        translator.updateBlocks(currentBlocks, currentSpans)

        val blockCoord = translator.unicodeToBlockCoordinate(caretOffset)
        val entityIdx = translator.unicodeToEntityIndex(caretOffset)

        fun resolveAndJumpToFragment(fragment: String, currentText: String, blocks: List<EditorBlock>) {
            val parser = MDLDParser()
            val richText = parser.parse("local-resolver", currentText)
            val resolution = FragmentResolver.resolve(richText, fragment)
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

        fun computeActiveHeading(blocks: List<EditorBlock>, currentCaret: Int): String? {
            val coord = translator.unicodeToBlockCoordinate(currentCaret)
            val activeBlockIndex = blocks.indexOfFirst { it.id == coord.blockId }.takeIf { it >= 0 } ?: 0
            for (i in activeBlockIndex downTo 0) {
                val b = blocks.getOrNull(i) ?: continue
                if (b.type is BlockType.Heading) {
                    return b.text
                }
            }
            return null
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
                    continue
                }
                if (deleteEnd <= s.start) {
                    remainingSpans.add(s.copy(start = s.start - deleteLength, end = s.end - deleteLength))
                } else if (deleteStart >= s.end) {
                    remainingSpans.add(s)
                } else {
                    val newStart = if (deleteStart <= s.start) deleteStart else s.start
                    val overlapWithin = (deleteEnd.coerceAtMost(s.end) - deleteStart.coerceAtLeast(s.start)).coerceAtLeast(0)
                    val newEnd = (s.end - overlapWithin - (if (deleteStart < s.start) (s.start - deleteStart) else 0)).coerceAtLeast(newStart)
                    if (newEnd > newStart) {
                        remainingSpans.add(s.copy(start = newStart, end = newEnd))
                    }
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

        // Follow mode update
        LaunchedEffect(currentFollowingPeerId, presenceState.remoteCarets, currentBlocks) {
            if (currentFollowingPeerId != null) {
                val followedCaret = presenceState.remoteCarets.firstOrNull { it.peerId == currentFollowingPeerId }
                if (followedCaret != null) {
                    val blockRanges = currentBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                    val targetBlock = FollowModeCoordinator.findTargetBlockId(followedCaret.offset, blockRanges)
                    if (targetBlock != null && targetBlock != currentJumpTargetBlockId) {
                        currentJumpTargetBlockId = targetBlock
                        currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                    }
                }
            }
        }

        // Initial fragment jump
        LaunchedEffect(screen.initialFragment, currentBlocks) {
            if (screen.initialFragment != null && currentJumpTargetBlockId == null && currentBlocks.isNotEmpty()) {
                resolveAndJumpToFragment(screen.initialFragment, docState.text, currentBlocks)
            }
        }

        val (roster, markers) = computeCollaboratorsAndMarkers(
            presenceState.remoteCarets,
            currentBlocks,
            docState.text,
            currentFollowingPeerId,
        )

        val activeHeadingValue = currentActiveHeading ?: computeActiveHeading(currentBlocks, caretOffset)

        fun broadcastCaret(offset: Int, start: Int? = selStart, end: Int? = selEnd) {
            if (!isIncognitoMode) {
                scope.launch {
                    repository.updateLocalCaret(screen.docId, offset, start, end)
                }
            }
        }

        fun updateSpans(newSpans: List<EditorSpan>) {
            currentSpans = newSpans
            repository.setDocumentSpans(screen.docId, newSpans)
        }

        return DocumentEditorUiState(
            docId = screen.docId,
            rootId = screen.rootId,
            title = docState.title,
            text = docState.text,
            blocks = currentBlocks,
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
            lamportClock = docState.lamportClock,
            isLoaded = docState.isLoaded,
            canUndo = docState.canUndo,
            canRedo = docState.canRedo,
            remoteCarets = presenceState.remoteCarets,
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
            eventSink = { event ->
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

                when (event) {
                    is DocumentEditorUiEvent.InsertText -> {
                        val oldText = docState.text
                        val clampedOffset = event.offset.coerceIn(0, oldText.length)
                        val insertedDocText = oldText.substring(0, clampedOffset) + event.text + oldText.substring(clampedOffset)

                        val blockCoordinate = translator.unicodeToBlockCoordinate(event.offset)
                        val activeBlock = previousBlocks.firstOrNull { it.id == blockCoordinate.blockId }

                        var transformHandled = false
                        if (activeBlock != null) {
                            val prefixResult = MarkdownAutoTransforms.checkBlockPrefixTransform(activeBlock, blockCoordinate.offsetInBlock, event.text)
                            if (prefixResult is MarkdownAutoTransforms.PrefixTransformResult.Transformed) {
                                val candidateBlocks = BlockDecomposer.decompose(insertedDocText, currentSpans)
                                val strippedBlocks = candidateBlocks.map {
                                    if (it.id == activeBlock.id) it.copy(type = prefixResult.newType, text = prefixResult.remainingText, revision = it.revision + 1) else it
                                }
                                pendingOverrideBlocks = strippedBlocks
                                activeAutoTransform = prefixResult.record
                                caretOffset = activeBlock.docStartIndex
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    val newText = BlockDecomposer.reconstructText(strippedBlocks)
                                    val oldLen = docState.text.length
                                    if (oldLen > 0) {
                                        repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                    }
                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                }
                                transformHandled = true
                            }
                        }

                        if (!transformHandled) {
                            val inlineResult = MarkdownAutoTransforms.checkInlineDelimiterTransform(insertedDocText, event.offset + event.text.length)
                            if (inlineResult is MarkdownAutoTransforms.InlineDelimiterResult.Transformed) {
                                updateSpans(currentSpans + inlineResult.newSpan)
                                activeAutoTransform = inlineResult.record
                                caretOffset = inlineResult.newCaretOffset
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    repository.insertText(screen.rootId, screen.docId, inlineResult.contentStart, inlineResult.content)
                                }
                                transformHandled = true
                            }
                        }

                        if (!transformHandled) {
                            val isTriggerChar = event.text == "/"
                            val isBlockStart = blockCoordinate.offsetInBlock == 0
                            val isWordBoundary = isBlockStart || (activeBlock != null && blockCoordinate.offsetInBlock > 0 && activeBlock.text.getOrNull(blockCoordinate.offsetInBlock - 1)?.isWhitespace() == true)

                            if (activeSlashMenu == null && isTriggerChar && isWordBoundary) {
                                activeSlashMenu = SlashMenuState(
                                    blockId = blockCoordinate.blockId,
                                    triggerOffsetInBlock = blockCoordinate.offsetInBlock,
                                    query = "",
                                    items = SlashCommandCatalog.filter(""),
                                    selectedIndex = 0,
                                )
                            } else if (activeSlashMenu != null) {
                                if (event.text == "\n" || event.text == "\r") {
                                    val item = activeSlashMenu?.selectedItem
                                    if (item != null) {
                                        // Execute item inline
                                        val menu = activeSlashMenu
                                        val targetBlock = if (menu != null) previousBlocks.firstOrNull { it.id == menu.blockId } else (previousBlocks.firstOrNull())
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
                                        when (val action = item.action) {
                                            is SlashAction.ChangeBlockType -> {
                                                val updatedBlocks = previousBlocks.map {
                                                    if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                                                }
                                                pendingOverrideBlocks = updatedBlocks
                                                scope.launch {
                                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                                    val oldLen = docState.text.length
                                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                                }
                                                caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                                broadcastCaret(caretOffset)
                                            }
                                            is SlashAction.InsertBlock -> {
                                                val updatedBlocks = previousBlocks.map {
                                                    if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                                                }
                                                pendingOverrideBlocks = updatedBlocks
                                                scope.launch {
                                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                                    val oldLen = docState.text.length
                                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                                }
                                                caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                                broadcastCaret(caretOffset)
                                            }
                                            is SlashAction.InsertTable -> {
                                                val updatedBlocks = previousBlocks.map {
                                                    if (it.id == targetBlock?.id) it.copy(type = BlockType.Table(action.headers, action.rows), text = "", revision = it.revision + 1) else it
                                                }
                                                pendingOverrideBlocks = updatedBlocks
                                                scope.launch {
                                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                                    val oldLen = docState.text.length
                                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                                }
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
                                                val spanId = "span-${(100000..999999).random()}"
                                                val newSpan = EditorSpan(
                                                    spanId = spanId,
                                                    start = clampedPos,
                                                    end = clampedPos + initialText.length,
                                                    style = action.style,
                                                )
                                                updateSpans(currentSpans + newSpan)
                                                caretOffset = clampedPos + initialText.length
                                                broadcastCaret(caretOffset)
                                                scope.launch {
                                                    val oldLen = docState.text.length
                                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                                    repository.insertText(screen.rootId, screen.docId, 0, newDocText)
                                                }
                                                val carrier = initialText
                                                val quads = computeEmittedQuads(newSpan.style, spanId, carrier)
                                                activeQuadInspector = QuadInspectorState(
                                                    spanId = spanId,
                                                    blockId = blockCoordinate.blockId,
                                                    style = newSpan.style,
                                                    textCarrier = carrier,
                                                    emittedQuads = quads,
                                                    docId = screen.docId,
                                                )
                                            }
                                        }
                                    } else {
                                        activeSlashMenu = null
                                    }
                                    return@DocumentEditorUiState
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
                            updateSpans(adjustSpansOnInsert(currentSpans, clampedOffset, event.text.length))
                            caretOffset = clampedOffset + event.text.length
                            selStart = null
                            selEnd = null
                            broadcastCaret(caretOffset)
                            scope.launch {
                                repository.insertText(screen.rootId, screen.docId, clampedOffset, event.text)
                            }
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

                        val updatedSpans = adjustSpansOnDelete(currentSpans, event.offset, event.length)
                        updateSpans(updatedSpans)
                        if (activeQuadInspector != null && updatedSpans.none { it.spanId == activeQuadInspector!!.spanId }) {
                            activeQuadInspector = null
                        }

                        val oldText = docState.text
                        val start = event.offset.coerceIn(0, oldText.length)
                        val end = (start + event.length).coerceIn(start, oldText.length)

                        caretOffset = start
                        selStart = null
                        selEnd = null
                        activeAutoTransform = null
                        broadcastCaret(caretOffset)
                        scope.launch {
                            repository.deleteText(screen.rootId, screen.docId, start, end - start)
                        }
                    }
                    is DocumentEditorUiEvent.UpdateCaret -> {
                        caretOffset = event.offset
                        selStart = event.selectionStart
                        selEnd = event.selectionEnd
                        broadcastCaret(event.offset, event.selectionStart, event.selectionEnd)
                    }
                    is DocumentEditorUiEvent.ApplyFormat -> {
                        val newSpan = EditorSpan(
                            spanId = "span-${(100000..999999).random()}",
                            start = event.start,
                            end = event.end,
                            style = event.style,
                        )
                        updateSpans(currentSpans + newSpan)
                    }
                    is DocumentEditorUiEvent.RemoveFormat -> {
                        updateSpans(currentSpans.filter { it.spanId != event.spanId })
                    }
                    is DocumentEditorUiEvent.ToggleFormat -> {
                        val targetRange = event.range ?: (if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset))
                        if (targetRange.first <= targetRange.last && targetRange.first >= 0) {
                            val start = targetRange.first
                            val end = if (event.range != null || (selStart != null && selEnd != null)) targetRange.last else targetRange.first + 1
                            val existing = currentSpans.firstOrNull { it.style == event.style && !(it.end <= start || it.start >= end) }
                            if (existing != null) {
                                updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                            } else {
                                updateSpans(
                                    currentSpans + EditorSpan(
                                        spanId = "span-${(100000..999999).random()}",
                                        start = start,
                                        end = end,
                                        style = event.style,
                                    )
                                )
                            }
                        }
                    }
                    is DocumentEditorUiEvent.ClearFormatting -> {
                        val targetRange = event.range ?: (if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(0, docState.text.length))
                        val start = targetRange.first
                        val end = if (event.range != null || (selStart != null && selEnd != null)) targetRange.last else docState.text.length
                        updateSpans(currentSpans.filter { it.end <= start || it.start >= end })
                    }
                    is DocumentEditorUiEvent.ToggleTaskItem -> {
                        val block = previousBlocks.firstOrNull { it.id == event.blockId }
                        val blockType = block?.type
                        if (block != null && blockType is BlockType.ListItem && blockType.itemType == ListItemType.Task) {
                            val newChecked = blockType.checked != true
                            val updatedType = blockType.copy(checked = newChecked)
                            val updatedBlocks = previousBlocks.map {
                                if (it.id == event.blockId) it.copy(type = updatedType, revision = it.revision + 1) else it
                            }
                            pendingOverrideBlocks = updatedBlocks
                            scope.launch {
                                val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                val oldLen = docState.text.length
                                if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                repository.insertText(screen.rootId, screen.docId, 0, newText)
                                repository.saveDocument(screen.rootId, screen.docId)
                            }
                        }
                    }
                    is DocumentEditorUiEvent.ChangeBlockType -> {
                        val updatedBlocks = previousBlocks.map {
                            if (it.id == event.blockId) it.copy(type = event.newType, revision = it.revision + 1) else it
                        }
                        pendingOverrideBlocks = updatedBlocks
                        scope.launch {
                            val newText = BlockDecomposer.reconstructText(updatedBlocks)
                            val oldLen = docState.text.length
                            if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                            repository.insertText(screen.rootId, screen.docId, 0, newText)
                        }
                    }
                    is DocumentEditorUiEvent.SplitBlock -> {
                        val block = previousBlocks.firstOrNull { it.id == event.blockId }
                        if (block != null) {
                            val contentStart = BlockDecomposer.contentDocStart(block.type, block.docStartIndex)
                            val splitDocOffset = contentStart + event.offsetInBlock
                            caretOffset = splitDocOffset + 1
                            selStart = null
                            selEnd = null
                            val oldText = docState.text
                            val clampedOffset = splitDocOffset.coerceIn(0, oldText.length)
                            updateSpans(adjustSpansOnInsert(currentSpans, clampedOffset, 1))
                            broadcastCaret(caretOffset)
                            scope.launch {
                                repository.insertText(screen.rootId, screen.docId, clampedOffset, "\n")
                            }
                        }
                    }
                    is DocumentEditorUiEvent.UpdateImeComposition -> {
                        activeImeComposition = ImeCompositionState(
                            blockId = event.blockId,
                            offsetInBlock = event.offsetInBlock,
                            composingText = event.composingText,
                            selectionStart = event.selectionStart,
                            selectionEnd = event.selectionEnd,
                        )
                    }
                    is DocumentEditorUiEvent.CommitImeComposition -> {
                        activeImeComposition = null
                        val block = previousBlocks.firstOrNull { it.id == event.blockId }
                        val docOffset = (block?.docStartIndex ?: 0) + event.offsetInBlock
                        val oldText = docState.text
                        val clampedOffset = docOffset.coerceIn(0, oldText.length)

                        updateSpans(adjustSpansOnInsert(currentSpans, clampedOffset, event.text.length))
                        caretOffset = clampedOffset + event.text.length
                        broadcastCaret(caretOffset)
                        scope.launch {
                            repository.insertText(screen.rootId, screen.docId, clampedOffset, event.text)
                        }
                    }
                    is DocumentEditorUiEvent.CancelImeComposition -> {
                        activeImeComposition = null
                    }
                    is DocumentEditorUiEvent.HandleShortcut -> {
                        when (event.shortcut) {
                            EditorShortcut.ToggleBold -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val existing = currentSpans.firstOrNull { it.style == SpanStyleType.Bold && !(it.end <= targetRange.first || it.start >= targetRange.last) }
                                if (existing != null) updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                                else updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = SpanStyleType.Bold))
                            }
                            EditorShortcut.ToggleItalic -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val existing = currentSpans.firstOrNull { it.style == SpanStyleType.Italic && !(it.end <= targetRange.first || it.start >= targetRange.last) }
                                if (existing != null) updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                                else updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = SpanStyleType.Italic))
                            }
                            EditorShortcut.ToggleUnderline -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val existing = currentSpans.firstOrNull { it.style == SpanStyleType.Underline && !(it.end <= targetRange.first || it.start >= targetRange.last) }
                                if (existing != null) updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                                else updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = SpanStyleType.Underline))
                            }
                            EditorShortcut.ToggleStrikethrough -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val existing = currentSpans.firstOrNull { it.style == SpanStyleType.Strikethrough && !(it.end <= targetRange.first || it.start >= targetRange.last) }
                                if (existing != null) updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                                else updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = SpanStyleType.Strikethrough))
                            }
                            EditorShortcut.ToggleInlineCode -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val existing = currentSpans.firstOrNull { it.style == SpanStyleType.InlineCode && !(it.end <= targetRange.first || it.start >= targetRange.last) }
                                if (existing != null) updateSpans(currentSpans.filter { it.spanId != existing.spanId })
                                else updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = SpanStyleType.InlineCode))
                            }
                            EditorShortcut.InsertLink -> {
                                val targetRange = if (selStart != null && selEnd != null) selStart!!..selEnd!! else IntRange(caretOffset, caretOffset)
                                val linkStyle = SpanStyleType.Link("https://lava.local")
                                updateSpans(currentSpans + EditorSpan(spanId = "span-${(100000..999999).random()}", start = targetRange.first, end = targetRange.last, style = linkStyle))
                            }
                            EditorShortcut.Heading1 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(1), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                            }
                            EditorShortcut.Heading2 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(2), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                            }
                            EditorShortcut.Heading3 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(3), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                            }
                            EditorShortcut.Heading4 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(4), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                            }
                            EditorShortcut.Heading5 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(5), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                            }
                            EditorShortcut.Heading6 -> {
                                val targetBlock = blockCoord.blockId.let { id -> previousBlocks.firstOrNull { it.id == id } } ?: previousBlocks.firstOrNull()
                                if (targetBlock != null) {
                                    val updatedBlocks = previousBlocks.map { if (it.id == targetBlock.id) it.copy(type = BlockType.Heading(6), revision = it.revision + 1) else it }
                                    pendingOverrideBlocks = updatedBlocks
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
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
                                        val updatedBlocks = previousBlocks.map {
                                            if (it.id == autoTransform.blockId) it.copy(type = autoTransform.previousType, text = autoTransform.prefix + it.text, revision = it.revision + 1) else it
                                        }
                                        pendingOverrideBlocks = updatedBlocks
                                        caretOffset = autoTransform.offsetInDoc + autoTransform.prefix.length
                                        activeAutoTransform = null
                                        broadcastCaret(caretOffset)
                                        scope.launch {
                                            repository.insertText(screen.rootId, screen.docId, autoTransform.offsetInDoc, autoTransform.prefix)
                                        }
                                    }
                                }
                                is AutoTransformRecord.InlineDelimiter -> {
                                    updateSpans(currentSpans.filter { it.spanId != autoTransform.spanId })
                                    val currentText = docState.text
                                    val pos = autoTransform.textStartInDoc
                                    val len = autoTransform.textLength
                                    val content = currentText.substring(pos.coerceIn(0, currentText.length), (pos + len).coerceIn(0, currentText.length))
                                    caretOffset = autoTransform.textStartInDoc + autoTransform.prefixDelimiter.length + autoTransform.textLength + autoTransform.suffixDelimiter.length
                                    activeAutoTransform = null
                                    broadcastCaret(caretOffset)
                                    scope.launch {
                                        repository.deleteText(screen.rootId, screen.docId, pos, autoTransform.textLength)
                                        repository.insertText(screen.rootId, screen.docId, pos, autoTransform.prefixDelimiter + content + autoTransform.suffixDelimiter)
                                    }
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

                                val updatedSpans = adjustSpansOnDelete(currentSpans, event.offset - 1, 1)
                                updateSpans(updatedSpans)
                                if (activeQuadInspector != null && updatedSpans.none { it.spanId == activeQuadInspector!!.spanId }) {
                                    activeQuadInspector = null
                                }

                                val oldText = docState.text
                                val start = (event.offset - 1).coerceIn(0, oldText.length)
                                val end = event.offset.coerceIn(start, oldText.length)

                                caretOffset = event.offset - 1
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    repository.deleteText(screen.rootId, screen.docId, start, end - start)
                                }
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
                    }
                    is DocumentEditorUiEvent.UpdateSlashQuery -> {
                        if (activeSlashMenu != null) {
                            val filtered = SlashCommandCatalog.filter(event.query)
                            activeSlashMenu = activeSlashMenu!!.copy(
                                query = event.query,
                                items = filtered,
                                selectedIndex = 0,
                            )
                        }
                    }
                    is DocumentEditorUiEvent.MoveSlashSelection -> {
                        if (activeSlashMenu != null && activeSlashMenu!!.items.isNotEmpty()) {
                            val count = activeSlashMenu!!.items.size
                            val newIndex = (activeSlashMenu!!.selectedIndex + event.delta).mod(count)
                            activeSlashMenu = activeSlashMenu!!.copy(selectedIndex = newIndex)
                        }
                    }
                    is DocumentEditorUiEvent.SelectSlashItem -> {
                        val menu = activeSlashMenu
                        val targetBlock = if (menu != null) previousBlocks.firstOrNull { it.id == menu.blockId } else (previousBlocks.firstOrNull())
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
                                pendingOverrideBlocks = updatedBlocks
                                caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                    val oldLen = docState.text.length
                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                }
                            }
                            is SlashAction.InsertBlock -> {
                                val updatedBlocks = previousBlocks.map {
                                    if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                                }
                                pendingOverrideBlocks = updatedBlocks
                                caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                    val oldLen = docState.text.length
                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                }
                            }
                            is SlashAction.InsertTable -> {
                                val updatedBlocks = previousBlocks.map {
                                    if (it.id == targetBlock?.id) it.copy(type = BlockType.Table(action.headers, action.rows), text = "", revision = it.revision + 1) else it
                                }
                                pendingOverrideBlocks = updatedBlocks
                                caretOffset = targetBlock?.docStartIndex ?: 0
                                broadcastCaret(caretOffset)
                                scope.launch {
                                    val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                    val oldLen = docState.text.length
                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                    repository.insertText(screen.rootId, screen.docId, 0, newText)
                                }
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

                                val spanId = "span-${(100000..999999).random()}"
                                val newSpan = EditorSpan(
                                    spanId = spanId,
                                    start = clampedPos,
                                    end = clampedPos + initialText.length,
                                    style = action.style,
                                )
                                updateSpans(currentSpans + newSpan)
                                caretOffset = clampedPos + initialText.length
                                broadcastCaret(caretOffset)

                                scope.launch {
                                    val oldLen = docState.text.length
                                    if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                    repository.insertText(screen.rootId, screen.docId, 0, newDocText)
                                }

                                val carrier = initialText
                                val quads = computeEmittedQuads(newSpan.style, spanId, carrier)
                                activeQuadInspector = QuadInspectorState(
                                    spanId = spanId,
                                    blockId = blockCoord.blockId,
                                    style = newSpan.style,
                                    textCarrier = carrier,
                                    emittedQuads = quads,
                                    docId = screen.docId,
                                )
                            }
                        }
                    }
                    is DocumentEditorUiEvent.ExecuteSelectedSlashItem -> {
                        val item = activeSlashMenu?.selectedItem
                        if (item != null) {
                            val menu = activeSlashMenu
                            val targetBlock = if (menu != null) previousBlocks.firstOrNull { it.id == menu.blockId } else (previousBlocks.firstOrNull())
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

                            when (val action = item.action) {
                                is SlashAction.ChangeBlockType -> {
                                    val updatedBlocks = previousBlocks.map {
                                        if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                                    }
                                    pendingOverrideBlocks = updatedBlocks
                                    caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                    broadcastCaret(caretOffset)
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                                is SlashAction.InsertBlock -> {
                                    val updatedBlocks = previousBlocks.map {
                                        if (it.id == targetBlock?.id) it.copy(type = action.type, text = blockTextWithoutSlash, revision = it.revision + 1) else it
                                    }
                                    pendingOverrideBlocks = updatedBlocks
                                    caretOffset = (targetBlock?.docStartIndex ?: 0) + trigOffset
                                    broadcastCaret(caretOffset)
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
                                }
                                is SlashAction.InsertTable -> {
                                    val updatedBlocks = previousBlocks.map {
                                        if (it.id == targetBlock?.id) it.copy(type = BlockType.Table(action.headers, action.rows), text = "", revision = it.revision + 1) else it
                                    }
                                    pendingOverrideBlocks = updatedBlocks
                                    caretOffset = targetBlock?.docStartIndex ?: 0
                                    broadcastCaret(caretOffset)
                                    scope.launch {
                                        val newText = BlockDecomposer.reconstructText(updatedBlocks)
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newText)
                                    }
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

                                    val spanId = "span-${(100000..999999).random()}"
                                    val newSpan = EditorSpan(
                                        spanId = spanId,
                                        start = clampedPos,
                                        end = clampedPos + initialText.length,
                                        style = action.style,
                                    )
                                    updateSpans(currentSpans + newSpan)
                                    caretOffset = clampedPos + initialText.length
                                    broadcastCaret(caretOffset)

                                    scope.launch {
                                        val oldLen = docState.text.length
                                        if (oldLen > 0) repository.deleteText(screen.rootId, screen.docId, 0, oldLen)
                                        repository.insertText(screen.rootId, screen.docId, 0, newDocText)
                                    }

                                    val carrier = initialText
                                    val quads = computeEmittedQuads(newSpan.style, spanId, carrier)
                                    activeQuadInspector = QuadInspectorState(
                                        spanId = spanId,
                                        blockId = blockCoord.blockId,
                                        style = newSpan.style,
                                        textCarrier = carrier,
                                        emittedQuads = quads,
                                        docId = screen.docId,
                                    )
                                }
                            }
                        } else {
                            activeSlashMenu = null
                        }
                    }
                    is DocumentEditorUiEvent.CloseSlashMenu -> {
                        activeSlashMenu = null
                    }
                    is DocumentEditorUiEvent.InspectQuad -> {
                        val span = currentSpans.firstOrNull { it.spanId == event.spanId }
                        if (span != null) {
                            val text = docState.text
                            val carrier = text.substring(span.start.coerceIn(0, text.length), span.end.coerceIn(0, text.length))
                            val quads = computeEmittedQuads(span.style, span.spanId, carrier)
                            val coord = translator.unicodeToBlockCoordinate(span.start)
                            activeQuadInspector = QuadInspectorState(
                                spanId = span.spanId,
                                blockId = coord.blockId,
                                style = span.style,
                                textCarrier = carrier,
                                emittedQuads = quads,
                                docId = screen.docId,
                            )
                        }
                    }
                    is DocumentEditorUiEvent.UpdateQuadSpan -> {
                        updateSpans(currentSpans.map { if (it.spanId == event.spanId) it.copy(style = event.newStyle) else it })
                        val span = currentSpans.firstOrNull { it.spanId == event.spanId }
                        if (span != null) {
                            val text = docState.text
                            val carrier = text.substring(span.start.coerceIn(0, text.length), span.end.coerceIn(0, text.length))
                            val quads = computeEmittedQuads(span.style, span.spanId, carrier)
                            val coord = translator.unicodeToBlockCoordinate(span.start)
                            activeQuadInspector = QuadInspectorState(
                                spanId = span.spanId,
                                blockId = coord.blockId,
                                style = span.style,
                                textCarrier = carrier,
                                emittedQuads = quads,
                                docId = screen.docId,
                            )
                        }
                    }
                    is DocumentEditorUiEvent.CloseQuadInspector -> {
                        activeQuadInspector = null
                    }
                    is DocumentEditorUiEvent.JumpToCollaborator -> {
                        val caret = presenceState.remoteCarets.firstOrNull { it.peerId == event.peerId }
                        if (caret != null) {
                            val blockRanges = currentBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                            val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                            currentJumpTargetBlockId = targetBlock
                            currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                        }
                    }
                    is DocumentEditorUiEvent.FollowCollaborator -> {
                        if (currentFollowingPeerId == event.peerId) {
                            currentFollowingPeerId = null
                        } else {
                            currentFollowingPeerId = event.peerId
                            val caret = presenceState.remoteCarets.firstOrNull { it.peerId == event.peerId }
                            if (caret != null) {
                                val blockRanges = currentBlocks.map { it.id to (it.docStartIndex until (it.docStartIndex + it.text.length + 1)) }
                                val targetBlock = FollowModeCoordinator.findTargetBlockId(caret.offset, blockRanges)
                                currentJumpTargetBlockId = targetBlock
                                currentFocusPulseTimestamp = Clock.System.now().toEpochMilliseconds()
                            }
                        }
                    }
                    is DocumentEditorUiEvent.StopFollowingCollaborator -> {
                        currentFollowingPeerId = null
                    }
                    is DocumentEditorUiEvent.SetPresenceDensity -> {
                        currentDensity = event.density
                    }
                    is DocumentEditorUiEvent.ToggleIncognito -> {
                        isIncognitoMode = event.enabled
                        if (!isIncognitoMode) {
                            broadcastCaret(caretOffset, selStart, selEnd)
                        }
                    }
                    is DocumentEditorUiEvent.ToggleRosterPopover -> {
                        isRosterPopoverOpenState = !isRosterPopoverOpenState
                    }
                    is DocumentEditorUiEvent.ClearJumpHighlight -> {
                        currentJumpTargetBlockId = null
                    }
                    is DocumentEditorUiEvent.NavigateToFragment -> {
                        resolveAndJumpToFragment(event.fragment, docState.text, currentBlocks)
                    }
                    is DocumentEditorUiEvent.CopyCanonicalUrl -> {
                        val url = DocumentUrlHelper.buildCanonicalUrl(screen.docId, event.fragment ?: currentActiveFragment)
                        lastCopiedUrlState = url
                    }
                    is DocumentEditorUiEvent.CopyPathAlias -> {
                        val url = DocumentUrlHelper.buildPathAlias(screen.rootId, listOf(screen.docId), event.fragment ?: currentActiveFragment)
                        lastCopiedUrlState = url
                    }
                    is DocumentEditorUiEvent.UpdateActiveHeading -> {
                        currentActiveHeading = event.heading
                    }
                    is DocumentEditorUiEvent.Undo -> {
                        scope.launch {
                            repository.undo(screen.rootId, screen.docId)
                        }
                    }
                    is DocumentEditorUiEvent.Redo -> {
                        scope.launch {
                            repository.redo(screen.rootId, screen.docId)
                        }
                    }
                    is DocumentEditorUiEvent.Save -> {
                        scope.launch {
                            repository.saveDocument(screen.rootId, screen.docId)
                        }
                    }
                }
            },
        )
    }
}
