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
                            TreeFolderIcon(modifier = Modifier.testTag("icon_folder"))
                            TreeTextDocumentIcon(modifier = Modifier.testTag("icon_text"))
                            TreeMarkdownDocumentIcon(modifier = Modifier.testTag("icon_markdown"))
                            TreeMarkdownLdDocumentIcon(modifier = Modifier.testTag("icon_markdown_ld"))
                        }
                    }
                }

                onNodeWithTag("icon_add").assertIsDisplayed()
                onNodeWithTag("icon_personal_root").assertIsDisplayed()
                onNodeWithTag("icon_shared_root").assertIsDisplayed()
                onNodeWithTag("icon_folder").assertIsDisplayed()
                onNodeWithTag("icon_text").assertIsDisplayed()
                onNodeWithTag("icon_markdown").assertIsDisplayed()
                onNodeWithTag("icon_markdown_ld").assertIsDisplayed()
            }
        }
    }
}
