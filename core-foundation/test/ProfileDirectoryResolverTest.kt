package io.github.ptitjes.lava.core.foundation.storage

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

val ProfileDirectoryResolverTest by testSuite {
    test("resolves standard and custom profile directories") {
        val resolver = ProfileDirectoryResolver("/data/app")

        assertEquals("/data/app/profiles/default", resolver.resolve("default"))
        assertEquals("/data/app/profiles/work-profile_1", resolver.resolve("work-profile_1"))
        assertEquals("/custom/path/profiles/test", resolver.resolve("test", baseDirectory = "/custom/path/"))
    }

    test("validates profile name") {
        val resolver = ProfileDirectoryResolver("/data/app")

        assertFailsWith<IllegalArgumentException> {
            resolver.resolve("")
        }
        assertFailsWith<IllegalArgumentException> {
            resolver.resolve("   ")
        }
        assertFailsWith<IllegalArgumentException> {
            resolver.resolve("../malicious")
        }
        assertFailsWith<IllegalArgumentException> {
            resolver.resolve("profile with spaces")
        }
    }
}
