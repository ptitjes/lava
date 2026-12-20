package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val EditorToolbarButtonTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("EditorToolbarButton component") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders label and handles click callback") {
            var clicked = false

            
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("respects enabled state and tooltip configuration") {
            var clicked = false

            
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders active button state") {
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

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("CompactEditorToolbarIsland delivers button clicks without falling through") {
            var boldClicked = false
            var selectedMode = EditorMode.Edit
            var backgroundClicked = false

            setContent {
                LavaTheme {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier =
                                Modifier.fillMaxSize().clickable { backgroundClicked = true },
                        )
                        CompactEditorToolbarIsland(
                            mode = selectedMode,
                            canUndo = true,
                            canRedo = false,
                            onUndo = {},
                            onRedo = {},
                            onModeChange = { selectedMode = it },
                            modifier = Modifier.align(Alignment.BottomCenter),
                            formattingActions = {
                                EditorToolbarButton(
                                    icon = { BoldIcon() },
                                    tooltip = "Bold",
                                    testTag = "toolbar_bold",
                                    onClick = { boldClicked = true },
                                )
                            },
                        )
                    }
                }
            }

            onNodeWithTag("toolbar_bold").performClick()
            assertTrue(boldClicked)
            assertFalse(backgroundClicked)

            onNodeWithTag("toolbar_mode_view", useUnmergedTree = true).performClick()
            assertEquals(EditorMode.View, selectedMode)
            assertFalse(backgroundClicked)
        }
    }
}
