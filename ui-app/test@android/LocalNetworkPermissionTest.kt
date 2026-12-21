package io.github.ptitjes.lava.net

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val LocalNetworkPermissionTest by testSuite {
    test("defines the Android 17 ACCESS_LOCAL_NETWORK permission name.") {
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", ACCESS_LOCAL_NETWORK_PERMISSION)
        assertEquals(37, ACCESS_LOCAL_NETWORK_MIN_SDK)
    }

    test("requires runtime permission only on API 37 and above.") {
        assertFalse(requiresLocalNetworkPermission(sdkInt = 31))
        assertFalse(requiresLocalNetworkPermission(sdkInt = 36))
        assertTrue(requiresLocalNetworkPermission(sdkInt = 37))
        assertTrue(requiresLocalNetworkPermission(sdkInt = 38))
    }
}
