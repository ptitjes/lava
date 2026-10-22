package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import kotlin.test.assertTrue

val PlatformWasmJsTest by testSuite {
    test("reports a non-blank platform app graph.") {
        assertTrue(getPlatformAppGraph().engine.peerId.isNotBlank())
    }
}
