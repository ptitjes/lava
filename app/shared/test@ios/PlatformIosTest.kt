package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.IosAppGraphs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val PlatformIosTest by testSuite {
    test("reports a non-blank platform app graph.") {
        val (coreGraph, appGraph) = IosAppGraphs.createInMemory()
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
