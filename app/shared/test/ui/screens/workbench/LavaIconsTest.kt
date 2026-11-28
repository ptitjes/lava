package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.theme.LavaTheme

val LavaIconsTest by testSuite {
    testSuite("LavaIcons component") {
        test("renders all Google Material vector icons") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Column {
                            ExplorerIcon(modifier = Modifier.testTag("icon_explorer"))
                            SearchIcon(modifier = Modifier.testTag("icon_search"))
                            KeyringIcon(modifier = Modifier.testTag("icon_keyring"))
                            BacklinksIcon(modifier = Modifier.testTag("icon_backlinks"))
                            SettingsIcon(modifier = Modifier.testTag("icon_settings"))
                            ChevronRightIcon(modifier = Modifier.testTag("icon_chevron_right"))
                            ChevronDownIcon(modifier = Modifier.testTag("icon_chevron_down"))
                            SidebarToggleIcon(modifier = Modifier.testTag("icon_sidebar_toggle"))
                            InspectorToggleIcon(modifier = Modifier.testTag("icon_inspector_toggle"))
                            CloseIcon(modifier = Modifier.testTag("icon_close"))
                            PinIcon(modifier = Modifier.testTag("icon_pin"))
                            SplitHorizontalIcon(modifier = Modifier.testTag("icon_split_horizontal"))
                            SplitVerticalIcon(modifier = Modifier.testTag("icon_split_vertical"))
                            TearOffIcon(modifier = Modifier.testTag("icon_tear_off"))
                            QrCodeIcon(modifier = Modifier.testTag("icon_qr_code"))
                            CameraIcon(modifier = Modifier.testTag("icon_camera"))
                            TorchIcon(modifier = Modifier.testTag("icon_torch"))
                            DeviceLaptopIcon(modifier = Modifier.testTag("icon_device_laptop"))
                            DevicePhoneIcon(modifier = Modifier.testTag("icon_device_phone"))
                            TrashIcon(modifier = Modifier.testTag("icon_trash"))
                            ShieldCheckIcon(modifier = Modifier.testTag("icon_shield_check"))
                            NetworkIcon(modifier = Modifier.testTag("icon_network"))
                            RefreshIcon(modifier = Modifier.testTag("icon_refresh"))
                            LavaLogoIcon(modifier = Modifier.testTag("icon_lava_logo"))
                        }
                    }
                }

                onNodeWithTag("icon_explorer").assertIsDisplayed()
                onNodeWithTag("icon_search").assertIsDisplayed()
                onNodeWithTag("icon_keyring").assertIsDisplayed()
                onNodeWithTag("icon_backlinks").assertIsDisplayed()
                onNodeWithTag("icon_settings").assertIsDisplayed()
                onNodeWithTag("icon_chevron_right").assertIsDisplayed()
                onNodeWithTag("icon_chevron_down").assertIsDisplayed()
                onNodeWithTag("icon_sidebar_toggle").assertIsDisplayed()
                onNodeWithTag("icon_inspector_toggle").assertIsDisplayed()
                onNodeWithTag("icon_close").assertIsDisplayed()
                onNodeWithTag("icon_pin").assertIsDisplayed()
                onNodeWithTag("icon_split_horizontal").assertIsDisplayed()
                onNodeWithTag("icon_split_vertical").assertIsDisplayed()
                onNodeWithTag("icon_tear_off").assertIsDisplayed()
                onNodeWithTag("icon_qr_code").assertIsDisplayed()
                onNodeWithTag("icon_camera").assertIsDisplayed()
                onNodeWithTag("icon_torch").assertIsDisplayed()
                onNodeWithTag("icon_device_laptop").assertIsDisplayed()
                onNodeWithTag("icon_device_phone").assertIsDisplayed()
                onNodeWithTag("icon_trash").assertIsDisplayed()
                onNodeWithTag("icon_shield_check").assertIsDisplayed()
                onNodeWithTag("icon_network").assertIsDisplayed()
                onNodeWithTag("icon_refresh").assertIsDisplayed()
                onNodeWithTag("icon_lava_logo").assertIsDisplayed()
            }
        }
    }
}
