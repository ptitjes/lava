package io.github.ptitjes.lava.ui.editor.layout

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import io.github.ptitjes.lava.core.editor.model.BlockImeOverlay
import io.github.ptitjes.lava.core.editor.style.BlockStyledRuns
import io.github.ptitjes.lava.ui.theme.LavaColors
import kotlin.math.roundToInt

/**
 * Immutable layout cache key capturing all inputs that affect glyph measurement for a single block.
 */
internal data class BlockLayoutKey(
    val text: String,
    val styledRuns: BlockStyledRuns,
    val imeComposition: BlockImeOverlay?,
    val textStyle: TextStyle,
    val colors: LavaColors,
    val maxWidthPx: Int,
    val density: Density,
    val layoutDirection: LayoutDirection,
    val codeMonoFontFamily: FontFamily? = null,
    val codeFontFeatureSettings: String? = null,
)

/** Preferred placement mode for anchored editor popups. */
internal enum class OverlayPreferredPlacement {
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
internal class EditorOverlayPositionProvider(
    val anchorRectInWindow: IntRect,
    val viewportBoundsInWindow: IntRect,
    val preferredPlacement: OverlayPreferredPlacement,
    val verticalGapPx: Int,
    val horizontalMarginPx: Int,
    val fallbackBottomAnchorY: Int = anchorRectInWindow.bottom,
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

    companion object {
        fun fromFloatRects(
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

internal fun Rect.toIntRect(): IntRect =
    IntRect(
        left = left.roundToInt(),
        top = top.roundToInt(),
        right = right.roundToInt(),
        bottom = bottom.roundToInt(),
    )
