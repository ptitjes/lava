package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import kotlin.test.assertTrue

val PlatformJvmTest by testSuite {
    test("reports a non-blank platform app graph.") {
        val graph = getPlatformAppGraph()
        try {
            assertTrue(graph.peerId.isNotBlank())
        } finally {
            graph.close()
        }
    }
}
