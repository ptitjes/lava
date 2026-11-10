package io.github.ptitjes.lava.ui.screens.editor.toolbar

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.theme.LavaTheme

val EditorIconsTest by testSuite {
    testSuite("EditorIcons component") {
        test("renders all material vector icons") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Column {
                            UndoIcon(modifier = Modifier.testTag("icon_undo"))
                            RedoIcon(modifier = Modifier.testTag("icon_redo"))
                            LinkIcon(modifier = Modifier.testTag("icon_link"))
                            ClearFormattingIcon(modifier = Modifier.testTag("icon_clear_formatting"))
                            BulletListIcon(modifier = Modifier.testTag("icon_bullet_list"))
                            OrderedListIcon(modifier = Modifier.testTag("icon_ordered_list"))
                            TaskListIcon(modifier = Modifier.testTag("icon_task_list"))
                            QuoteIcon(modifier = Modifier.testTag("icon_quote"))
                            CalloutIcon(modifier = Modifier.testTag("icon_callout"))
                            CodeBlockIcon(modifier = Modifier.testTag("icon_code_block"))
                            CutIcon(modifier = Modifier.testTag("icon_cut"))
                            CopyIcon(modifier = Modifier.testTag("icon_copy"))
                            PasteIcon(modifier = Modifier.testTag("icon_paste"))
                            SelectAllIcon(modifier = Modifier.testTag("icon_select_all"))
                            EditModeIcon(modifier = Modifier.testTag("icon_edit_mode"))
                            ViewModeIcon(modifier = Modifier.testTag("icon_view_mode"))
                            PresenceDensityIcon(
                                density = PresenceDensity.FullAwareness,
                                modifier = Modifier.testTag("icon_presence_full"),
                            )
                            PresenceDensityIcon(
                                density = PresenceDensity.SubtleGutter,
                                modifier = Modifier.testTag("icon_presence_subtle"),
                            )
                            PresenceDensityIcon(
                                density = PresenceDensity.DistractionFree,
                                modifier = Modifier.testTag("icon_presence_distraction_free"),
                            )
                            IncognitoIcon(
                                isIncognito = true,
                                modifier = Modifier.testTag("icon_incognito_true"),
                            )
                            IncognitoIcon(
                                isIncognito = false,
                                modifier = Modifier.testTag("icon_incognito_false"),
                            )
                        }
                    }
                }

                onNodeWithTag("icon_undo").assertIsDisplayed()
                onNodeWithTag("icon_redo").assertIsDisplayed()
                onNodeWithTag("icon_link").assertIsDisplayed()
                onNodeWithTag("icon_clear_formatting").assertIsDisplayed()
                onNodeWithTag("icon_bullet_list").assertIsDisplayed()
                onNodeWithTag("icon_ordered_list").assertIsDisplayed()
                onNodeWithTag("icon_task_list").assertIsDisplayed()
                onNodeWithTag("icon_quote").assertIsDisplayed()
                onNodeWithTag("icon_callout").assertIsDisplayed()
                onNodeWithTag("icon_code_block").assertIsDisplayed()
                onNodeWithTag("icon_cut").assertIsDisplayed()
                onNodeWithTag("icon_copy").assertIsDisplayed()
                onNodeWithTag("icon_paste").assertIsDisplayed()
                onNodeWithTag("icon_select_all").assertIsDisplayed()
                onNodeWithTag("icon_edit_mode").assertIsDisplayed()
                onNodeWithTag("icon_view_mode").assertIsDisplayed()
                onNodeWithTag("icon_presence_full").assertIsDisplayed()
                onNodeWithTag("icon_presence_subtle").assertIsDisplayed()
                onNodeWithTag("icon_presence_distraction_free").assertIsDisplayed()
                onNodeWithTag("icon_incognito_true").assertIsDisplayed()
                onNodeWithTag("icon_incognito_false").assertIsDisplayed()
            }
        }
    }
}
