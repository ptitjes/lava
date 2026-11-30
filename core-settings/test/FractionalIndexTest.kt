package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertTrue

val FractionalIndexTest by testSuite {
    test("initial, before, after, and between maintain strict lexicographic order.") {
        val k0 = FractionalIndex.initial()
        val kBefore = FractionalIndex.before(k0)
        val kAfter = FractionalIndex.after(k0)
        val kMidLeft = FractionalIndex.between(kBefore, k0)
        val kMidRight = FractionalIndex.between(k0, kAfter)

        assertTrue(kBefore < k0)
        assertTrue(k0 < kAfter)
        assertTrue(kBefore < kMidLeft && kMidLeft < k0)
        assertTrue(k0 < kMidRight && kMidRight < kAfter)
    }

    test("repeated midpoint insertions at the same boundary never lose precision.") {
        var left = FractionalIndex.initial()
        val right = FractionalIndex.after(left)
        val keys = mutableListOf(left)
        repeat(200) {
            val mid = FractionalIndex.between(left, right)
            assertTrue(left < mid, "Expected $left < $mid at step $it")
            assertTrue(mid < right, "Expected $mid < $right at step $it")
            keys.add(mid)
            left = mid
        }
        assertTrue(keys.zipWithNext().all { (a, b) -> a < b })
    }

    test("repeated prepend before minimal boundary never loses precision.") {
        var current = "01"
        repeat(100) {
            val prev = FractionalIndex.before(current)
            assertTrue(prev < current, "Expected $prev < $current at step $it")
            current = prev
        }
    }

    test("repeated append after maximal boundary never loses precision.") {
        var current = "z"
        repeat(100) {
            val next = FractionalIndex.after(current)
            assertTrue(current < next, "Expected $current < $next at step $it")
            current = next
        }
    }
}
