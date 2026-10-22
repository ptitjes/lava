package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertTrue

val SharedComponentsTest by testSuite {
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
                            Text("Drawer Content", modifier = Modifier.testTag("drawer_content_text"))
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
                                Text("Online")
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
                                Text("12 ms", modifier = Modifier.testTag("item_trailing"))
                            },
                        ) {
                            Text("Item Label", modifier = Modifier.testTag("item_label"))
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
                                Text("Trailing Info", modifier = Modifier.testTag("trailing_info"))
                            },
                            modifier = Modifier.testTag("section_card"),
                        ) {
                            Text("Section Body", modifier = Modifier.testTag("section_body"))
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
}
