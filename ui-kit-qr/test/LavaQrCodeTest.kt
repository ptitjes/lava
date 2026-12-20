package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme

val LavaQrCodeTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("LavaQrCode component") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders with default parameters and content description") {
            setContent {
                LavaTheme {
                    LavaQrCode(
                        data = "lava:pair?k=ephemeralKey12345",
                        modifier = Modifier.size(200.dp).testTag("qr_code"),
                        contentDescription = "Pairing QR Code",
                    )
                }
            }

            onNodeWithTag("qr_code").assertIsDisplayed()
            onNodeWithContentDescription("Pairing QR Code").assertIsDisplayed()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders with showLogo false and custom error correction") {
            setContent {
                LavaTheme {
                    LavaQrCode(
                        data = "lava:contact?k=peerPublicKey67890",
                        modifier = Modifier.size(150.dp).testTag("qr_code_no_logo"),
                        errorCorrection = LavaQrErrorCorrection.Medium,
                        showLogo = false,
                    )
                }
            }

            onNodeWithTag("qr_code_no_logo").assertIsDisplayed()
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders various payload types and lengths") {
            val longPayload = "lava:contact?id=alice&pk=0123456789abcdef0123456789abcdef&name=Alice%20Smith&desc=Collaborator"
            setContent {
                LavaTheme {
                    LavaQrCode(
                        data = longPayload,
                        modifier = Modifier.size(250.dp).testTag("qr_code_long"),
                        errorCorrection = LavaQrErrorCorrection.High,
                        showLogo = true,
                    )
                }
            }

            onNodeWithTag("qr_code_long").assertIsDisplayed()
        }
    }
}
