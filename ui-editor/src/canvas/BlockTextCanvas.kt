package io.github.ptitjes.lava.ui.editor.canvas

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.editor.layout.IncrementalLayoutCache
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.EditorSelection
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import io.github.ptitjes.lava.core.editor.syntax.SyntaxTokenCategory
import io.github.ptitjes.lava.core.sync.PresenceCaret
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayout
import io.github.ptitjes.lava.ui.contracts.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.editor.layout.BlockLayoutKey
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.max

public data class ResolvedRemoteCaret(
    public val caret: PresenceCaret,
    public val resolvedOffset: Int,
    public val selectionStart: Int?,
    public val selectionEnd: Int?,
    public val opacity: Float,
)

public val LocalRemoteCarets:
    androidx.compose.runtime.ProvidableCompositionLocal<List<ResolvedRemoteCaret>> =
    compositionLocalOf {
        emptyList()
    }

internal const val DEFAULT_CARET_WIDTH_DP: Float = 2f
internal const val DEFAULT_CARET_MIN_HEIGHT_DP: Float = 16f
internal const val CARET_TOP_ANCHOR_RADIUS_DP: Float = 3f

internal data class CaretLineGeometry(
    val x: Float,
    val top: Float,
    val bottom: Float,
    val strokeWidth: Float,
)

internal fun computeCaretLineGeometry(
    cursorRect: Rect,
    strokeWidth: Float,
    minHeight: Float,
    maxX: Float? = null,
): CaretLineGeometry {
    val halfStroke = strokeWidth / 2f
    val x =
        if (maxX != null) {
            cursorRect.left.coerceIn(halfStroke, (maxX - halfStroke).coerceAtLeast(halfStroke))
        } else {
            cursorRect.left
        }
    return CaretLineGeometry(
        x = x,
        top = cursorRect.top,
        bottom = cursorRect.bottom.coerceAtLeast(cursorRect.top + minHeight),
        strokeWidth = strokeWidth,
    )
}

/**
 * Hoisted caret blink animation state shared across all visible blocks in the editor viewport.
 *
 * Maintains a continuous 1000ms blink cycle (500ms on, 500ms off) synchronized across block
 * boundaries so moving the cursor does not reset the blink phase to 0ms. Returns 0f when [enabled]
 * is `false` (e.g., in [EditorMode.View] mode).
 */
@Composable
public fun rememberCaretBlinkAlpha(enabled: Boolean = true): Float {
    if (!enabled) return 0f
    val infiniteTransition = rememberInfiniteTransition(label = "editor_caret_blink")
    val caretAlpha by
        infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = 0f,
            animationSpec =
                infiniteRepeatable(
                    animation =
                        keyframes {
                            durationMillis = 1000
                            1f at 0
                            1f at 499
                            0f at 500
                            0f at 1000
                        },
                    repeatMode = RepeatMode.Restart,
                ),
            label = "caret_alpha",
        )
    return caretAlpha
}

/**
 * Lightweight custom `Canvas` composable for a single virtualized block (`BlockRange` or
 * `RichBlockRange`).
 *
 * - Measures its [AnnotatedString] through [layoutCache] (`IncrementalLayoutCache<BlockLayoutKey,
 *   TextLayoutResult>`) so untouched blocks hit the cache in $O(1)$.
 * - Draws block-local selection highlights, zero-offset `Semantic Pill` capsule
 *   backgrounds/borders/underlines, cached [TextLayoutResult] glyphs, and the blinking caret bar
 *   (in [EditorMode.Edit]).
 * - Registers its [VisibleBlockLayout] in [layoutRegistry] on positioning and unregisters on
 *   disposal.
 */
@Composable
public fun BlockTextCanvas(
    blockId: BlockId,
    blockIndex: Int,
    charRange: IntRange,
    blockText: String,
    styledRuns: BlockStyledRuns,
    textStyle: TextStyle,
    selection: EditorSelection,
    editorMode: EditorMode,
    imeOverlay: BlockImeOverlay?,
    layoutCache: IncrementalLayoutCache<Any, Any>,
    layoutRegistry: VisibleBlockLayoutRegistry,
    modifier: Modifier = Modifier,
    placeholderText: String? = null,
    highlightedSpanId: SpanId? = null,
    highlightPulseAlpha: Float = 0f,
    caretAlpha: Float = 1f,
    textMeasurer: TextMeasurer = rememberTextMeasurer(),
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val codeMonoFontFamily = typography.codeMono.fontFamily
    val codeFontFeatureSettings = typography.codeMono.fontFeatureSettings
    val isDark = colors.isDark
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val remoteCarets = LocalRemoteCarets.current

    val annotatedText =
        remember(
            blockText,
            styledRuns,
            imeOverlay,
            colors,
            codeMonoFontFamily,
            codeFontFeatureSettings,
        ) {
            buildBlockAnnotatedString(
                rawBlockText = blockText,
                styledRuns = styledRuns,
                imeOverlay = imeOverlay,
                colors = colors,
                codeMonoFontFamily = codeMonoFontFamily,
                codeFontFeatureSettings = codeFontFeatureSettings,
            )
        }

    // Caret inside this block check
    val blockStart = charRange.first
    val blockEndInclusive = if (charRange.isEmpty()) blockStart else charRange.last + 1
    val caretInThisBlock =
        editorMode == EditorMode.Edit &&
            selection.isCollapsed &&
            selection.focus.index in blockStart..blockEndInclusive &&
            // If caret is at a newline boundary, belong to the block whose charRange contains or
            // ends at focus.index
            (charRange.isEmpty() && selection.focus.index == blockStart ||
                !charRange.isEmpty() && selection.focus.index in blockStart..charRange.last + 1)

    DisposableEffect(blockId) {
        onDispose {
            layoutRegistry.unregisterBlock(blockId)
        }
    }

    BoxWithConstraints(
        modifier =
            modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Text).semantics(
                mergeDescendants = true,
            ) {
                text = AnnotatedString(blockText)
                contentDescription = "block_${blockIndex}_$blockText"
            },
    ) {
        val maxWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val layoutKey =
            remember(
                blockText,
                styledRuns,
                imeOverlay,
                textStyle,
                colors,
                codeMonoFontFamily,
                codeFontFeatureSettings,
                maxWidthPx,
                density,
                layoutDirection,
            ) {
                BlockLayoutKey(
                    text = blockText,
                    styledRuns = styledRuns,
                    imeComposition = imeOverlay,
                    textStyle = textStyle,
                    colors = colors,
                    maxWidthPx = maxWidthPx,
                    density = density,
                    layoutDirection = layoutDirection,
                    codeMonoFontFamily = codeMonoFontFamily,
                    codeFontFeatureSettings = codeFontFeatureSettings,
                )
            }

        val textLayoutResult =
            remember(blockId, layoutKey) {
                layoutCache.getOrPut(blockId, layoutKey) {
                    textMeasurer.measure(
                        text = annotatedText,
                        style = textStyle.copy(color = colors.textPrimary),
                        constraints = Constraints(maxWidth = maxWidthPx),
                    )
                } as TextLayoutResult
            }

        val pillRectsBySpanId =
            remember(textLayoutResult, styledRuns.semanticPills, density) {
                if (styledRuns.semanticPills.isEmpty()) {
                    emptyMap()
                } else {
                    val insetPx = with(density) { 1.dp.toPx() }
                    styledRuns.semanticPills.associate { pill ->
                        val s = pill.localRange.first
                        val e = if (pill.localRange.isEmpty()) s else pill.localRange.last + 1
                        pill.spanId to
                            VisibleBlockLayoutRegistry.computeLineSegmentRects(
                                textLayoutResult = textLayoutResult,
                                localStart = s,
                                localEnd = e,
                                verticalInsetPx = insetPx,
                            )
                    }
                }
            }

        val placeholderLayoutResult =
            remember(
                placeholderText,
                blockText.isEmpty(),
                imeOverlay == null,
                textStyle,
                colors,
                maxWidthPx,
            ) {
                if (blockText.isEmpty() && imeOverlay == null && !placeholderText.isNullOrEmpty()) {
                    textMeasurer.measure(
                        text = AnnotatedString(placeholderText),
                        style = textStyle.copy(color = colors.textMuted),
                        constraints = Constraints(maxWidth = maxWidthPx),
                    )
                } else {
                    null
                }
            }

        val minHeightPx = with(density) { 22.dp.roundToPx() }
        val measuredHeightPx = max(textLayoutResult.size.height, minHeightPx)
        val measuredHeightDp = with(density) { measuredHeightPx.toDp() }

        Canvas(
            modifier =
                Modifier.fillMaxWidth().height(measuredHeightDp).onGloballyPositioned { canvasCoords
                    ->
                    layoutRegistry.registerBlock(
                        VisibleBlockLayout(
                            blockId = blockId,
                            blockIndex = blockIndex,
                            charRange = charRange,
                            textLayoutResult = textLayoutResult,
                            canvasCoordinates = canvasCoords,
                            semanticPillRectsInCanvas = pillRectsBySpanId,
                        ),
                    )
                },
        ) {
            // 1. Draw block-local selection highlight if selection overlaps this block
            if (!selection.isCollapsed) {
                val selStart = selection.minIndex
                val selEndExclusive = selection.maxIndex
                if (blockEndInclusive > selStart && blockStart < selEndExclusive) {
                    val textLen = textLayoutResult.layoutInput.text.length
                    val localSelStart = (selStart - blockStart).coerceIn(0, textLen)
                    val localSelEnd =
                        (selEndExclusive - blockStart).coerceIn(localSelStart, textLen)
                    val verticalPaddingPx =
                        with(density) {
                            VisibleBlockLayoutRegistry.DEFAULT_SELECTION_VERTICAL_PADDING_DP.dp
                                .toPx()
                        }
                    if (localSelStart < localSelEnd) {
                        val selRects =
                            VisibleBlockLayoutRegistry.computeLineSegmentRects(
                                textLayoutResult = textLayoutResult,
                                localStart = localSelStart,
                                localEnd = localSelEnd,
                                verticalPaddingPx = verticalPaddingPx,
                            )
                        for (rect in selRects) {
                            drawRect(
                                color = colors.highlightBackground,
                                topLeft = rect.topLeft,
                                size = rect.size,
                            )
                        }
                    } else if (charRange.isEmpty() && blockStart in selStart..<selEndExclusive) {
                        // Highlight empty line inside multi-block selection
                        val widthPx =
                            with(density) {
                                VisibleBlockLayoutRegistry.DEFAULT_EMPTY_BLOCK_SELECTION_WIDTH_DP.dp
                                    .toPx()
                            }
                        val emptyRect =
                            VisibleBlockLayoutRegistry.computeEmptyBlockSelectionRect(
                                textLayoutResult = textLayoutResult,
                                verticalPaddingPx = verticalPaddingPx,
                                widthPx = widthPx,
                            )
                        drawRect(
                            color = colors.highlightBackground,
                            topLeft = emptyRect.topLeft,
                            size = emptyRect.size,
                        )
                    }
                }
            }

            // 1b. Draw remote collaborator selection highlights behind glyphs
            if (remoteCarets.isNotEmpty()) {
                val selectionAlpha = if (isDark) 0.24f else 0.18f
                val cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                val verticalPaddingPx =
                    with(density) {
                        VisibleBlockLayoutRegistry.DEFAULT_SELECTION_VERTICAL_PADDING_DP.dp.toPx()
                    }
                val textLen = textLayoutResult.layoutInput.text.length
                for (remote in remoteCarets) {
                    val s = remote.selectionStart ?: continue
                    val e = remote.selectionEnd ?: continue
                    val selStart = minOf(s, e)
                    val selEndExclusive = maxOf(s, e)
                    if (selStart >= selEndExclusive) continue
                    if (blockEndInclusive <= selStart || blockStart >= selEndExclusive) continue
                    val color =
                        CollaboratorThemeColors.colorForSlot(remote.caret.colorIndex, isDark)
                            .copy(alpha = selectionAlpha * remote.opacity)
                    val localSelStart = (selStart - blockStart).coerceIn(0, textLen)
                    val localSelEnd =
                        (selEndExclusive - blockStart).coerceIn(localSelStart, textLen)
                    if (localSelStart < localSelEnd) {
                        val selRects =
                            VisibleBlockLayoutRegistry.computeLineSegmentRects(
                                textLayoutResult = textLayoutResult,
                                localStart = localSelStart,
                                localEnd = localSelEnd,
                                verticalPaddingPx = verticalPaddingPx,
                            )
                        for (rect in selRects) {
                            drawRoundRect(
                                color = color,
                                topLeft = rect.topLeft,
                                size = rect.size,
                                cornerRadius = cornerRadius,
                            )
                        }
                    } else if (charRange.isEmpty() && blockStart in selStart..<selEndExclusive) {
                        val widthPx =
                            with(density) {
                                VisibleBlockLayoutRegistry.DEFAULT_EMPTY_BLOCK_SELECTION_WIDTH_DP.dp
                                    .toPx()
                            }
                        val emptyRect =
                            VisibleBlockLayoutRegistry.computeEmptyBlockSelectionRect(
                                textLayoutResult = textLayoutResult,
                                verticalPaddingPx = verticalPaddingPx,
                                widthPx = widthPx,
                            )
                        drawRoundRect(
                            color = color,
                            topLeft = emptyRect.topLeft,
                            size = emptyRect.size,
                            cornerRadius = cornerRadius,
                        )
                    }
                }
            }

            // 2. Draw zero-offset Semantic Pill capsules, borders, and dotted underlines behind
            // glyphs
            for (pill in styledRuns.semanticPills) {
                val rects = pillRectsBySpanId[pill.spanId] ?: continue
                val isPulsed = highlightedSpanId == pill.spanId && highlightPulseAlpha > 0.01f
                drawSemanticPillDecorations(
                    rects = rects,
                    role = pill.role,
                    colors = colors,
                    isPulsed = isPulsed,
                    pulseAlpha = highlightPulseAlpha,
                )
            }

            // 3. Draw placeholder (if empty) or measured text glyphs
            if (placeholderLayoutResult != null) {
                drawText(placeholderLayoutResult)
            } else {
                drawText(textLayoutResult)
            }

            // 3b. Draw remote collaborator carets and top anchor diamonds (locked to text glyphs)
            if (remoteCarets.isNotEmpty()) {
                val textLen = textLayoutResult.layoutInput.text.length
                val strokeWidth = DEFAULT_CARET_WIDTH_DP.dp.toPx()
                val minHeight = DEFAULT_CARET_MIN_HEIGHT_DP.dp.toPx()
                val anchorRadius = CARET_TOP_ANCHOR_RADIUS_DP.dp.toPx()
                for (remote in remoteCarets) {
                    val idx = remote.resolvedOffset
                    val inThisBlock =
                        if (charRange.isEmpty()) {
                            idx == blockStart
                        } else {
                            idx in blockStart..charRange.last + 1
                        }
                    if (!inThisBlock) continue
                    val localOffset = (idx - blockStart).coerceIn(0, textLen)
                    val cursorRect = textLayoutResult.getCursorRect(localOffset)
                    val geometry =
                        computeCaretLineGeometry(
                            cursorRect = cursorRect,
                            strokeWidth = strokeWidth,
                            minHeight = minHeight,
                            maxX = size.width,
                        )
                    val color =
                        CollaboratorThemeColors.colorForSlot(remote.caret.colorIndex, isDark)
                            .copy(alpha = remote.opacity)
                    drawLine(
                        color = color,
                        start = Offset(geometry.x, geometry.top),
                        end = Offset(geometry.x, geometry.bottom),
                        strokeWidth = geometry.strokeWidth,
                    )
                    val anchorPath =
                        Path().apply {
                            moveTo(geometry.x, geometry.top - anchorRadius)
                            lineTo(geometry.x + anchorRadius, geometry.top)
                            lineTo(geometry.x, geometry.top + anchorRadius)
                            lineTo(geometry.x - anchorRadius, geometry.top)
                            close()
                        }
                    drawPath(anchorPath, color)
                }
            }

            // 4. Draw blinking caret bar when in Edit mode and collapsed caret is in this block
            if (caretInThisBlock && caretAlpha > 0.05f) {
                val imeShift =
                    if (
                        imeOverlay != null &&
                            selection.focus.index - blockStart >= imeOverlay.offsetInBlock
                    ) {
                        imeOverlay.composingText.length
                    } else {
                        0
                    }
                val localCaretOffset =
                    ((selection.focus.index - blockStart) + imeShift).coerceIn(
                        0,
                        textLayoutResult.layoutInput.text.length,
                    )
                val cursorRect = textLayoutResult.getCursorRect(localCaretOffset)
                val geometry =
                    computeCaretLineGeometry(
                        cursorRect = cursorRect,
                        strokeWidth = DEFAULT_CARET_WIDTH_DP.dp.toPx(),
                        minHeight = DEFAULT_CARET_MIN_HEIGHT_DP.dp.toPx(),
                        maxX = size.width,
                    )
                drawLine(
                    color = colors.accentPrimary.copy(alpha = caretAlpha),
                    start = Offset(geometry.x, geometry.top),
                    end = Offset(geometry.x, geometry.bottom),
                    strokeWidth = geometry.strokeWidth,
                )
            }
        }
    }
}

private fun DrawScope.drawSemanticPillDecorations(
    rects: List<Rect>,
    role: MdLdSemanticRole,
    colors: LavaColors,
    isPulsed: Boolean,
    pulseAlpha: Float,
) {
    val (bgColor, borderColor, fgColor) =
        when (role) {
            MdLdSemanticRole.Subject ->
                Triple(
                    colors.pillSubjectBackground,
                    colors.pillSubjectBorder,
                    colors.pillSubjectForeground,
                )
            MdLdSemanticRole.Predicate ->
                Triple(
                    colors.pillPredicateBackground,
                    colors.pillPredicateBorder,
                    colors.pillPredicateForeground,
                )
            MdLdSemanticRole.ClassAnnotation ->
                Triple(
                    colors.pillClassBackground,
                    colors.pillClassBorder,
                    colors.pillClassForeground,
                )
        }

    val cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    val borderStroke = Stroke(width = if (isPulsed) 2.dp.toPx() else 1.dp.toPx())
    val dottedStroke = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()), 0f)

    for (rect in rects) {
        val padded =
            Rect(
                left = rect.left.coerceAtLeast(0f),
                top = rect.top,
                right = rect.right,
                bottom = rect.bottom,
            )
        drawRoundRect(
            color =
                if (isPulsed) colors.accentPrimary.copy(alpha = 0.28f * pulseAlpha) else bgColor,
            topLeft = padded.topLeft,
            size = padded.size,
            cornerRadius = cornerRadius,
        )
        drawRoundRect(
            color = if (isPulsed) colors.accentPrimary else borderColor,
            topLeft = padded.topLeft,
            size = padded.size,
            cornerRadius = cornerRadius,
            style = borderStroke,
        )
        // Subtle dotted bottom underline along the pill baseline
        val underlineY = padded.bottom - 1.dp.toPx()
        drawLine(
            color = fgColor.copy(alpha = 0.7f),
            start = Offset(padded.left + 2.dp.toPx(), underlineY),
            end =
                Offset(
                    (padded.right - 2.dp.toPx()).coerceAtLeast(padded.left + 2.dp.toPx()),
                    underlineY,
                ),
            strokeWidth = 1.dp.toPx(),
            pathEffect = dottedStroke,
        )
    }
}

/**
 * Construct the [AnnotatedString] for a single block from its [rawBlockText], [styledRuns], and
 * optional [imeOverlay], preserving 1:1 character offsets when `imeOverlay == null`.
 */
public fun buildBlockAnnotatedString(
    rawBlockText: String,
    styledRuns: BlockStyledRuns,
    imeOverlay: BlockImeOverlay?,
    colors: LavaColors,
    codeMonoFontFamily: FontFamily? = FontFamily.Monospace,
    codeFontFeatureSettings: String? = null,
): AnnotatedString {
    val isHeading = styledRuns.blockKind is io.github.ptitjes.lava.core.text.md.MdBlockKind.Heading

    return buildAnnotatedString {
        val effectiveText =
            if (imeOverlay == null || imeOverlay.composingText.isEmpty()) {
                rawBlockText
            } else {
                val ins = imeOverlay.offsetInBlock.coerceIn(0, rawBlockText.length)
                rawBlockText.substring(0, ins) +
                    imeOverlay.composingText +
                    rawBlockText.substring(ins)
            }
        append(effectiveText)

        val imeOffset = imeOverlay?.offsetInBlock?.coerceIn(0, rawBlockText.length) ?: Int.MAX_VALUE
        val imeShift = imeOverlay?.composingText?.length ?: 0

        fun shiftOffset(localIdx: Int): Int =
            if (imeShift > 0 && localIdx >= imeOffset) localIdx + imeShift else localIdx

        // 1. Apply syntax highlighting token spans
        for (token in styledRuns.syntaxTokens) {
            if (token.range.isEmpty()) continue
            val s = shiftOffset(token.range.first).coerceIn(0, effectiveText.length)
            val e = shiftOffset(token.range.last + 1).coerceIn(s, effectiveText.length)
            if (s < e) {
                addStyle(syntaxTokenSpanStyle(token.category, colors), s, e)
            }
        }

        // 2. Apply inline formatting and semantic foreground spans
        for (run in styledRuns.inlineRuns) {
            if (run.localRange.isEmpty()) continue
            val s = shiftOffset(run.localRange.first).coerceIn(0, effectiveText.length)
            val e = shiftOffset(run.localRange.last + 1).coerceIn(s, effectiveText.length)
            if (s < e) {
                val decorations = mutableListOf<TextDecoration>()
                if (run.underline || run.linkUrl != null) decorations.add(TextDecoration.Underline)
                if (run.strikethrough) decorations.add(TextDecoration.LineThrough)
                val combinedDecoration =
                    if (decorations.isEmpty()) null else TextDecoration.combine(decorations)

                val fgColor =
                    when {
                        run.semanticRole == MdLdSemanticRole.Subject -> colors.pillSubjectForeground
                        run.semanticRole == MdLdSemanticRole.Predicate ->
                            colors.pillPredicateForeground
                        run.semanticRole == MdLdSemanticRole.ClassAnnotation ->
                            colors.pillClassForeground
                        run.linkUrl != null -> colors.accentPrimary
                        else -> Color.Unspecified
                    }
                val bgColor =
                    run.highlightColor?.toBackgroundColor(colors)
                        ?: if (run.inlineCode) colors.surfaceContainer else Color.Unspecified
                val weight =
                    when {
                        run.bold -> if (isHeading) FontWeight.Black else FontWeight.Bold
                        run.semanticRole != null -> FontWeight.Medium
                        else -> null
                    }
                val letterSpacing = if (run.semanticRole != null) 0.5.sp else TextUnit.Unspecified
                addStyle(
                    SpanStyle(
                        color = fgColor,
                        background = bgColor,
                        fontWeight = weight,
                        fontStyle = if (run.italic) FontStyle.Italic else null,
                        fontFamily = if (run.inlineCode) codeMonoFontFamily else null,
                        fontFeatureSettings = if (run.inlineCode) codeFontFeatureSettings else null,
                        textDecoration = combinedDecoration,
                        letterSpacing = letterSpacing,
                    ),
                    s,
                    e,
                )
            }
        }

        // 3. Apply IME composition underline overlay if active
        if (imeOverlay != null && imeShift > 0) {
            val s = imeOffset.coerceIn(0, effectiveText.length)
            val e = (imeOffset + imeShift).coerceIn(s, effectiveText.length)
            if (s < e) {
                addStyle(
                    SpanStyle(
                        color = colors.accentPrimary,
                        background = colors.accentMuted.copy(alpha = 0.25f),
                        textDecoration = TextDecoration.Underline,
                    ),
                    s,
                    e,
                )
            }
        }
    }
}

public fun MdHighlightColor.toBackgroundColor(colors: LavaColors): Color =
    when (this) {
        MdHighlightColor.Yellow -> colors.highlightYellow
        MdHighlightColor.Green -> colors.highlightGreen
        MdHighlightColor.Blue -> colors.highlightBlue
        MdHighlightColor.Pink -> colors.highlightPink
        MdHighlightColor.Purple -> colors.highlightPurple
        MdHighlightColor.Orange -> colors.highlightOrange
    }

private fun syntaxTokenSpanStyle(category: SyntaxTokenCategory, colors: LavaColors): SpanStyle =
    when (category) {
        SyntaxTokenCategory.Keyword,
        SyntaxTokenCategory.BooleanOrNull ->
            SpanStyle(color = colors.syntaxKeyword, fontWeight = FontWeight.Medium)
        SyntaxTokenCategory.TypeIdentifier -> SpanStyle(color = colors.syntaxType)
        SyntaxTokenCategory.FunctionCall -> SpanStyle(color = colors.syntaxFunction)
        SyntaxTokenCategory.StringLiteral -> SpanStyle(color = colors.syntaxString)
        SyntaxTokenCategory.NumberLiteral -> SpanStyle(color = colors.syntaxNumber)
        SyntaxTokenCategory.Comment ->
            SpanStyle(color = colors.syntaxComment, fontStyle = FontStyle.Italic)
        SyntaxTokenCategory.AnnotationOrDirective -> SpanStyle(color = colors.syntaxAnnotation)
        SyntaxTokenCategory.PropertyOrPredicate -> SpanStyle(color = colors.syntaxProperty)
        SyntaxTokenCategory.IriOrCurie -> SpanStyle(color = colors.pillSubjectForeground)
        SyntaxTokenCategory.Operator,
        SyntaxTokenCategory.Punctuation -> SpanStyle(color = colors.syntaxPunctuation)
    }
