package io.github.ptitjes.lava.core.foundation.coalescing

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

val CoalescingTest by testSuite {
    test("debounceQuery transforms items") {
        runTest {
            val flow = flowOf("a", "b", "c")
            val result = flow.debounceQuery(debounceMs = 0L) { it.uppercase() }.toList()
            assertEquals(listOf("A", "B", "C"), result)
        }
    }

    test("framePaced delivers paced items") {
        runTest {
            val flow = flow {
                emit(1)
                delay(50)
                emit(2)
            }
            val result = flow.framePaced(frameDurationMs = 10L).toList()
            assertEquals(listOf(1, 2), result)
        }
    }

    test("framePaced conflates bursts") {
        runTest {
            val flow = flowOf(1, 2, 3)
            val result = flow.framePaced(frameDurationMs = 50L).toList()
            assertEquals(listOf(1, 3), result)
        }
    }
}
