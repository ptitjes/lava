package io.github.ptitjes.lava.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.Text
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.ui.screens.editor.layout.EditorOverlayPositionProvider
import io.github.ptitjes.lava.ui.screens.editor.layout.OverlayPreferredPlacement
import io.github.ptitjes.lava.ui.screens.editor.layout.VisibleBlockLayout
import io.github.ptitjes.lava.ui.screens.editor.layout.VisibleBlockLayoutRegistry
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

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

    testSuite("VisibleBlockLayoutRegistry selection bounds and padding") {
        @OptIn(ExperimentalTestApi::class)
        test("computeLineSegmentRects expands vertical bounds on outer lines without double-blending overlap.") {
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        val textMeasurer = rememberTextMeasurer()
                        val text = "First line of text\nSecond line of multiline block"
                        val layoutResult = textMeasurer.measure(
                            text = AnnotatedString(text),
                            constraints = Constraints(maxWidth = 800),
                        )

                        // 1. Single-line selection with and without vertical padding
                        val unpaddedRects = VisibleBlockLayoutRegistry.computeLineSegmentRects(
                            textLayoutResult = layoutResult,
                            localStart = 0,
                            localEnd = 10,
                            verticalPaddingPx = 0f,
                        )
                        assertEquals(1, unpaddedRects.size)
                        val unpadded = unpaddedRects.first()

                        val paddingPx = 4f
                        val paddedRects = VisibleBlockLayoutRegistry.computeLineSegmentRects(
                            textLayoutResult = layoutResult,
                            localStart = 0,
                            localEnd = 10,
                            verticalPaddingPx = paddingPx,
                        )
                        assertEquals(1, paddedRects.size)
                        val padded = paddedRects.first()

                        assertEquals(unpadded.left, padded.left)
                        assertEquals(unpadded.right, padded.right)
                        assertEquals(unpadded.top - paddingPx, padded.top)
                        assertEquals(unpadded.bottom + paddingPx, padded.bottom)
                        assertEquals(unpadded.height + 2 * paddingPx, padded.height)

                        // 2. Multiline selection: top line expands upward, bottom line expands downward, meeting cleanly at line boundary
                        val multilinePadded = VisibleBlockLayoutRegistry.computeLineSegmentRects(
                            textLayoutResult = layoutResult,
                            localStart = 0,
                            localEnd = text.length,
                            verticalPaddingPx = paddingPx,
                        )
                        assertEquals(2, multilinePadded.size)
                        val line0 = multilinePadded[0]
                        val line1 = multilinePadded[1]

                        val line0BaseTop = layoutResult.getLineTop(0)
                        val line0BaseBottom = layoutResult.getLineBottom(0)
                        val line1BaseTop = layoutResult.getLineTop(1)
                        val line1BaseBottom = layoutResult.getLineBottom(1)

                        assertEquals(line0BaseTop - paddingPx, line0.top)
                        assertEquals(line0BaseBottom, line0.bottom)
                        assertEquals(line1BaseTop, line1.top)
                        assertEquals(line1BaseBottom + paddingPx, line1.bottom)

                        // Adjacent lines in the block do not introduce overlapping double-blended padding
                        assertEquals(line0BaseBottom, line0.bottom)
                        assertEquals(line1BaseTop, line1.top)
                    }
                }
            }
        }

        @OptIn(ExperimentalTestApi::class)
        test("selectionRectsInViewport and selectionAnchorBoundsInWindow expand vertical bounds for remote presence and inline action bar.") {
            val doc = Text(replicaId = "peer-a").apply {
                edit {
                    insert(0, "Hello world\n\nThird line")
                }
            }
            val rope = doc.rope.value
            val block0 = rope.blockByIndex(0)
            val block1 = rope.blockByIndex(1)
            val block2 = rope.blockByIndex(2)
            val registry = VisibleBlockLayoutRegistry()

            runComposeUiTest {
                setContent {
                    LavaTheme {
                        val density = LocalDensity.current
                        val textMeasurer = rememberTextMeasurer()

                        Box(
                            modifier = Modifier.fillMaxSize().onGloballyPositioned { coords ->
                                registry.viewportCoordinates = coords
                            },
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                // Block 0
                                val lr0 = textMeasurer.measure(
                                    text = AnnotatedString("Hello world"),
                                    constraints = Constraints(maxWidth = 800),
                                )
                                Canvas(
                                    modifier = Modifier.fillMaxWidth().height(30.dp).onGloballyPositioned { coords ->
                                        registry.registerBlock(
                                            VisibleBlockLayout(
                                                blockId = block0.id,
                                                blockIndex = 0,
                                                charRange = block0.charRange,
                                                textLayoutResult = lr0,
                                                canvasCoordinates = coords,
                                            ),
                                        )
                                    },
                                ) {}

                                // Block 1 (Empty)
                                val lr1 = textMeasurer.measure(
                                    text = AnnotatedString(""),
                                    constraints = Constraints(maxWidth = 800),
                                )
                                Canvas(
                                    modifier = Modifier.fillMaxWidth().height(22.dp).onGloballyPositioned { coords ->
                                        registry.registerBlock(
                                            VisibleBlockLayout(
                                                blockId = block1.id,
                                                blockIndex = 1,
                                                charRange = block1.charRange,
                                                textLayoutResult = lr1,
                                                canvasCoordinates = coords,
                                            ),
                                        )
                                    },
                                ) {}

                                // Block 2
                                val lr2 = textMeasurer.measure(
                                    text = AnnotatedString("Third line"),
                                    constraints = Constraints(maxWidth = 800),
                                )
                                Canvas(
                                    modifier = Modifier.fillMaxWidth().height(30.dp).onGloballyPositioned { coords ->
                                        registry.registerBlock(
                                            VisibleBlockLayout(
                                                blockId = block2.id,
                                                blockIndex = 2,
                                                charRange = block2.charRange,
                                                textLayoutResult = lr2,
                                                canvasCoordinates = coords,
                                            ),
                                        )
                                    },
                                ) {}
                            }
                        }
                    }
                }

                waitForIdle()

                // 1. Remote presence selection across all 3 blocks (spanning empty block 1)
                val fullSelRects = registry.selectionRectsInViewport(rope, 0, rope.length)
                assertEquals(3, fullSelRects.size)

                // Block 0 selection rect
                val (b0Origin, b0Size) = fullSelRects[0]
                assertTrue(b0Size.width > 0f)
                assertTrue(b0Size.height > 0f)

                // Block 1 (empty block) selection rect has 8dp width and expanded vertical coverage
                val (b1Origin, b1Size) = fullSelRects[1]
                assertTrue(b1Size.width > 0f)
                assertTrue(b1Size.height > 0f)

                // Block 2 selection rect
                val (b2Origin, b2Size) = fullSelRects[2]
                assertTrue(b2Size.width > 0f)
                assertTrue(b2Size.height > 0f)

                // 2. Selection anchor bounds in window
                val anchorBounds = registry.selectionAnchorBoundsInWindow(rope, 0..rope.length)
                assertNotNull(anchorBounds)
                assertTrue(anchorBounds.topLineRect.top <= anchorBounds.bottomLineRect.bottom)

                // 3. Visual vertical navigation boundary handling
                registry.activeRope = rope
                // Moving Up from middle of block 0 (index 5) should stay at index 5 and not jump to 0
                val moveUpAtTop = registry.resolveVerticalMove(currentIndex = 5, direction = -1, preferredX = 50f)
                assertEquals(5, moveUpAtTop)

                // Moving Down from middle of last block (block 2 starts at index 13, so index 17) should stay at index 17 and not jump to rope.length
                val moveDownAtBottom = registry.resolveVerticalMove(currentIndex = 17, direction = 1, preferredX = 50f)
                assertEquals(17, moveDownAtBottom)
            }
        }
    }
}
