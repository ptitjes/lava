package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val PlatformJvmTest by testSuite {
    test("reports a non-blank platform app graph.") {
        val (coreGraph, appGraph) = JvmAppGraphs.createInMemory()
        coreGraph.start()
        try {
            assertTrue(coreGraph.peerId.isNotBlank())
            assertNotNull(appGraph.circuit)
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }
}
