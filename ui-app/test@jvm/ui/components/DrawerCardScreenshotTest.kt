package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.screens.workbench.LavaIcons
import io.github.ptitjes.lava.ui.theme.ThemeMode

val DrawerCardScreenshotTest by testSuite {
    test("renders drawer card with header and content in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/drawer_card_dark",
            width = 520,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            DrawerCard(onDismissRequest = {}) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DrawerCardHeader(
                        title = "Diagnostics Drawer",
                        icon = LavaIcons.globe,
                        onCloseClick = {},
                        badge = { StatusBadge(text = "Online") },
                    )
                    StatusBanner(status = "All systems operational")
                }
            }
        }
    }

    test("renders drawer card with header and content in light theme.") {
        runDesktopScreenshotTest(
            name = "components/drawer_card_light",
            width = 520,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
        ) {
            DrawerCard(onDismissRequest = {}) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DrawerCardHeader(
                        title = "Diagnostics Drawer",
                        icon = LavaIcons.globe,
                        onCloseClick = {},
                        badge = { StatusBadge(text = "Online") },
                    )
                    StatusBanner(status = "All systems operational")
                }
            }
        }
    }

    test("renders minimal drawer card header without icon or badge.") {
        runDesktopScreenshotTest(
            name = "components/drawer_card_header_minimal_dark",
            width = 460,
            height = 80,
            themeMode = ThemeMode.DARK,
        ) {
            DrawerCardHeader(
                title = "Settings",
                onCloseClick = {},
            )
        }
    }
}
