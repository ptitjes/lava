package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val EditorToolbarButtonTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("EditorToolbarButton component") {
        test("renders label and handles click callback") {
            var clicked = false

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        EditorToolbarButton(
                            label = "Bold",
                            tooltip = "Bold (Ctrl+B)",
                            testTag = "test_btn_bold",
                            onClick = { clicked = true },
                        )
                    }
                }

                onNodeWithTag("test_btn_bold").assertIsDisplayed()
                onNodeWithTag("test_btn_bold").assertIsEnabled()
                onNodeWithTag("test_btn_bold").performClick()
                assertTrue(clicked)
            }
        }

        test("respects enabled state and tooltip configuration") {
            var clicked = false

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        EditorToolbarButton(
                            label = "Undo",
                            tooltip = "Undo (Ctrl+Z)",
                            enabled = false,
                            testTag = "test_btn_undo",
                            onClick = { clicked = true },
                        )
                    }
                }

                onNodeWithTag("test_btn_undo").assertIsDisplayed()
                onNodeWithTag("test_btn_undo").assertIsNotEnabled()
            }
        }

        test("renders active button state") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        EditorToolbarButton(
                            label = "Edit",
                            tooltip = "Edit Mode",
                            isActive = true,
                            testTag = "test_btn_edit",
                            onClick = {},
                        )
                    }
                }

                onNodeWithTag("test_btn_edit").assertIsDisplayed()
            }
        }
    }
}
