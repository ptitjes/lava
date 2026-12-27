package io.github.ptitjes.lava.ui.editor.toolbar

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.icons.EditorIcons

val EditorIconsTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("EditorIcons component") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders all material vector icons") {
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
                            CalloutIcon(
                                kind = MdCalloutKind.Note,
                                modifier = Modifier.testTag("icon_callout_note"),
                            )
                            CalloutIcon(
                                kind = MdCalloutKind.Tip,
                                modifier = Modifier.testTag("icon_callout_tip"),
                            )
                            CalloutIcon(
                                kind = MdCalloutKind.Info,
                                modifier = Modifier.testTag("icon_callout_info"),
                            )
                            CalloutIcon(
                                kind = MdCalloutKind.Warning,
                                modifier = Modifier.testTag("icon_callout_warning"),
                            )
                            CalloutIcon(
                                kind = MdCalloutKind.Danger,
                                modifier = Modifier.testTag("icon_callout_danger"),
                            )
                            CodeBlockIcon(modifier = Modifier.testTag("icon_code_block"))
                            CutIcon(modifier = Modifier.testTag("icon_cut"))
                            CopyIcon(modifier = Modifier.testTag("icon_copy"))
                            PasteIcon(modifier = Modifier.testTag("icon_paste"))
                            SelectAllIcon(modifier = Modifier.testTag("icon_select_all"))
                            EditModeIcon(modifier = Modifier.testTag("icon_edit_mode"))
                            ViewModeIcon(modifier = Modifier.testTag("icon_view_mode"))
                            PresenceDensityIcon(
                                density = PresenceDensity.FullAwareness,
                                modifier = Modifier.testTag("icon_density_full"),
                            )
                            PresenceDensityIcon(
                                density = PresenceDensity.SubtleGutter,
                                modifier = Modifier.testTag("icon_density_gutter"),
                            )
                            PresenceDensityIcon(
                                density = PresenceDensity.DistractionFree,
                                modifier = Modifier.testTag("icon_density_free"),
                            )
                            IncognitoIcon(
                                isIncognito = true,
                                modifier = Modifier.testTag("icon_incognito_on"),
                            )
                            IncognitoIcon(
                                isIncognito = false,
                                modifier = Modifier.testTag("icon_incognito_off"),
                            )
                            BoldIcon(modifier = Modifier.testTag("icon_bold"))
                            ItalicIcon(modifier = Modifier.testTag("icon_italic"))
                            UnderlineIcon(modifier = Modifier.testTag("icon_underline"))
                            StrikethroughIcon(modifier = Modifier.testTag("icon_strikethrough"))
                            InlineCodeIcon(modifier = Modifier.testTag("icon_inline_code"))
                            HeadingIcon(level = 1, modifier = Modifier.testTag("icon_h1"))
                            HeadingIcon(level = 2, modifier = Modifier.testTag("icon_h2"))
                            HeadingIcon(level = 3, modifier = Modifier.testTag("icon_h3"))
                            HeadingIcon(level = 4, modifier = Modifier.testTag("icon_h4"))
                            HeadingIcon(level = 5, modifier = Modifier.testTag("icon_h5"))
                            HeadingIcon(level = 6, modifier = Modifier.testTag("icon_h6"))
                            ParagraphIcon(modifier = Modifier.testTag("icon_paragraph"))
                            IndentIncreaseIcon(modifier = Modifier.testTag("icon_indent_increase"))
                            IndentDecreaseIcon(modifier = Modifier.testTag("icon_indent_decrease"))
                            HorizontalRuleIcon(modifier = Modifier.testTag("icon_horizontal_rule"))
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
                onNodeWithTag("icon_callout_note").assertIsDisplayed()
                onNodeWithTag("icon_callout_tip").assertIsDisplayed()
                onNodeWithTag("icon_callout_info").assertIsDisplayed()
                onNodeWithTag("icon_callout_warning").assertIsDisplayed()
                onNodeWithTag("icon_callout_danger").assertIsDisplayed()
                onNodeWithTag("icon_code_block").assertIsDisplayed()
                onNodeWithTag("icon_cut").assertIsDisplayed()
                onNodeWithTag("icon_copy").assertIsDisplayed()
                onNodeWithTag("icon_paste").assertIsDisplayed()
                onNodeWithTag("icon_select_all").assertIsDisplayed()
                onNodeWithTag("icon_edit_mode").assertIsDisplayed()
                onNodeWithTag("icon_view_mode").assertIsDisplayed()
                onNodeWithTag("icon_density_full").assertIsDisplayed()
                onNodeWithTag("icon_density_gutter").assertIsDisplayed()
                onNodeWithTag("icon_density_free").assertIsDisplayed()
                onNodeWithTag("icon_incognito_on").assertIsDisplayed()
                onNodeWithTag("icon_incognito_off").assertIsDisplayed()
                onNodeWithTag("icon_bold").assertIsDisplayed()
                onNodeWithTag("icon_italic").assertIsDisplayed()
                onNodeWithTag("icon_underline").assertIsDisplayed()
                onNodeWithTag("icon_strikethrough").assertIsDisplayed()
                onNodeWithTag("icon_inline_code").assertIsDisplayed()
                onNodeWithTag("icon_h1").assertIsDisplayed()
                onNodeWithTag("icon_h2").assertIsDisplayed()
                onNodeWithTag("icon_h3").assertIsDisplayed()
                onNodeWithTag("icon_h4").assertIsDisplayed()
                onNodeWithTag("icon_h5").assertIsDisplayed()
                onNodeWithTag("icon_h6").assertIsDisplayed()
                onNodeWithTag("icon_paragraph").assertIsDisplayed()
                onNodeWithTag("icon_indent_increase").assertIsDisplayed()
                onNodeWithTag("icon_indent_decrease").assertIsDisplayed()
                onNodeWithTag("icon_horizontal_rule").assertIsDisplayed()
            
        }
    }
}
