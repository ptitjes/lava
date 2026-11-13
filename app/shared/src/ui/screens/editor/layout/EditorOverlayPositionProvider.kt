package io.github.ptitjes.lava.ui.screens.editor.layout

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import io.github.ptitjes.lava.core.document.text.TextRope
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.editor.controller.VisualNavigationDelegate
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Immutable layout cache key capturing all inputs that affect glyph measurement for a single block.
 */
public data class BlockLayoutKey(
    public val text: String,
    public val styledRuns: BlockStyledRuns,
    public val imeComposition: BlockImeOverlay?,
    public val textStyle: TextStyle,
    public val maxWidthPx: Int,
    public val density: Density,
    public val layoutDirection: LayoutDirection,
)

/** Kind of block-level header/gutter badge for overlay anchoring. */
public enum class BlockBadgeKind {
    SemanticLd,
    CodeLanguage,
}

/**
 * Bounding rectangles in window coordinates for the first and last visible lines of a selection.
 */
public data class SelectionOverlayBounds(
    public val topLineRect: Rect,
    public val bottomLineRect: Rect,
)

/** Layout snapshot for a single visible block currently mounted in the editor's `LazyColumn`. */
public data class VisibleBlockLayout(
    public val blockId: BlockId,
    public val blockIndex: Int,
    public val charRange: IntRange,
    public val textLayoutResult: TextLayoutResult,
    public val canvasCoordinates: LayoutCoordinates,
    public val semanticPillRectsInCanvas: Map<SpanId, List<Rect>> = emptyMap(),
    public val semanticBadgeCoordinates: LayoutCoordinates? = null,
    public val codeLanguageBadgeCoordinates: LayoutCoordinates? = null,
)

/**
 * Registry of currently visible block layouts inside the editor viewport, providing coordinate
 * projection between rope offsets, block canvases, the editor viewport, and window coordinates for
 * pointer hit-testing, `PresenceOverlay`, and `EditorOverlayPositionProvider`.
 */
@Stable
public class VisibleBlockLayoutRegistry : VisualNavigationDelegate {

    private val blocks = mutableStateMapOf<BlockId, VisibleBlockLayout>()
    public var viewportCoordinates: LayoutCoordinates? by mutableStateOf(null)
    public var activeRope: TextRope<*>? by mutableStateOf(null)
    public var layoutRevision: Int by mutableIntStateOf(0)
        private set

    public val visibleBlocks: Collection<VisibleBlockLayout>
        get() = blocks.values.filter { it.canvasCoordinates.isAttached }

    public val viewportBoundsInWindow: Rect?
        get() = viewportCoordinates?.takeIf { it.isAttached }?.boundsInWindow()

    public fun registerBlock(layout: VisibleBlockLayout) {
        blocks[layout.blockId] = layout
        layoutRevision++
    }

    public fun unregisterBlock(blockId: BlockId) {
        if (blocks.remove(blockId) != null) {
            layoutRevision++
        }
    }

    public fun updateSemanticBadgeCoordinates(blockId: BlockId, coordinates: LayoutCoordinates?) {
        val existing = blocks[blockId] ?: return
        blocks[blockId] = existing.copy(semanticBadgeCoordinates = coordinates)
        layoutRevision++
    }

    public fun updateCodeLanguageBadgeCoordinates(
        blockId: BlockId,
        coordinates: LayoutCoordinates?,
    ) {
        val existing = blocks[blockId] ?: return
        blocks[blockId] = existing.copy(codeLanguageBadgeCoordinates = coordinates)
        layoutRevision++
    }

    public operator fun get(blockId: BlockId): VisibleBlockLayout? =
        blocks[blockId]?.takeIf { it.canvasCoordinates.isAttached }

    /**
     * Compute the cursor [Rect] in window coordinates for visible character [index], or `null` if
     * the containing block is not currently visible in the viewport.
     */
    public fun cursorRectInWindow(rope: TextRope<*>, index: Int): Rect? {
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val localOffset =
            (clamped - block.charRange.first).coerceIn(
                0,
                layout.textLayoutResult.layoutInput.text.length,
            )
        val localRect = layout.textLayoutResult.getCursorRect(localOffset)
        val windowRect = localRectToWindow(layout.canvasCoordinates, localRect)
        val vpBounds = viewportBoundsInWindow
        if (vpBounds != null && !vpBounds.overlaps(windowRect.inflate(2f))) {
            return null
        }
        return windowRect
    }

    /** Compute the cursor [Offset] in editor-viewport-local coordinates (for `PresenceOverlay`). */
    public fun cursorOffsetInViewport(rope: TextRope<*>, index: Int): Offset? {
        val vpCoords = viewportCoordinates?.takeIf { it.isAttached } ?: return null
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val localOffset =
            (clamped - block.charRange.first).coerceIn(
                0,
                layout.textLayoutResult.layoutInput.text.length,
            )
        val localRect = layout.textLayoutResult.getCursorRect(localOffset)
        return vpCoords.localPositionOf(layout.canvasCoordinates, localRect.topLeft)
    }

    /** Compute the cursor [Rect] in editor-viewport-local coordinates. */
    public fun cursorRectInViewport(rope: TextRope<*>, index: Int): Rect? {
        val vpCoords = viewportCoordinates?.takeIf { it.isAttached } ?: return null
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val localOffset =
            (clamped - block.charRange.first).coerceIn(
                0,
                layout.textLayoutResult.layoutInput.text.length,
            )
        val localRect = layout.textLayoutResult.getCursorRect(localOffset)
        val topLeftInVp = vpCoords.localPositionOf(layout.canvasCoordinates, localRect.topLeft)
        val bottomRightInVp =
            vpCoords.localPositionOf(layout.canvasCoordinates, localRect.bottomRight)
        return Rect(topLeftInVp, bottomRightInVp)
    }

    /**
     * Compute the minimum pixel scroll delta needed to bring the caret visual line at [index] fully
     * inside the visible viewport bounds.
     *
     * Returns:
     * - `null` if the caret's containing block is not currently mounted in the layout registry.
     * - `< 0f` (negative) if the caret line is above the viewport and the viewport must scroll up.
     * - `> 0f` (positive) if the caret line is below the viewport and the viewport must scroll
     *   down.
     * - `0f` if the caret line is already fully within the visible viewport bounds.
     */
    public fun computeCaretScrollDelta(
        rope: TextRope<*>,
        index: Int,
        verticalMarginPx: Float = 0f,
    ): Float? {
        val rect = cursorRectInViewport(rope, index) ?: return null
        val vpHeight =
            viewportCoordinates?.takeIf { it.isAttached }?.size?.height?.toFloat() ?: return null
        if (vpHeight <= 0f) return 0f

        val top = rect.top
        val bottom = rect.bottom
        val effectiveMargin = verticalMarginPx.coerceIn(0f, vpHeight / 4f)

        return when {
            top < effectiveMargin -> {
                top - effectiveMargin
            }
            bottom > vpHeight - effectiveMargin -> {
                if (rect.height > vpHeight) {
                    top - effectiveMargin
                } else {
                    bottom - (vpHeight - effectiveMargin)
                }
            }
            else -> 0f
        }
    }

    /**
     * Bring the caret visual position in [listState] into view smoothly without viewport jumping.
     */
    public suspend fun scrollViewportToFollowCaret(
        listState: LazyListState,
        rope: TextRope<*>,
        caretIndex: Int,
    ) {
        val targetBlock = rope.blockAt(caretIndex.coerceIn(0, rope.length))
        val initialDelta = computeCaretScrollDelta(rope, caretIndex)
        if (initialDelta == null) {
            val visibleItems = listState.layoutInfo.visibleItemsInfo
            val firstVisibleIndex =
                visibleItems.firstOrNull()?.index ?: listState.firstVisibleItemIndex
            val lastVisibleIndex =
                visibleItems.lastOrNull()?.index ?: listState.firstVisibleItemIndex
            val targetIndex = targetBlock.blockIndex

            if (visibleItems.isEmpty()) {
                listState.scrollToItem(targetIndex)
            } else if (targetIndex < firstVisibleIndex) {
                listState.scrollToItem(targetIndex)
            } else if (targetIndex > lastVisibleIndex) {
                if (targetIndex == lastVisibleIndex + 1) {
                    val lastVisible = visibleItems.last()
                    val viewportHeight = listState.layoutInfo.viewportSize.height.toFloat()
                    val lastItemBottom = (lastVisible.offset + lastVisible.size).toFloat()
                    val overhang = (lastItemBottom - viewportHeight).coerceAtLeast(0f)
                    val averageItemHeight =
                        (visibleItems.sumOf { it.size }.toFloat() / visibleItems.size)
                            .coerceAtLeast(1f)
                    val scrollAmount = overhang + averageItemHeight
                    listState.scrollBy(scrollAmount)
                } else {
                    val visibleCount = visibleItems.size.coerceAtLeast(1)
                    val estimatedFirstIndex = (targetIndex - visibleCount + 1).coerceAtLeast(0)
                    listState.scrollToItem(estimatedFirstIndex)
                }
            }
            withTimeoutOrNull(500) {
                snapshotFlow { get(targetBlock.id) }.filterNotNull().first()
            }
            val fineDelta = computeCaretScrollDelta(rope, caretIndex)
            if (fineDelta != null && fineDelta != 0f) {
                listState.scrollBy(fineDelta)
            }
        } else if (initialDelta != 0f) {
            listState.scrollBy(initialDelta)
        }
    }

    /**
     * Compute per-line selection highlight bounds in editor-viewport-local coordinates (for
     * `PresenceOverlay`).
     */
    public fun selectionRectsInViewport(
        rope: TextRope<*>,
        start: Int,
        end: Int,
    ): List<Pair<Offset, Size>> {
        val vpCoords = viewportCoordinates?.takeIf { it.isAttached } ?: return emptyList()
        val s = minOf(start, end).coerceIn(0, rope.length)
        val e = maxOf(start, end).coerceIn(s, rope.length)
        if (s >= e) return emptyList()

        val result = mutableListOf<Pair<Offset, Size>>()
        val sortedVisible = visibleBlocks.sortedBy { it.blockIndex }
        for (layout in sortedVisible) {
            val bStart = layout.charRange.first
            val bEndExclusive =
                if (layout.charRange.isEmpty()) bStart else layout.charRange.last + 1
            if (bEndExclusive <= s || bStart >= e) continue
            val textLen = layout.textLayoutResult.layoutInput.text.length
            val localStart = (s - bStart).coerceIn(0, textLen)
            val localEnd = (e - bStart).coerceIn(localStart, textLen)
            val density = layout.textLayoutResult.layoutInput.density
            val verticalPaddingPx =
                with(density) { DEFAULT_SELECTION_VERTICAL_PADDING_DP.dp.toPx() }

            if (localStart >= localEnd) {
                if (layout.charRange.isEmpty() && bStart in s..<e) {
                    val widthPx = with(density) { DEFAULT_EMPTY_BLOCK_SELECTION_WIDTH_DP.dp.toPx() }
                    val rect =
                        computeEmptyBlockSelectionRect(
                            textLayoutResult = layout.textLayoutResult,
                            verticalPaddingPx = verticalPaddingPx,
                            widthPx = widthPx,
                        )
                    val topLeftInVp =
                        vpCoords.localPositionOf(layout.canvasCoordinates, rect.topLeft)
                    result.add(topLeftInVp to rect.size)
                }
                continue
            }

            for (rect in
                computeLineSegmentRects(
                    textLayoutResult = layout.textLayoutResult,
                    localStart = localStart,
                    localEnd = localEnd,
                    verticalPaddingPx = verticalPaddingPx,
                )) {
                val topLeftInVp = vpCoords.localPositionOf(layout.canvasCoordinates, rect.topLeft)
                result.add(topLeftInVp to rect.size)
            }
        }
        return result
    }

    /**
     * Compute the top and bottom selection line rects in window coordinates for anchoring
     * `EditorInlineActionBar`.
     */
    public fun selectionAnchorBoundsInWindow(
        rope: TextRope<*>,
        range: IntRange,
    ): SelectionOverlayBounds? {
        if (range.isEmpty()) {
            val caretRect = cursorRectInWindow(rope, range.first) ?: return null
            return SelectionOverlayBounds(caretRect, caretRect)
        }
        val selStart = range.first.coerceIn(0, rope.length)
        val selEndExclusive = (range.last + 1).coerceIn(selStart, rope.length)
        val sortedVisible = visibleBlocks.sortedBy { it.blockIndex }
        var firstRect: Rect? = null
        var lastRect: Rect? = null

        for (layout in sortedVisible) {
            val bStart = layout.charRange.first
            val bEndExclusive =
                if (layout.charRange.isEmpty()) bStart else layout.charRange.last + 1
            if (bEndExclusive <= selStart || bStart >= selEndExclusive) continue
            val textLen = layout.textLayoutResult.layoutInput.text.length
            val localStart = (selStart - bStart).coerceIn(0, textLen)
            val localEnd = (selEndExclusive - bStart).coerceIn(localStart, textLen)
            val density = layout.textLayoutResult.layoutInput.density
            val verticalPaddingPx =
                with(density) { DEFAULT_SELECTION_VERTICAL_PADDING_DP.dp.toPx() }

            if (localStart >= localEnd) {
                if (layout.charRange.isEmpty() && bStart in selStart..<selEndExclusive) {
                    val widthPx = with(density) { DEFAULT_EMPTY_BLOCK_SELECTION_WIDTH_DP.dp.toPx() }
                    val lr =
                        computeEmptyBlockSelectionRect(
                            textLayoutResult = layout.textLayoutResult,
                            verticalPaddingPx = verticalPaddingPx,
                            widthPx = widthPx,
                        )
                    val winRect = localRectToWindow(layout.canvasCoordinates, lr)
                    if (firstRect == null) firstRect = winRect
                    lastRect = winRect
                }
                continue
            }

            val lineRects =
                computeLineSegmentRects(
                    textLayoutResult = layout.textLayoutResult,
                    localStart = localStart,
                    localEnd = localEnd,
                    verticalPaddingPx = verticalPaddingPx,
                )
            for (lr in lineRects) {
                val winRect = localRectToWindow(layout.canvasCoordinates, lr)
                if (firstRect == null) firstRect = winRect
                lastRect = winRect
            }
        }
        val top = firstRect ?: return null
        val bottom = lastRect ?: top
        return SelectionOverlayBounds(top, bottom)
    }

    /** Compute the union bounding [Rect] in window coordinates for a semantic pill or link span. */
    public fun spanBoundsInWindow(blockId: BlockId, spanId: SpanId, localRange: IntRange): Rect? {
        val layout = get(blockId) ?: return null
        val pillRects = layout.semanticPillRectsInCanvas[spanId]
        val localRects =
            if (!pillRects.isNullOrEmpty()) {
                pillRects
            } else {
                val textLen = layout.textLayoutResult.layoutInput.text.length
                val s = localRange.first.coerceIn(0, textLen)
                val e = (localRange.last + 1).coerceIn(s, textLen)
                computeLineSegmentRects(layout.textLayoutResult, s, e)
            }
        if (localRects.isEmpty()) return null
        var union = localRectToWindow(layout.canvasCoordinates, localRects.first())
        for (i in 1 until localRects.size) {
            val r = localRectToWindow(layout.canvasCoordinates, localRects[i])
            union =
                Rect(
                    left = minOf(union.left, r.left),
                    top = minOf(union.top, r.top),
                    right = maxOf(union.right, r.right),
                    bottom = maxOf(union.bottom, r.bottom),
                )
        }
        return union
    }

    /**
     * Compute the window [Rect] of a block's header/gutter badge (`SemanticLd` or `CodeLanguage`).
     */
    public fun badgeBoundsInWindow(blockId: BlockId, badgeKind: BlockBadgeKind): Rect? {
        val layout = get(blockId) ?: return null
        val coords =
            when (badgeKind) {
                BlockBadgeKind.SemanticLd -> layout.semanticBadgeCoordinates
                BlockBadgeKind.CodeLanguage -> layout.codeLanguageBadgeCoordinates
            }
        if (coords != null && coords.isAttached) {
            return coords.boundsInWindow()
        }
        return layout.canvasCoordinates.boundsInWindow()
    }

    /**
     * Hit-test a pointer position in editor-viewport-local coordinates into a document character
     * index, plus an optional hit semantic pill [SpanId].
     */
    public data class PointerHitResult(
        public val documentIndex: Int,
        public val blockId: BlockId,
        public val localOffset: Int,
        public val hitSemanticPillSpanId: SpanId? = null,
    )

    public fun hitTestInViewport(viewportOffset: Offset): PointerHitResult? {
        val vpCoords = viewportCoordinates?.takeIf { it.isAttached } ?: return null
        val sorted = visibleBlocks.sortedBy { it.blockIndex }
        if (sorted.isEmpty()) return null

        // Find the visible block containing viewportOffset.y, or clamp to closest visible block
        // vertically
        var targetLayout: VisibleBlockLayout = sorted.first()
        var bestDistance = Float.MAX_VALUE
        for (layout in sorted) {
            val topLeftInVp = vpCoords.localPositionOf(layout.canvasCoordinates, Offset.Zero)
            val height = layout.canvasCoordinates.size.height.toFloat()
            val topY = topLeftInVp.y
            val bottomY = topY + height
            val dist =
                when {
                    viewportOffset.y < topY -> topY - viewportOffset.y
                    viewportOffset.y > bottomY -> viewportOffset.y - bottomY
                    else -> 0f
                }
            if (dist < bestDistance) {
                bestDistance = dist
                targetLayout = layout
                if (dist == 0f) break
            }
        }

        val topLeftInVp = vpCoords.localPositionOf(targetLayout.canvasCoordinates, Offset.Zero)
        val localPos = viewportOffset - topLeftInVp
        val textLen = targetLayout.textLayoutResult.layoutInput.text.length
        val localCharOffset =
            targetLayout.textLayoutResult.getOffsetForPosition(localPos).coerceIn(0, textLen)
        val docIdx = targetLayout.charRange.first + localCharOffset

        // Check if localPos hits any semantic pill rect in this block
        var hitPillId: SpanId? = null
        for ((spanId, rects) in targetLayout.semanticPillRectsInCanvas) {
            if (rects.any { it.contains(localPos) }) {
                hitPillId = spanId
                break
            }
        }

        return PointerHitResult(
            documentIndex = docIdx,
            blockId = targetLayout.blockId,
            localOffset = localCharOffset,
            hitSemanticPillSpanId = hitPillId,
        )
    }

    // =========================================================================
    // VisualNavigationDelegate implementation
    // =========================================================================

    override fun horizontalPositionAt(index: Int): Float? {
        val rope = activeRope ?: return null
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val localOffset =
            (clamped - block.charRange.first).coerceIn(
                0,
                layout.textLayoutResult.layoutInput.text.length,
            )
        return layout.textLayoutResult.getHorizontalPosition(
            localOffset,
            usePrimaryDirection = true,
        )
    }

    override fun resolveVerticalMove(currentIndex: Int, direction: Int, preferredX: Float): Int? {
        val rope = activeRope ?: return null
        val clamped = currentIndex.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val tlr = layout.textLayoutResult
        val localOffset = (clamped - block.charRange.first).coerceIn(0, tlr.layoutInput.text.length)
        val currentVisualLine = tlr.getLineForOffset(localOffset)
        val targetVisualLine = currentVisualLine + direction

        if (targetVisualLine in 0 until tlr.lineCount) {
            val lineCenterY =
                (tlr.getLineTop(targetVisualLine) + tlr.getLineBottom(targetVisualLine)) / 2f
            val newLocal =
                tlr.getOffsetForPosition(Offset(preferredX, lineCenterY))
                    .coerceIn(0, tlr.layoutInput.text.length)
            return block.charRange.first + newLocal
        }

        // Cross into adjacent block if visible in registry
        val adjBlockIndex = block.blockIndex + (if (direction < 0) -1 else 1)
        if (adjBlockIndex < 0 || adjBlockIndex >= rope.blockCount) return currentIndex
        val adjBlock = rope.blockByIndex(adjBlockIndex)
        val adjLayout = get(adjBlock.id) ?: return null
        val adjTlr = adjLayout.textLayoutResult
        val adjVisualLine = if (direction < 0) (adjTlr.lineCount - 1).coerceAtLeast(0) else 0
        val lineCenterY =
            (adjTlr.getLineTop(adjVisualLine) + adjTlr.getLineBottom(adjVisualLine)) / 2f
        val newLocal =
            adjTlr
                .getOffsetForPosition(Offset(preferredX, lineCenterY))
                .coerceIn(0, adjTlr.layoutInput.text.length)
        return adjBlock.charRange.first + newLocal
    }

    override fun resolveVisualLineRange(index: Int): IntRange? {
        val rope = activeRope ?: return null
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val tlr = layout.textLayoutResult
        val localOffset = (clamped - block.charRange.first).coerceIn(0, tlr.layoutInput.text.length)
        val visualLine = tlr.getLineForOffset(localOffset)
        val lineStart = tlr.getLineStart(visualLine)
        val lineEnd = tlr.getLineEnd(visualLine, visibleEnd = true)
        return (block.charRange.first + lineStart)..<(block.charRange.first + lineEnd)
    }

    override fun resolveWordRange(index: Int): IntRange? {
        val rope = activeRope ?: return null
        val clamped = index.coerceIn(0, rope.length)
        val block = rope.blockAt(clamped)
        val layout = get(block.id) ?: return null
        val tlr = layout.textLayoutResult
        val textLen = tlr.layoutInput.text.length
        if (textLen == 0) return block.charRange.first..<block.charRange.first
        val localOffset =
            (clamped - block.charRange.first).coerceIn(0, (textLen - 1).coerceAtLeast(0))
        val wb = tlr.getWordBoundary(localOffset)
        return (block.charRange.first + wb.start)..<(block.charRange.first + wb.end)
    }

    private fun localRectToWindow(coords: LayoutCoordinates, localRect: Rect): Rect {
        val topLeft = coords.localToWindow(localRect.topLeft)
        val bottomRight = coords.localToWindow(localRect.bottomRight)
        return Rect(topLeft, bottomRight)
    }

    public companion object {
        public const val DEFAULT_SELECTION_VERTICAL_PADDING_DP: Float = 2f
        public const val DEFAULT_EMPTY_BLOCK_SELECTION_WIDTH_DP: Float = 8f
        private const val MIN_SELECTION_DIMENSION_PX: Float = 2f

        /**
         * Group contiguous characters in `[localStart, localEnd)` on the same visual line into
         * horizontal segment [Rect]s, applying vertical padding to the outer edges of the selection
         * range to avoid double-blending overlaps between adjacent lines.
         */
        public fun computeLineSegmentRects(
            textLayoutResult: TextLayoutResult,
            localStart: Int,
            localEnd: Int,
            verticalInsetPx: Float = 0f,
            verticalPaddingPx: Float = 0f,
        ): List<Rect> {
            val textLen = textLayoutResult.layoutInput.text.length
            val s = localStart.coerceIn(0, textLen)
            val e = localEnd.coerceIn(s, textLen)
            if (s >= e) return emptyList()

            val startLine = textLayoutResult.getLineForOffset(s)
            val endLine = textLayoutResult.getLineForOffset((e - 1).coerceAtLeast(s))
            val rects = ArrayList<Rect>(endLine - startLine + 1)

            for (line in startLine..endLine) {
                val segStart = maxOf(s, textLayoutResult.getLineStart(line))
                val segEnd = minOf(e, textLayoutResult.getLineEnd(line, visibleEnd = false))
                if (segStart >= segEnd) continue

                val firstBox = textLayoutResult.getBoundingBox(segStart)
                val lastBox = textLayoutResult.getBoundingBox((segEnd - 1).coerceAtLeast(segStart))
                val left = minOf(firstBox.left, lastBox.left)
                val right =
                    maxOf(firstBox.right, lastBox.right)
                        .coerceAtLeast(left + MIN_SELECTION_DIMENSION_PX)

                val lineTopPad = if (line == startLine) verticalPaddingPx else 0f
                val lineBottomPad = if (line == endLine) verticalPaddingPx else 0f

                val top = textLayoutResult.getLineTop(line) + verticalInsetPx - lineTopPad
                val bottom =
                    (textLayoutResult.getLineBottom(line) - verticalInsetPx + lineBottomPad)
                        .coerceAtLeast(top + MIN_SELECTION_DIMENSION_PX)
                rects.add(Rect(left = left, top = top, right = right, bottom = bottom))
            }
            return rects
        }

        /** Compute a placeholder selection [Rect] for an empty block inside an active selection. */
        public fun computeEmptyBlockSelectionRect(
            textLayoutResult: TextLayoutResult,
            verticalPaddingPx: Float = 0f,
            widthPx: Float = 0f,
        ): Rect {
            val lineTop = textLayoutResult.getLineTop(0) - verticalPaddingPx
            val lineBottom =
                (textLayoutResult.getLineBottom(0) + verticalPaddingPx).coerceAtLeast(
                    lineTop + MIN_SELECTION_DIMENSION_PX,
                )
            return Rect(left = 0f, top = lineTop, right = widthPx, bottom = lineBottom)
        }
    }
}

/** Preferred placement mode for anchored editor popups. */
public enum class OverlayPreferredPlacement {
    AboveCenter,
    BelowStart,
    BelowCenter,
}

/**
 * Shared [PopupPositionProvider] for all floating editor overlays (`EditorInlineActionBar`,
 * `SlashCommandMenuView`, `MdLdCompletionPopup`, `LinkEditorPopover`, `QuadInspectorPopover`, and
 * `CodeLanguagePickerPopover`), implementing horizontal viewport clamping and automatic vertical
 * top/bottom flip when near viewport boundaries.
 */
public class EditorOverlayPositionProvider(
    public val anchorRectInWindow: IntRect,
    public val viewportBoundsInWindow: IntRect,
    public val preferredPlacement: OverlayPreferredPlacement,
    public val verticalGapPx: Int,
    public val horizontalMarginPx: Int,
    public val fallbackBottomAnchorY: Int = anchorRectInWindow.bottom,
) : PopupPositionProvider {

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val effectiveViewport =
            if (viewportBoundsInWindow.width > 0 && viewportBoundsInWindow.height > 0) {
                viewportBoundsInWindow
            } else {
                IntRect(0, 0, windowSize.width, windowSize.height)
            }

        // 1. Horizontal calculation & viewport clamping
        val rawX =
            when (preferredPlacement) {
                OverlayPreferredPlacement.AboveCenter,
                OverlayPreferredPlacement.BelowCenter -> {
                    anchorRectInWindow.left +
                        (anchorRectInWindow.width - popupContentSize.width) / 2
                }
                OverlayPreferredPlacement.BelowStart -> {
                    if (layoutDirection == LayoutDirection.Ltr) {
                        anchorRectInWindow.left
                    } else {
                        anchorRectInWindow.right - popupContentSize.width
                    }
                }
            }
        val minX = effectiveViewport.left + horizontalMarginPx
        val maxX =
            (effectiveViewport.right - popupContentSize.width - horizontalMarginPx).coerceAtLeast(
                minX,
            )
        val clampedX = rawX.coerceIn(minX, maxX)

        // 2. Vertical calculation & automatic top/bottom flip
        val minY = effectiveViewport.top + horizontalMarginPx
        val maxY =
            (effectiveViewport.bottom - popupContentSize.height - horizontalMarginPx).coerceAtLeast(
                minY,
            )

        val clampedY =
            when (preferredPlacement) {
                OverlayPreferredPlacement.AboveCenter -> {
                    val aboveY = anchorRectInWindow.top - verticalGapPx - popupContentSize.height
                    if (aboveY >= minY) {
                        aboveY.coerceIn(minY, maxY)
                    } else {
                        val belowY = fallbackBottomAnchorY + verticalGapPx
                        belowY.coerceIn(minY, maxY)
                    }
                }
                OverlayPreferredPlacement.BelowStart,
                OverlayPreferredPlacement.BelowCenter -> {
                    val belowY = anchorRectInWindow.bottom + verticalGapPx
                    if (
                        belowY + popupContentSize.height <=
                            effectiveViewport.bottom - horizontalMarginPx
                    ) {
                        belowY.coerceIn(minY, maxY)
                    } else {
                        val aboveY =
                            anchorRectInWindow.top - verticalGapPx - popupContentSize.height
                        aboveY.coerceIn(minY, maxY)
                    }
                }
            }

        return IntOffset(clampedX, clampedY)
    }

    public companion object {
        public fun fromFloatRects(
            anchorRect: Rect,
            viewportBounds: Rect,
            preferredPlacement: OverlayPreferredPlacement,
            verticalGapPx: Int,
            horizontalMarginPx: Int,
            fallbackBottomAnchorY: Float = anchorRect.bottom,
        ): EditorOverlayPositionProvider =
            EditorOverlayPositionProvider(
                anchorRectInWindow = anchorRect.toIntRect(),
                viewportBoundsInWindow = viewportBounds.toIntRect(),
                preferredPlacement = preferredPlacement,
                verticalGapPx = verticalGapPx,
                horizontalMarginPx = horizontalMarginPx,
                fallbackBottomAnchorY = fallbackBottomAnchorY.roundToInt(),
            )
    }
}

public fun Rect.toIntRect(): IntRect =
    IntRect(
        left = left.roundToInt(),
        top = top.roundToInt(),
        right = right.roundToInt(),
        bottom = bottom.roundToInt(),
    )
