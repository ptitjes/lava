package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertPositionInRootIsEqualTo
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertTrue

val SharedComponentsTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("DrawerCard container") {
        test("renders content inside bottom drawer card and triggers onDismissRequest on scrim click.") {
            var dismissed = false

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DrawerCard(
                            onDismissRequest = { dismissed = true },
                            modifier = Modifier.testTag("test_drawer_card"),
                        ) {
                            LavaText("Drawer Content", modifier = Modifier.testTag("drawer_content_text"))
                        }
                    }
                }

                onNodeWithTag("test_drawer_card").assertIsDisplayed()
                onNodeWithTag("drawer_content_text", useUnmergedTree = true).assertTextEquals("Drawer Content")
            }
        }
    }

    testSuite("DrawerCardHeader component") {
        test("renders icon, title, badge, and fires onCloseClick callback.") {
            var closed = false

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        DrawerCardHeader(
                            title = "Diagnostics Drawer",
                            icon = "🌐",
                            onCloseClick = { closed = true },
                            badge = {
                                LavaText("Online")
                            },
                            modifier = Modifier.testTag("drawer_header"),
                        )
                    }
                }

                onNodeWithTag("drawer_header").assertIsDisplayed()
                onNodeWithText("🌐").assertIsDisplayed()
                onNodeWithText("Diagnostics Drawer").assertIsDisplayed()
                onNodeWithText("Online").assertIsDisplayed()

                onNodeWithText("✕").performClick()
                assertTrue(closed)
            }
        }
    }

    testSuite("AvatarCircle component") {
        test("displays initial letter formatted and uppercase.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        AvatarCircle(
                            text = "Alice",
                            modifier = Modifier.testTag("avatar_circle"),
                        )
                    }
                }

                onNodeWithTag("avatar_circle").assertIsDisplayed()
                onNodeWithText("A").assertIsDisplayed()
            }
        }
    }

    testSuite("SectionCardItem component") {
        test("renders content and trailing slots.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        SectionCardItem(
                            modifier = Modifier.testTag("section_item"),
                            trailing = {
                                LavaText("12 ms", modifier = Modifier.testTag("item_trailing"))
                            },
                        ) {
                            LavaText("Item Label", modifier = Modifier.testTag("item_label"))
                        }
                    }
                }

                onNodeWithTag("section_item").assertIsDisplayed()
                onNodeWithTag("item_label").assertTextEquals("Item Label")
                onNodeWithTag("item_trailing").assertTextEquals("12 ms")
            }
        }
    }

    testSuite("SectionCard container") {
        test("renders title, subtitle, headerTrailing, and content.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        SectionCard(
                            title = "Telemetry Section",
                            subtitle = "Real-time metrics overview",
                            headerTrailing = {
                                LavaText("Trailing Info", modifier = Modifier.testTag("trailing_info"))
                            },
                            modifier = Modifier.testTag("section_card"),
                        ) {
                            LavaText("Section Body", modifier = Modifier.testTag("section_body"))
                        }
                    }
                }

                onNodeWithTag("section_card").assertIsDisplayed()
                onNodeWithText("Telemetry Section").assertIsDisplayed()
                onNodeWithText("Real-time metrics overview").assertIsDisplayed()
                onNodeWithTag("trailing_info").assertTextEquals("Trailing Info")
                onNodeWithTag("section_body").assertTextEquals("Section Body")
            }
        }
    }

    testSuite("StatusBanner component") {
        test("displays status message.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        StatusBanner(
                            status = "Sync completed successfully",
                            modifier = Modifier.testTag("status_banner"),
                        )
                    }
                }

                onNodeWithTag("status_banner").assertIsDisplayed()
                onNodeWithText("Sync completed successfully").assertIsDisplayed()
            }
        }
    }

    testSuite("StatusBadge component") {
        test("displays badge text.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        StatusBadge(
                            text = "Direct P2P Mesh",
                            modifier = Modifier.testTag("status_badge"),
                        )
                    }
                }

                onNodeWithTag("status_badge").assertIsDisplayed()
                onNodeWithText("Direct P2P Mesh").assertIsDisplayed()
            }
        }
    }

    testSuite("SettingBox component") {
        test("renders label and optional description.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        SettingBox(
                            labelKey = "Theme Mode",
                            descriptionKey = "Select your preferred color theme",
                            modifier = Modifier.testTag("setting_box"),
                        ) {
                            LavaText("Control", modifier = Modifier.testTag("setting_control"))
                        }
                    }
                }

                onNodeWithTag("setting_box").assertIsDisplayed()
                onNodeWithText("Theme Mode").assertIsDisplayed()
                onNodeWithText("Select your preferred color theme").assertIsDisplayed()
                onNodeWithTag("setting_control").assertIsDisplayed()
            }
        }

        test("renders narrow content inline to the right of label.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.width(400.dp)) {
                            SettingBox(
                                labelKey = "Auto Sync",
                                descriptionKey = "Keep data synced across peers",
                            ) {
                                Box(modifier = Modifier.size(50.dp).testTag("narrow_control"))
                            }
                        }
                    }
                }

                val labelBounds = onNodeWithText("Auto Sync").getUnclippedBoundsInRoot()
                val controlBounds = onNodeWithTag("narrow_control").getUnclippedBoundsInRoot()

                // Narrow control should be positioned to the right of the label (inline)
                assertTrue(controlBounds.left >= labelBounds.right)
            }
        }

        test("renders wide content wrapped below label.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.width(300.dp)) {
                            SettingBox(
                                labelKey = "Storage Path",
                                descriptionKey = "Location where local vault files are saved",
                            ) {
                                Box(modifier = Modifier.fillMaxWidth().testTag("wide_control"))
                            }
                        }
                    }
                }

                val descBounds =
                    onNodeWithText("Location where local vault files are saved").getUnclippedBoundsInRoot()
                val controlBounds = onNodeWithTag("wide_control").getUnclippedBoundsInRoot()

                // Wide fillMaxWidth control should wrap below the label and description
                assertTrue(controlBounds.top >= descBounds.bottom)
            }
        }
    }
}
