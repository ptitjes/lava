package io.github.ptitjes.lava.ui.editor

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.editor.canvas.CARET_BLINK_INTERVAL_MS
import io.github.ptitjes.lava.ui.editor.canvas.rememberCaretBlinkAlpha
import io.github.ptitjes.lava.ui.testing.composeUiTest
import kotlin.test.assertEquals

val CaretBlinkUiTest by
    testSuite(testConfig = TestConfig.composeUiTest()) {
        testSuite("Caret blink alpha") {
            @OptIn(ExperimentalTestApi::class)
            composeUiTest("starts visible and alternates on a 500ms blink cycle when idle.") {
                mainClock.autoAdvance = false
                var alphaProvider: () -> Float = { -1f }

                setContent { alphaProvider = rememberCaretBlinkAlpha(enabled = true, resetKey = 0) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 50L)
                assertEquals(1f, alphaProvider())

                mainClock.advanceTimeBy(100L)
                assertEquals(0f, alphaProvider())

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                assertEquals(1f, alphaProvider())
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("becomes immediately visible when moved while hidden and resumes blinking when idle.") {
                mainClock.autoAdvance = false
                var caretKey by mutableStateOf(0)
                var alphaProvider: () -> Float = { -1f }

                setContent { alphaProvider = rememberCaretBlinkAlpha(enabled = true, resetKey = caretKey) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())

                // Wait until the caret blinks off.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alphaProvider())

                // Moving the caret resets it to visible on the next frame without waiting for the off phase.
                caretKey = 1
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())

                // Stays visible for a full on-interval before blinking off again when idle.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 50L)
                assertEquals(1f, alphaProvider())

                mainClock.advanceTimeBy(100L)
                assertEquals(0f, alphaProvider())

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                assertEquals(1f, alphaProvider())
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("stays continuously visible during repeated moves faster than the blink interval.") {
                mainClock.autoAdvance = false
                var caretKey by mutableStateOf(0)
                var alphaProvider: () -> Float = { -1f }

                setContent { alphaProvider = rememberCaretBlinkAlpha(enabled = true, resetKey = caretKey) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())

                repeat(4) { step ->
                    mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 100L)
                    assertEquals(1f, alphaProvider())
                    caretKey = step + 1
                    mainClock.advanceTimeByFrame()
                    assertEquals(1f, alphaProvider())
                }

                // Once idle, it blinks off after a full interval.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alphaProvider())
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("returns 0f when disabled and restarts visible when re-enabled.") {
                mainClock.autoAdvance = false
                var enabled by mutableStateOf(true)
                var alphaProvider: () -> Float = { -1f }

                setContent { alphaProvider = rememberCaretBlinkAlpha(enabled = enabled, resetKey = 0) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alphaProvider())

                enabled = false
                mainClock.advanceTimeByFrame()
                assertEquals(0f, alphaProvider())

                enabled = true
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alphaProvider())
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("does not recompose caller when blink alpha toggles on idle intervals.") {
                mainClock.autoAdvance = false
                var recompositions = 0
                var alphaProvider: () -> Float = { -1f }

                setContent {
                    SideEffect { recompositions++ }
                    alphaProvider = rememberCaretBlinkAlpha(enabled = true, resetKey = 0)
                }
                mainClock.advanceTimeByFrame()
                assertEquals(1, recompositions)
                assertEquals(1f, alphaProvider())

                repeat(4) { step ->
                    mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                    val expected = if (step % 2 == 0) 0f else 1f
                    assertEquals(expected, alphaProvider())
                }

                assertEquals(1, recompositions, "Blink ticks must not trigger caller recomposition")
            }
        }
    }
