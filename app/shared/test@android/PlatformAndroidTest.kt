package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertTrue

val PlatformAndroidTest by testSuite {
    test("reports a non-blank platform name.") {
        assertTrue(getPlatform().name.isNotBlank())
    }
}
