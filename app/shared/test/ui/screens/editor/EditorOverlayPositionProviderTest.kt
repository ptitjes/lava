package io.github.ptitjes.lava.editor

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.screens.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.screens.editor.layout.OverlayPreferredPlacement
import kotlin.test.assertEquals

val EditorOverlayPositionProviderTest by testSuite {

    testSuite("EditorOverlayPositionProvider placement, flip, and clamping") {
        val viewport = IntRect(left = 0, top = 0, right = 800, bottom = 600)
        val windowSize = IntSize(800, 600)
        val popupSize = IntSize(width = 200, height = 40)

        test("AboveCenter places popup centered above anchor when space permits, and flips below fallbackBottomAnchorY when clipped at top.") {
            // Ample space above: anchor at y=200..220, x=300..400 (center=350)
            // Popup width=200 -> x = 350 - 100 = 250; y = 200 - 8 - 40 = 152
            val ampleProvider = EditorOverlayPositionProvider(
                anchorRectInWindow = IntRect(left = 300, top = 200, right = 400, bottom = 220),
                viewportBoundsInWindow = viewport,
                preferredPlacement = OverlayPreferredPlacement.AboveCenter,
                verticalGapPx = 8,
                horizontalMarginPx = 8,
                fallbackBottomAnchorY = 240,
            )
            assertEquals(
                IntOffset(250, 152),
                ampleProvider.calculatePosition(IntRect.Zero, windowSize, LayoutDirection.Ltr, popupSize),
            )

            // Clipped at top: anchor at y=20..40 -> aboveY = 20 - 8 - 40 = -28 (< minY 8)
            // Flips below fallbackBottomAnchorY (60) + 8 = 68
            val clippedTopProvider = EditorOverlayPositionProvider(
                anchorRectInWindow = IntRect(left = 300, top = 20, right = 400, bottom = 40),
                viewportBoundsInWindow = viewport,
                preferredPlacement = OverlayPreferredPlacement.AboveCenter,
                verticalGapPx = 8,
                horizontalMarginPx = 8,
                fallbackBottomAnchorY = 60,
            )
            assertEquals(
                IntOffset(250, 68),
                clippedTopProvider.calculatePosition(IntRect.Zero, windowSize, LayoutDirection.Ltr, popupSize),
            )
        }

        test("BelowStart and BelowCenter place below anchor when space permits, flip above when near bottom, and clamp horizontally.") {
            // BelowStart near right edge: anchor at x=700..720, y=100..120
            // rawX = 700, clamped to 800 - 200 - 8 = 592; y = 120 + 4 = 124
            val belowStartRightEdge = EditorOverlayPositionProvider(
                anchorRectInWindow = IntRect(left = 700, top = 100, right = 720, bottom = 120),
                viewportBoundsInWindow = viewport,
                preferredPlacement = OverlayPreferredPlacement.BelowStart,
                verticalGapPx = 4,
                horizontalMarginPx = 8,
            )
            assertEquals(
                IntOffset(592, 124),
                belowStartRightEdge.calculatePosition(IntRect.Zero, windowSize, LayoutDirection.Ltr, popupSize),
            )

            // BelowCenter near bottom edge: anchor at x=10..30 (clamps to minX=8), y=560..580
            // belowY = 580 + 4 = 584 (584 + 40 = 624 > 600 - 8), so flips above: 560 - 4 - 40 = 516
            val belowCenterBottomEdge = EditorOverlayPositionProvider(
                anchorRectInWindow = IntRect(left = 10, top = 560, right = 30, bottom = 580),
                viewportBoundsInWindow = viewport,
                preferredPlacement = OverlayPreferredPlacement.BelowCenter,
                verticalGapPx = 4,
                horizontalMarginPx = 8,
            )
            assertEquals(
                IntOffset(8, 516),
                belowCenterBottomEdge.calculatePosition(IntRect.Zero, windowSize, LayoutDirection.Ltr, popupSize),
            )
        }
    }
}
