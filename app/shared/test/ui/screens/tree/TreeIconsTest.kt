package io.github.ptitjes.lava.ui.screens.tree

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.theme.LavaTheme

val TreeIconsTest by testSuite {
    testSuite("TreeIcons component") {
        test("renders all Google Material vector icons") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Column {
                            TreeAddIcon(modifier = Modifier.testTag("icon_add"))
                            TreePersonalRootIcon(modifier = Modifier.testTag("icon_personal_root"))
                            TreeSharedRootIcon(modifier = Modifier.testTag("icon_shared_root"))
                            TreeRootIcon(modifier = Modifier.testTag("icon_root"))
                            TreeFolderIcon(modifier = Modifier.testTag("icon_folder"))
                            TreeFolderOpenIcon(modifier = Modifier.testTag("icon_folder_open"))
                            TreeFolderClosedIcon(modifier = Modifier.testTag("icon_folder_closed"))
                            TreeDocumentIcon(modifier = Modifier.testTag("icon_document"))
                            TreeDocumentAliasIcon(modifier = Modifier.testTag("icon_document_alias"))
                            TreeBrokenAliasWarningIcon(modifier = Modifier.testTag("icon_broken_alias"))
                            TreeTextDocumentIcon(modifier = Modifier.testTag("icon_text"))
                            TreeMarkdownDocumentIcon(modifier = Modifier.testTag("icon_markdown"))
                            TreeMarkdownLdDocumentIcon(modifier = Modifier.testTag("icon_markdown_ld"))
                            TreePinIcon(modifier = Modifier.testTag("icon_pin"))
                            TreeInheritedPinIcon(modifier = Modifier.testTag("icon_inherited_pin"))
                            TreeNewDocumentIcon(modifier = Modifier.testTag("icon_new_document"))
                            TreeNewFolderIcon(modifier = Modifier.testTag("icon_new_folder"))
                            TreeShareIcon(modifier = Modifier.testTag("icon_share"))
                            TreeMoreActionsIcon(modifier = Modifier.testTag("icon_more_actions"))
                            ChevronRightIcon(modifier = Modifier.testTag("icon_chevron_right"))
                            ChevronDownIcon(modifier = Modifier.testTag("icon_chevron_down"))
                        }
                    }
                }

                onNodeWithTag("icon_add").assertIsDisplayed()
                onNodeWithTag("icon_personal_root").assertIsDisplayed()
                onNodeWithTag("icon_shared_root").assertIsDisplayed()
                onNodeWithTag("icon_root").assertIsDisplayed()
                onNodeWithTag("icon_folder").assertIsDisplayed()
                onNodeWithTag("icon_folder_open").assertIsDisplayed()
                onNodeWithTag("icon_folder_closed").assertIsDisplayed()
                onNodeWithTag("icon_document").assertIsDisplayed()
                onNodeWithTag("icon_document_alias").assertIsDisplayed()
                onNodeWithTag("icon_broken_alias").assertIsDisplayed()
                onNodeWithTag("icon_text").assertIsDisplayed()
                onNodeWithTag("icon_markdown").assertIsDisplayed()
                onNodeWithTag("icon_markdown_ld").assertIsDisplayed()
                onNodeWithTag("icon_pin").assertIsDisplayed()
                onNodeWithTag("icon_inherited_pin").assertIsDisplayed()
                onNodeWithTag("icon_new_document").assertIsDisplayed()
                onNodeWithTag("icon_new_folder").assertIsDisplayed()
                onNodeWithTag("icon_share").assertIsDisplayed()
                onNodeWithTag("icon_more_actions").assertIsDisplayed()
                onNodeWithTag("icon_chevron_right").assertIsDisplayed()
                onNodeWithTag("icon_chevron_down").assertIsDisplayed()
            }
        }
    }
}
