package io.github.ptitjes.lava.ui.editor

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
                var alpha = -1f

                setContent { alpha = rememberCaretBlinkAlpha(enabled = true, resetKey = 0) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 50L)
                assertEquals(1f, alpha)

                mainClock.advanceTimeBy(100L)
                assertEquals(0f, alpha)

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                assertEquals(1f, alpha)
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("becomes immediately visible when moved while hidden and resumes blinking when idle.") {
                mainClock.autoAdvance = false
                var caretKey by mutableStateOf(0)
                var alpha = -1f

                setContent { alpha = rememberCaretBlinkAlpha(enabled = true, resetKey = caretKey) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)

                // Wait until the caret blinks off.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alpha)

                // Moving the caret resets it to visible on the next frame without waiting for the off phase.
                caretKey = 1
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)

                // Stays visible for a full on-interval before blinking off again when idle.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 50L)
                assertEquals(1f, alpha)

                mainClock.advanceTimeBy(100L)
                assertEquals(0f, alpha)

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS)
                assertEquals(1f, alpha)
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("stays continuously visible during repeated moves faster than the blink interval.") {
                mainClock.autoAdvance = false
                var caretKey by mutableStateOf(0)
                var alpha = -1f

                setContent { alpha = rememberCaretBlinkAlpha(enabled = true, resetKey = caretKey) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)

                repeat(4) { step ->
                    mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS - 100L)
                    assertEquals(1f, alpha)
                    caretKey = step + 1
                    mainClock.advanceTimeByFrame()
                    assertEquals(1f, alpha)
                }

                // Once idle, it blinks off after a full interval.
                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alpha)
            }

            @OptIn(ExperimentalTestApi::class)
            composeUiTest("returns 0f when disabled and restarts visible when re-enabled.") {
                mainClock.autoAdvance = false
                var enabled by mutableStateOf(true)
                var alpha = -1f

                setContent { alpha = rememberCaretBlinkAlpha(enabled = enabled, resetKey = 0) }
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)

                mainClock.advanceTimeBy(CARET_BLINK_INTERVAL_MS + 50L)
                assertEquals(0f, alpha)

                enabled = false
                mainClock.advanceTimeByFrame()
                assertEquals(0f, alpha)

                enabled = true
                mainClock.advanceTimeByFrame()
                assertEquals(1f, alpha)
            }
        }
    }
