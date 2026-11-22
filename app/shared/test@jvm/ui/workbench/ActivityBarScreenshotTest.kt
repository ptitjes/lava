package io.github.ptitjes.lava.ui.workbench

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.screens.workbench.ActivityBar
import io.github.ptitjes.lava.ui.screens.workbench.ActivityItem
import io.github.ptitjes.lava.ui.screens.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.theme.ThemeMode

val ActivityBarScreenshotTest by testSuite {
    test("renders rail icon buttons with explorer selected in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_explorer_dark",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.EXPLORER,
                        isSidebarVisible = true,
                    ),
            )
        }
    }

    test("renders rail icon buttons with explorer selected in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_explorer_light",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.EXPLORER,
                        isSidebarVisible = true,
                    ),
            )
        }
    }

    test("renders rail icon buttons with settings selected.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_settings_dark",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.SETTINGS,
                        isSidebarVisible = true,
                    ),
            )
        }
    }

    test("renders rail icon buttons with sidebar collapsed.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_collapsed_dark",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.EXPLORER,
                        isSidebarVisible = false,
                    ),
            )
        }
    }

    test("renders rail icon button hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_button_hovered_dark",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverClickable(1) },
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.EXPLORER,
                        isSidebarVisible = true,
                    ),
            )
        }
    }

    test("renders active rail icon button hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/activity_bar_active_hovered_dark",
            width = 64,
            height = 360,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverClickable(0) },
        ) {
            ActivityBar(
                state =
                    WorkbenchScreen.State(
                        activeActivity = ActivityItem.EXPLORER,
                        isSidebarVisible = true,
                    ),
            )
        }
    }
}
