package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val PlatformTest by testSuite {
    testSuite("Platform") {
        test("reports a non-blank name.") {
            assertTrue(getPlatform().name.isNotBlank())
        }
    }

    testSuite("Greeting") {
        test("interpolates the platform name.") {
            assertEquals("Hello, ${getPlatform().name}!", Greeting().greet())
        }
    }
}
