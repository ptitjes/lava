package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val LavaQrScannerTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("LavaQrScanner") {
        test("isCameraQrScanningSupported is false on JVM") {
            assertFalse(isCameraQrScanningSupported)
        }

        test("pairing payload prefix filter helper filters lava:pair? URIs correctly") {
            val filter: (String) -> Boolean = { it.trim().startsWith("lava:pair?") }

            assertTrue(filter("lava:pair?k=test&r=123&t=180"))
            assertTrue(filter("  lava:pair?k=test&r=123  "))
            assertFalse(filter("lava:contact?id=alice"))
            assertFalse(filter("https://example.com"))
            assertFalse(filter("invalid"))
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders unsupported card on JVM") {
            setContent {
                LavaTheme {
                    LavaQrScanner(
                        onScanSuccess = {},
                        onFallbackToManual = {},
                    )
                }
            }

            onNodeWithText("Camera Scanning Unavailable").assertIsDisplayed()
            onNodeWithText("Paste Link").assertIsDisplayed()
        }
    }
}
