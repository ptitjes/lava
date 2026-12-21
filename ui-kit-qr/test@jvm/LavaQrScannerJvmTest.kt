package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertFalse

val LavaQrScannerJvmTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("LavaQrScanner JVM") {
        test("isCameraQrScanningSupported is false on JVM") {
            assertFalse(isCameraQrScanningSupported)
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
