package io.github.ptitjes.lava.core.editor.controller

import io.github.ptitjes.lava.core.editor.layout.IncrementalLayoutCache
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.CaretPosition
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorRevealRequest
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.model.RopeImeCompositionState
import io.github.ptitjes.lava.core.editor.style.BlockStyleProvider
import io.github.ptitjes.lava.core.editor.style.PlainTextStyleProvider
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.DocumentCrdt
import io.github.ptitjes.lava.core.text.Text
import io.github.ptitjes.lava.core.text.TextCrdt
import io.github.ptitjes.lava.core.text.TextEditor
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import io.github.ptitjes.lava.core.text.base.CaretBias
import io.github.ptitjes.lava.core.text.base.Position
import io.github.ptitjes.lava.core.text.base.SpanId
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Callback allowing the Compose UI layer (`VisibleBlockLayoutRegistry`) to provide exact visual
 * line/pixel navigation when a block's `TextLayoutResult` is mounted, falling back to
 * character-column math when headless or off-screen.
 */
public interface VisualNavigationDelegate {
    /** Measure the horizontal X coordinate (in px or logical columns) for [index]. */
    public fun horizontalPositionAt(index: Int): Float?

    /**
     * Resolve the target character index when moving vertically by [direction] (`-1` up, `+1` down)
     * from [currentIndex] with [preferredX]. Returns `null` if the UI delegate cannot resolve it
     * (e.g. headless test or unmounted block), in which case rope line/column math is used.
     */
    public fun resolveVerticalMove(currentIndex: Int, direction: Int, preferredX: Float): Int?

    /** Resolve the start and end character offsets of the visual line containing [index]. */
    public fun resolveVisualLineRange(index: Int): IntRange?

    /** Resolve the word boundary `[start, end)` around [index]. */
    public fun resolveWordRange(index: Int): IntRange?
}

/**
 * Base rope-backed editor controller shared across Stage 1 (`TextEditorController`), Stage 2
 * (`RichTextEditorController`), and Stage 3 (`MdLdEditorController`).
 */
@OptIn(ExperimentalAtomicApi::class)
public open class BaseEditorController<
    S : DocumentCrdt<S>,
    R : TextRope<*>,
    E : TextEditor<*>,
    B : BlockRange<*>,
>(
    public open val document: Document<S, R, E>,
    public open val styleProvider: BlockStyleProvider<R, B>,
    initialMode: EditorMode = EditorMode.Edit,
    public val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    protected val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    public val inlineActionBarDebounceMs: Long = 150L,
) : AutoCloseable {

    protected val _rope: MutableStateFlow<R> = MutableStateFlow(document.currentView)
    public val rope: StateFlow<R> = _rope.asStateFlow()

    protected val _mode: MutableStateFlow<EditorMode> = MutableStateFlow(initialMode)
    public val mode: StateFlow<EditorMode> = _mode.asStateFlow()

    protected val _selection: MutableStateFlow<EditorSelection> =
        MutableStateFlow(
            createCollapsedSelection(document.currentView, 0, CaretBias.Right, null),
        )
    public val selection: StateFlow<EditorSelection> = _selection.asStateFlow()

    protected val _imeComposition: MutableStateFlow<RopeImeCompositionState?> =
        MutableStateFlow(null)
    public val imeComposition: StateFlow<RopeImeCompositionState?> = _imeComposition.asStateFlow()

    protected val _activeOverlay: MutableStateFlow<ActiveEditorOverlay> =
        MutableStateFlow(ActiveEditorOverlay.None)
    public val activeOverlay: StateFlow<ActiveEditorOverlay> = _activeOverlay.asStateFlow()

    protected val _revealRequest: MutableStateFlow<EditorRevealRequest?> = MutableStateFlow(null)
    public val revealRequest: StateFlow<EditorRevealRequest?> = _revealRequest.asStateFlow()

    protected val _canUndo: MutableStateFlow<Boolean> = MutableStateFlow(document.canUndo())
    public val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    protected val _canRedo: MutableStateFlow<Boolean> = MutableStateFlow(document.canRedo())
    public val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private val caretFollowEpoch: AtomicLong = AtomicLong(0L)
    protected val _caretFollowTrigger: MutableStateFlow<Long> = MutableStateFlow(0L)
    public val caretFollowTrigger: StateFlow<Long> = _caretFollowTrigger.asStateFlow()

    public fun requestCaretFollow() {
        val _ = caretFollowEpoch.addAndFetch(1L)
        _caretFollowTrigger.value = caretFollowEpoch.load()
    }

    public val layoutCache: IncrementalLayoutCache<Any, Any> = IncrementalLayoutCache()

    public var visualNavigationDelegate: VisualNavigationDelegate? = null
    public var onSelectionBroadcast:
        ((
            offset: Int,
            selectionStart: Int?,
            selectionEnd: Int?,
            anchor: CaretAnchor?,
            selectionStartAnchor: CaretAnchor?,
            selectionEndAnchor: CaretAnchor?,
        ) -> Unit)? =
        null

    private var inlineBarSettleJob: Job? = null

    private data class PendingKeyDownTyped(val keyCode: Long, val codePoint: Int)

    private val activeLocalEdits: AtomicInt = AtomicInt(0)
    private val localMutationEpoch: AtomicLong = AtomicLong(0L)
    private val pendingKeyDownTyped: AtomicReference<PendingKeyDownTyped?> = AtomicReference(null)

    protected val isPerformingLocalEdit: Boolean
        get() = activeLocalEdits.load() > 0

    /**
     * Buffers a printable Unicode [codePoint] and its originating [keyCode] received during a
     * `KeyEventType.KeyDown` event until either a `KEY_TYPED` (`KeyEventType.Unknown`) event
     * supersedes it with the committed layout-resolved character, or the matching key is released /
     * superseded by another key action.
     */
    public fun recordKeyDownTypedCodePoint(keyCode: Long, codePoint: Int) {
        pendingKeyDownTyped.store(PendingKeyDownTyped(keyCode, codePoint))
    }

    /** Clears and returns any buffered `KeyDown` code point, or `null` if none is pending. */
    public fun takePendingKeyDownTypedCodePoint(): Int? =
        pendingKeyDownTyped.exchange(null)?.codePoint

    /**
     * Clears and returns the buffered `KeyDown` code point only if it was recorded for [keyCode],
     * or `null` otherwise.
     */
    public fun takePendingKeyDownTypedCodePointForKey(keyCode: Long): Int? {
        while (true) {
            val current = pendingKeyDownTyped.load() ?: return null
            if (current.keyCode != keyCode) return null
            if (pendingKeyDownTyped.compareAndSet(current, null)) {
                return current.codePoint
            }
        }
    }

    /** Clears any buffered `KeyDown` code point without committing it. */
    public fun clearPendingKeyDownTypedCodePoint() {
        pendingKeyDownTyped.store(null)
    }

    init {
        scope.launch {
            document.view.collect { newRope ->
                onDocumentRopeUpdated(newRope)
            }
        }
    }

    /** Synchronize controller state immediately with `document.currentRope`. */
    public open fun syncWithDocument() {
        onDocumentRopeUpdated(document.currentView)
    }

    protected open fun onLocalRopeUpdated(newRope: R) {}

    protected open fun onDocumentRopeUpdated(newRope: R) {
        if (activeLocalEdits.load() > 0) return
        val epochBefore = localMutationEpoch.load()
        // If a subsequent edit has already committed a newer rope, ignore stale intermediate
        // emissions
        if (newRope !== document.currentView) return

        val prevRope = _rope.value
        if (newRope === prevRope) return

        if (
            activeLocalEdits.load() > 0 ||
                localMutationEpoch.load() != epochBefore ||
                newRope !== document.currentView
        )
            return

        _rope.value = newRope
        _canUndo.value = document.canUndo()
        _canRedo.value = document.canRedo()

        // Prune layout cache for any deleted BlockIds
        layoutCache.retainAll(newRope.blockIds)

        if (
            activeLocalEdits.load() == 0 &&
                localMutationEpoch.load() == epochBefore &&
                newRope === document.currentView
        ) {
            // Re-anchor selection via CaretAnchor
            val curSel = _selection.value
            val resolvedAnchorIdx =
                curSel.anchor.anchor?.let { newRope.resolveCaretAnchorOrNull(it) }
                    ?: curSel.anchor.index.coerceIn(0, newRope.length)
            val resolvedFocusIdx =
                curSel.focus.anchor?.let { newRope.resolveCaretAnchorOrNull(it) }
                    ?: curSel.focus.index.coerceIn(0, newRope.length)

            val newAnchorPos = makeCaretPosition(newRope, resolvedAnchorIdx, curSel.anchor.bias)
            val newFocusPos = makeCaretPosition(newRope, resolvedFocusIdx, curSel.focus.bias)
            if (
                activeLocalEdits.load() > 0 ||
                    localMutationEpoch.load() != epochBefore ||
                    newRope !== document.currentView
            )
                return
            _selection.value =
                EditorSelection(
                    anchor = newAnchorPos,
                    focus = newFocusPos,
                    preferredX = curSel.preferredX,
                )

            // Re-anchor active IME composition if present
            val curIme = _imeComposition.value
            if (curIme != null) {
                val resolvedImeIdx =
                    newRope.resolveCaretAnchorOrNull(curIme.anchor)
                        ?: curIme.offsetInBlock.coerceIn(0, newRope.length)
                val targetBlock = newRope.blockAt(resolvedImeIdx)
                val newOffsetInBlock =
                    (resolvedImeIdx - targetBlock.charRange.first).coerceAtLeast(0)
                if (
                    activeLocalEdits.load() == 0 &&
                        localMutationEpoch.load() == epochBefore &&
                        newRope === document.currentView
                ) {
                    _imeComposition.value =
                        curIme.copy(
                            blockId = targetBlock.id,
                            offsetInBlock = newOffsetInBlock,
                            anchor = newRope.caretAnchorAt(resolvedImeIdx, curIme.anchor.bias),
                        )
                }
            }
        }
    }

    protected fun makeCaretPosition(
        rope: R,
        index: Int,
        bias: CaretBias = CaretBias.Right,
    ): CaretPosition {
        val clamped = index.coerceIn(0, rope.length)
        return CaretPosition(
            index = clamped,
            bias = bias,
            anchor = rope.caretAnchorAt(clamped, bias),
        )
    }

    protected fun createCollapsedSelection(
        rope: R,
        index: Int,
        bias: CaretBias = CaretBias.Right,
        preferredX: Float? = null,
    ): EditorSelection {
        val pos = makeCaretPosition(rope, index, bias)
        return EditorSelection(anchor = pos, focus = pos, preferredX = preferredX)
    }

    /**
     * Switch between [EditorMode.Edit] and [EditorMode.View], preserving scroll and selection while
     * clearing uncommitted IME compositions and edit-only popovers when entering `View` mode.
     */
    public open fun setMode(newMode: EditorMode) {
        if (_mode.value == newMode) return
        _mode.value = newMode
        if (newMode == EditorMode.View) {
            _imeComposition.value = null
            val overlay = _activeOverlay.value
            if (
                overlay !is ActiveEditorOverlay.None &&
                    overlay !is ActiveEditorOverlay.InlineActionBar
            ) {
                _activeOverlay.value = ActiveEditorOverlay.None
            }
        }
    }

    public fun toggleMode() {
        setMode(if (_mode.value == EditorMode.Edit) EditorMode.View else EditorMode.Edit)
    }

    // =========================================================================
    // Caret & Selection Management
    // =========================================================================

    public fun setCollapsedCaret(
        index: Int,
        bias: CaretBias = CaretBias.Right,
        preferredX: Float? = null,
    ) {
        commitImeCompositionTextOnly()
        val currentRope = document.currentView
        val newSel = createCollapsedSelection(currentRope, index, bias, preferredX)
        updateSelectionInternal(newSel, triggerInlineBarSettle = false)
    }

    public fun setSelection(
        anchorIndex: Int,
        focusIndex: Int,
        anchorBias: CaretBias = CaretBias.Right,
        focusBias: CaretBias = CaretBias.Right,
        preferredX: Float? = null,
        triggerInlineBarSettle: Boolean = true,
    ) {
        commitImeCompositionTextOnly()
        val currentRope = document.currentView
        val anchorPos = makeCaretPosition(currentRope, anchorIndex, anchorBias)
        val focusPos = makeCaretPosition(currentRope, focusIndex, focusBias)
        val newSel = EditorSelection(anchor = anchorPos, focus = focusPos, preferredX = preferredX)
        updateSelectionInternal(newSel, triggerInlineBarSettle = triggerInlineBarSettle)
    }

    protected open fun updateSelectionInternal(
        newSelection: EditorSelection,
        triggerInlineBarSettle: Boolean = true,
    ) {
        val _ = localMutationEpoch.addAndFetch(1L)
        _selection.value = newSelection
        requestCaretFollow()
        notifySelectionBroadcast(newSelection)

        inlineBarSettleJob?.cancel()
        if (newSelection.isCollapsed) {
            if (_activeOverlay.value is ActiveEditorOverlay.InlineActionBar) {
                _activeOverlay.value = ActiveEditorOverlay.None
            }
        } else if (triggerInlineBarSettle) {
            inlineBarSettleJob = scope.launch {
                delay(inlineActionBarDebounceMs)
                val currentOverlay = _activeOverlay.value
                val latestSel = _selection.value
                if (
                    !latestSel.isCollapsed &&
                        (currentOverlay is ActiveEditorOverlay.None ||
                            currentOverlay is ActiveEditorOverlay.InlineActionBar)
                ) {
                    _activeOverlay.value = ActiveEditorOverlay.InlineActionBar(latestSel.range)
                }
            }
        }
    }

    private fun notifySelectionBroadcast(sel: EditorSelection) {
        val start = if (sel.isCollapsed) null else sel.minIndex
        val end = if (sel.isCollapsed) null else sel.maxIndex
        val startAnchor =
            if (sel.isCollapsed) null
            else if (sel.anchor.index <= sel.focus.index) sel.anchor.anchor else sel.focus.anchor
        val endAnchor =
            if (sel.isCollapsed) null
            else if (sel.anchor.index <= sel.focus.index) sel.focus.anchor else sel.anchor.anchor
        onSelectionBroadcast?.invoke(
            sel.focus.index,
            start,
            end,
            sel.focus.anchor,
            startAnchor,
            endAnchor,
        )
    }

    public fun selectAll() {
        commitImeCompositionTextOnly()
        val len = document.currentView.length
        setSelection(anchorIndex = 0, focusIndex = len, triggerInlineBarSettle = true)
    }

    public fun resolveWordRangeAt(index: Int): IntRange {
        val currentRope = document.currentView
        val clamped = index.coerceIn(0, currentRope.length)
        return visualNavigationDelegate?.resolveWordRange(clamped)
            ?: computeWordRangeInRope(currentRope, clamped)
    }

    public fun selectWordAt(index: Int) {
        val wordRange = resolveWordRangeAt(index)
        setSelection(
            anchorIndex = wordRange.first,
            focusIndex = wordRange.last + 1,
            triggerInlineBarSettle = true,
        )
    }

    public fun selectBlockAt(index: Int) {
        val currentRope = document.currentView
        val block = currentRope.blockAt(index.coerceIn(0, currentRope.length))
        val start = block.charRange.first
        val end = if (block.charRange.isEmpty()) start else block.charRange.last + 1
        setSelection(anchorIndex = start, focusIndex = end, triggerInlineBarSettle = true)
    }

    // =========================================================================
    // Keyboard Editing, Line/Block Split, Backspace/Delete, Undo/Redo, Clipboard
    // =========================================================================

    protected fun <T> performLocalEdit(block: () -> T): T {
        val _ = activeLocalEdits.addAndFetch(1)
        val _ = localMutationEpoch.addAndFetch(1L)
        return try {
            val res = block()
            val updatedRope = document.currentView
            _rope.value = updatedRope
            _canUndo.value = document.canUndo()
            _canRedo.value = document.canRedo()
            layoutCache.retainAll(updatedRope.blocks.map { it.id }.toSet())
            onLocalRopeUpdated(updatedRope)
            requestCaretFollow()
            res
        } finally {
            val _ = localMutationEpoch.addAndFetch(1L)
            val _ = activeLocalEdits.addAndFetch(-1)
        }
    }

    private fun tryWrapSelection(text: String): Boolean {
        val sel = _selection.value
        val closingPair =
            if (!sel.isCollapsed && text.length == 1) SELECTION_WRAP_PAIRS[text[0]] else null
        if (closingPair == null) return false

        val targetStart = sel.minIndex
        val targetEnd = sel.maxIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                insert(targetEnd, closingPair.toString())
                insert(targetStart, text)
            }
            setSelection(
                anchorIndex = sel.anchor.index + 1,
                focusIndex = sel.focus.index + 1,
            )
        }
        return true
    }

    /** Type printable [text] at the current selection (coalesced in `Edit` mode). */
    public open fun typeText(text: String) {
        if (_mode.value != EditorMode.Edit || text.isEmpty()) return
        cancelImeComposition()
        if (tryWrapSelection(text)) return
        val sel = _selection.value
        val targetStart = sel.minIndex

        performLocalEdit {
            document.edit(coalesce = true) {
                if (!sel.isCollapsed) {
                    delete(sel.range)
                }
                insert(targetStart, text)
            }
            setCollapsedCaret(targetStart + text.length, CaretBias.Right, preferredX = null)
        }
    }

    /** Handle `Enter` key press (in Stage 1, inserts `\n` to split the block). */
    public open fun insertNewline() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        val sel = _selection.value
        val targetStart = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                replace(sel.range, "\n")
            }
            setCollapsedCaret(targetStart + 1, CaretBias.Right, preferredX = null)
        }
    }

    /**
     * Handle `Backspace` key press (deletes selection if non-empty, or preceding grapheme cluster).
     */
    public open fun deleteBackward() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        val sel = _selection.value
        if (!sel.isCollapsed) {
            val targetIndex = sel.minIndex
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(sel.range)
                }
                setCollapsedCaret(targetIndex, CaretBias.Right, preferredX = null)
            }
            return
        }

        val focusIdx = sel.focus.index
        if (focusIdx <= 0) return
        val prevIdx = findPreviousGraphemeOffset(document.currentView, focusIdx)
        performLocalEdit {
            document.edit(coalesce = true) {
                delete(prevIdx..<focusIdx)
            }
            setCollapsedCaret(prevIdx, CaretBias.Right, preferredX = null)
        }
    }

    /** Handle `Delete` (forward delete) key press. */
    public open fun deleteForward() {
        if (_mode.value != EditorMode.Edit) return
        cancelImeComposition()
        val sel = _selection.value
        if (!sel.isCollapsed) {
            val targetIndex = sel.minIndex
            performLocalEdit {
                document.edit(coalesce = false) {
                    delete(sel.range)
                }
                setCollapsedCaret(targetIndex, CaretBias.Right, preferredX = null)
            }
            return
        }

        val currentRope = document.currentView
        val focusIdx = sel.focus.index
        if (focusIdx >= currentRope.length) return
        val nextIdx = findNextGraphemeOffset(currentRope, focusIdx)
        performLocalEdit {
            document.edit(coalesce = true) {
                delete(focusIdx..<nextIdx)
            }
            setCollapsedCaret(focusIdx, CaretBias.Right, preferredX = null)
        }
    }

    public open fun deleteWordBackward() {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (!sel.isCollapsed) {
            deleteBackward()
            return
        }
        val focusIdx = sel.focus.index
        if (focusIdx <= 0) return
        val wordStart = findWordJumpOffset(document.currentView, focusIdx, direction = -1)
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(wordStart..<focusIdx)
            }
            setCollapsedCaret(wordStart, CaretBias.Right, preferredX = null)
        }
    }

    public open fun deleteWordForward() {
        if (_mode.value != EditorMode.Edit) return
        val sel = _selection.value
        if (!sel.isCollapsed) {
            deleteForward()
            return
        }
        val currentRope = document.currentView
        val focusIdx = sel.focus.index
        if (focusIdx >= currentRope.length) return
        val wordEnd = findWordJumpOffset(currentRope, focusIdx, direction = 1)
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(focusIdx..<wordEnd)
            }
            setCollapsedCaret(focusIdx, CaretBias.Right, preferredX = null)
        }
    }

    public open fun undo(): Boolean {
        if (_mode.value != EditorMode.Edit) return false
        cancelImeComposition()
        val undone = document.undo()
        if (undone) {
            onDocumentRopeUpdated(document.currentView)
            requestCaretFollow()
        }
        return undone
    }

    public open fun redo(): Boolean {
        if (_mode.value != EditorMode.Edit) return false
        cancelImeComposition()
        val redone = document.redo()
        if (redone) {
            onDocumentRopeUpdated(document.currentView)
            requestCaretFollow()
        }
        return redone
    }

    public open fun copySelection(): String? {
        val sel = _selection.value
        if (sel.isCollapsed) return null
        return document.currentView.text(sel.range)
    }

    public open fun cutSelection(): String? {
        if (_mode.value != EditorMode.Edit) return null
        val sel = _selection.value
        if (sel.isCollapsed) return null
        val copied = document.currentView.text(sel.range)
        val targetIdx = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                delete(sel.range)
            }
            setCollapsedCaret(targetIdx, CaretBias.Right, preferredX = null)
        }
        return copied
    }

    public open fun pastePlainText(rawClipboardText: String) {
        if (_mode.value != EditorMode.Edit || rawClipboardText.isEmpty()) return
        cancelImeComposition()
        val normalized = rawClipboardText.replace("\r\n", "\n").replace('\r', '\n')
        val sel = _selection.value
        val targetStart = sel.minIndex
        performLocalEdit {
            document.edit(coalesce = false) {
                replace(sel.range, normalized)
            }
            setCollapsedCaret(targetStart + normalized.length, CaretBias.Right, preferredX = null)
        }
    }

    // =========================================================================
    // Intra- and Cross-Block Caret Navigation (Horizontal, Word, Line, Vertical)
    // =========================================================================

    public fun moveHorizontal(delta: Int, extendSelection: Boolean) {
        val currentRope = document.currentView
        val sel = _selection.value
        if (!extendSelection && !sel.isCollapsed) {
            val target = if (delta < 0) sel.minIndex else sel.maxIndex
            setCollapsedCaret(target, CaretBias.Right, preferredX = null)
            return
        }
        val focusIdx = sel.focus.index
        val newFocus =
            when {
                delta < 0 -> findPreviousGraphemeOffset(currentRope, focusIdx)
                delta > 0 -> findNextGraphemeOffset(currentRope, focusIdx)
                else -> focusIdx
            }
        val bias = if (delta < 0) CaretBias.Left else CaretBias.Right
        if (extendSelection) {
            setSelection(
                anchorIndex = sel.anchor.index,
                focusIndex = newFocus,
                anchorBias = sel.anchor.bias,
                focusBias = bias,
                preferredX = null,
            )
        } else {
            setCollapsedCaret(newFocus, bias, preferredX = null)
        }
    }

    public fun moveByWord(direction: Int, extendSelection: Boolean) {
        val currentRope = document.currentView
        val sel = _selection.value
        val newFocus = findWordJumpOffset(currentRope, sel.focus.index, direction)
        if (extendSelection) {
            setSelection(anchorIndex = sel.anchor.index, focusIndex = newFocus, preferredX = null)
        } else {
            setCollapsedCaret(newFocus, CaretBias.Right, preferredX = null)
        }
    }

    public fun moveLineStart(extendSelection: Boolean) {
        val currentRope = document.currentView
        val sel = _selection.value
        val focusIdx = sel.focus.index
        val visualRange = visualNavigationDelegate?.resolveVisualLineRange(focusIdx)
        val lineStart =
            visualRange?.first
                ?: run {
                    val pos = currentRope.indexToPosition(focusIdx)
                    currentRope.lineRange(pos.line).first
                }
        if (extendSelection) {
            setSelection(anchorIndex = sel.anchor.index, focusIndex = lineStart, preferredX = null)
        } else {
            setCollapsedCaret(lineStart, CaretBias.Right, preferredX = null)
        }
    }

    public fun moveLineEnd(extendSelection: Boolean) {
        val currentRope = document.currentView
        val sel = _selection.value
        val focusIdx = sel.focus.index
        val visualRange = visualNavigationDelegate?.resolveVisualLineRange(focusIdx)
        val lineEnd =
            visualRange?.let { if (it.isEmpty()) it.first else it.last + 1 }
                ?: run {
                    val pos = currentRope.indexToPosition(focusIdx)
                    val lr = currentRope.lineRange(pos.line)
                    if (lr.isEmpty()) lr.first else lr.last + 1
                }
        if (extendSelection) {
            setSelection(anchorIndex = sel.anchor.index, focusIndex = lineEnd, preferredX = null)
        } else {
            setCollapsedCaret(lineEnd, CaretBias.Left, preferredX = null)
        }
    }

    /**
     * Move vertically by [direction] (`-1` up, `+1` down) preserving `preferredX` across
     * consecutive vertical moves.
     */
    public fun moveVertical(direction: Int, extendSelection: Boolean) {
        val currentRope = document.currentView
        val sel = _selection.value
        val focusIdx = sel.focus.index
        val currentPos = currentRope.indexToPosition(focusIdx)

        val effectivePreferredX =
            sel.preferredX
                ?: visualNavigationDelegate?.horizontalPositionAt(focusIdx)
                ?: currentPos.column.toFloat()

        val delegateTarget =
            visualNavigationDelegate?.resolveVerticalMove(
                currentIndex = focusIdx,
                direction = direction,
                preferredX = effectivePreferredX,
            )

        val targetIndex =
            delegateTarget
                ?: run {
                    val targetLine = currentPos.line + direction
                    when {
                        targetLine < 0 -> focusIdx
                        targetLine >= currentRope.lineCount -> focusIdx
                        else -> {
                            val lineRange = currentRope.lineRange(targetLine)
                            val lineLen =
                                if (lineRange.isEmpty()) 0
                                else (lineRange.last - lineRange.first + 1)
                            val targetCol = effectivePreferredX.toInt().coerceIn(0, lineLen)
                            currentRope.positionToIndex(Position(targetLine, targetCol))
                        }
                    }
                }

        if (extendSelection) {
            setSelection(
                anchorIndex = sel.anchor.index,
                focusIndex = targetIndex,
                anchorBias = sel.anchor.bias,
                focusBias = CaretBias.Right,
                preferredX = effectivePreferredX,
            )
        } else {
            setCollapsedCaret(targetIndex, CaretBias.Right, preferredX = effectivePreferredX)
        }
    }

    // =========================================================================
    // Multiplatform IME Composition Bridge
    // =========================================================================

    public fun setImeComposingText(
        composingText: String,
        compositionSelection: IntRange = composingText.length..composingText.length,
    ) {
        if (_mode.value != EditorMode.Edit) return
        val currentRope = document.currentView
        val existing = _imeComposition.value
        if (existing != null) {
            _imeComposition.value =
                existing.copy(
                    composingText = composingText,
                    compositionSelection = compositionSelection,
                )
        } else {
            val sel = _selection.value
            if (!sel.isCollapsed) {
                performLocalEdit {
                    document.edit(coalesce = true) {
                        delete(sel.range)
                    }
                    setCollapsedCaret(sel.minIndex)
                }
            }
            val updatedRope = document.currentView
            val caretIdx = _selection.value.focus.index.coerceIn(0, updatedRope.length)
            val block = updatedRope.blockAt(caretIdx)
            val offsetInBlock = (caretIdx - block.charRange.first).coerceAtLeast(0)
            val anchor = updatedRope.caretAnchorAt(caretIdx, CaretBias.Right)
            _imeComposition.value =
                RopeImeCompositionState(
                    blockId = block.id,
                    offsetInBlock = offsetInBlock,
                    anchor = anchor,
                    composingText = composingText,
                    compositionSelection = compositionSelection,
                )
        }
    }

    private fun commitImeCompositionTextOnly() {
        if (_mode.value != EditorMode.Edit) {
            _imeComposition.value = null
            return
        }
        val currentIme = _imeComposition.value ?: return
        _imeComposition.value = null
        if (currentIme.composingText.isNotEmpty()) {
            val targetIndex =
                document.currentView
                    .resolveCaretAnchor(currentIme.anchor)
                    .coerceIn(0, document.currentView.length)
            performLocalEdit {
                document.edit(coalesce = true) {
                    insert(targetIndex, currentIme.composingText)
                }
            }
        }
    }

    private fun commitImeCompositionPreservingSelection() {
        val currentIme = _imeComposition.value ?: return
        if (_mode.value != EditorMode.Edit) {
            _imeComposition.value = null
            return
        }
        val targetIndex = document.currentView.resolveCaretAnchor(currentIme.anchor)
        val rawSel = currentIme.compositionSelection
        val relSelStart = if (rawSel.isEmpty()) currentIme.composingText.length else rawSel.first
        val relSelEnd =
            if (rawSel.isEmpty() || rawSel.first == rawSel.last) {
                relSelStart
            } else {
                rawSel.last
            }
        commitImeCompositionTextOnly()
        val maxLen = document.currentView.length
        val newSelStart = (targetIndex + relSelStart).coerceIn(0, maxLen)
        val newSelEnd = (targetIndex + relSelEnd).coerceIn(newSelStart, maxLen)
        setSelection(newSelStart, newSelEnd, triggerInlineBarSettle = false)
    }

    private fun resolveCursorPosition(
        start: Int,
        textLength: Int,
        newCursorPosition: Int,
        maxLength: Int,
    ): Int {
        val raw =
            if (newCursorPosition > 0) {
                start + textLength + newCursorPosition - 1
            } else {
                start + newCursorPosition
            }
        return raw.coerceIn(0, maxLength.coerceAtLeast(0))
    }

    public fun commitImeText(committedText: String, newCursorPosition: Int = 1) {
        if (_mode.value != EditorMode.Edit) return
        val currentIme = _imeComposition.value
        _imeComposition.value = null
        if (currentIme == null && tryWrapSelection(committedText)) return
        val targetIndex =
            if (currentIme != null) {
                document.currentView.resolveCaretAnchor(currentIme.anchor)
            } else {
                val sel = _selection.value
                if (!sel.isCollapsed) {
                    performLocalEdit {
                        document.edit(coalesce = true) {
                            delete(sel.range)
                        }
                    }
                }
                sel.minIndex
            }
        if (committedText.isNotEmpty()) {
            performLocalEdit {
                val clampedTarget = targetIndex.coerceIn(0, document.currentView.length)
                document.edit(coalesce = true) {
                    insert(clampedTarget, committedText)
                }
                val newCaret =
                    resolveCursorPosition(
                        start = clampedTarget,
                        textLength = committedText.length,
                        newCursorPosition = newCursorPosition,
                        maxLength = document.currentView.length,
                    )
                setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
            }
        } else {
            val newCaret =
                resolveCursorPosition(
                    start = targetIndex,
                    textLength = 0,
                    newCursorPosition = newCursorPosition,
                    maxLength = document.currentView.length,
                )
            setCollapsedCaret(newCaret, CaretBias.Right, preferredX = null)
        }
    }

    public fun cancelImeComposition() {
        _imeComposition.value = null
    }

    public fun deleteSurroundingText(beforeLength: Int, afterLength: Int) {
        if (_mode.value != EditorMode.Edit) return
        commitImeCompositionPreservingSelection()
        val currentRope = document.currentView
        val sel = _selection.value
        val start = (sel.minIndex - beforeLength.coerceAtLeast(0)).coerceIn(0, currentRope.length)
        val end = (sel.maxIndex + afterLength.coerceAtLeast(0)).coerceIn(start, currentRope.length)
        if (start < end) {
            performLocalEdit {
                document.edit(coalesce = true) {
                    delete(start..<end)
                }
                setCollapsedCaret(start, CaretBias.Right, preferredX = null)
            }
        }
    }

    // =========================================================================
    // ActiveEditorOverlay & Viewport Reveal Management
    // =========================================================================

    public fun showInlineActionBar() {
        val sel = _selection.value
        val currentOverlay = _activeOverlay.value
        if (
            currentOverlay is ActiveEditorOverlay.None ||
                currentOverlay is ActiveEditorOverlay.InlineActionBar
        ) {
            _activeOverlay.value = ActiveEditorOverlay.InlineActionBar(sel.range)
        }
    }

    public fun openOverlay(overlay: ActiveEditorOverlay) {
        inlineBarSettleJob?.cancel()
        _activeOverlay.value = overlay
    }

    public fun dismissOverlay() {
        inlineBarSettleJob?.cancel()
        _activeOverlay.value = ActiveEditorOverlay.None
    }

    public fun revealBlock(
        blockId: BlockId,
        spanId: SpanId? = null,
        timestampMs: Long = kotlin.time.Clock.System.now().toEpochMilliseconds(),
    ) {
        _revealRequest.value =
            EditorRevealRequest(
                blockId = blockId,
                spanId = spanId,
                timestampMs = timestampMs,
            )
    }

    public fun clearRevealRequest() {
        _revealRequest.value = null
    }

    override fun close() {
        inlineBarSettleJob?.cancel()
        scope.cancel()
    }

    protected fun findPreviousGraphemeOffset(rope: TextRope<*>, index: Int): Int {
        if (index <= 0) return 0
        if (index >= 2 && rope[index - 1].isLowSurrogate() && rope[index - 2].isHighSurrogate()) {
            return index - 2
        }
        return index - 1
    }

    protected fun findNextGraphemeOffset(rope: TextRope<*>, index: Int): Int {
        if (index >= rope.length) return rope.length
        if (
            index + 1 < rope.length &&
                rope[index].isHighSurrogate() &&
                rope[index + 1].isLowSurrogate()
        ) {
            return index + 2
        }
        return index + 1
    }

    protected fun findWordJumpOffset(rope: TextRope<*>, index: Int, direction: Int): Int {
        val len = rope.length
        var i = index.coerceIn(0, len)
        if (direction < 0) {
            while (i > 0 && !rope[i - 1].isLetterOrDigit()) i--
            while (i > 0 && rope[i - 1].isLetterOrDigit()) i--
        } else if (direction > 0) {
            while (i < len && !rope[i].isLetterOrDigit()) i++
            while (i < len && rope[i].isLetterOrDigit()) i++
        }
        return i
    }

    protected fun computeWordRangeInRope(rope: TextRope<*>, index: Int): IntRange {
        val len = rope.length
        if (len == 0) return IntRange.EMPTY
        val clamped = index.coerceIn(0, (len - 1).coerceAtLeast(0))
        if (!rope[clamped].isLetterOrDigit()) {
            return clamped..clamped
        }
        var start = clamped
        while (start > 0 && rope[start - 1].isLetterOrDigit()) start--
        var endInclusive = clamped
        while (endInclusive + 1 < len && rope[endInclusive + 1].isLetterOrDigit()) endInclusive++
        return start..endInclusive
    }

    private companion object {
        val SELECTION_WRAP_PAIRS: Map<Char, Char> =
            mapOf(
                '\'' to '\'',
                '"' to '"',
                '`' to '`',
                '(' to ')',
                '[' to ']',
                '{' to '}',
            )
    }
}

/**
 * Stage 1 Pure Text Editor Controller bound directly to [Text] (`Document<TextCrdt, TextRope,
 * TextEditor>`).
 */
public class TextEditorController(
    document: Text,
    override val styleProvider: BlockStyleProvider<TextRope<Unit>, BlockRange<Unit>> =
        PlainTextStyleProvider,
    initialMode: EditorMode = EditorMode.Edit,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher),
    inlineActionBarDebounceMs: Long = 150L,
) :
    BaseEditorController<TextCrdt, TextRope<Unit>, TextEditor<Unit>, BlockRange<Unit>>(
        document = document,
        styleProvider = styleProvider,
        initialMode = initialMode,
        dispatcher = dispatcher,
        scope = scope,
        inlineActionBarDebounceMs = inlineActionBarDebounceMs,
    )
