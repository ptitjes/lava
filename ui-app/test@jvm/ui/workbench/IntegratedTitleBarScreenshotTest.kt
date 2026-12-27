package io.github.ptitjes.lava.ui.workbench

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.workbench.IntegratedTitleBar
import io.github.ptitjes.lava.core.foundation.ThemeMode

val IntegratedTitleBarScreenshotTest by testSuite {
    test("renders title bar with navigation in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/title_bar_dark",
            width = 960,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            IntegratedTitleBar(
                state =
                    WorkbenchScreen.State(
                        canGoBack = true,
                        canGoForward = false,
                        activeDocumentTitle = "ADR-0014.md",
                        localUsername = "Local User",
                    ),
            )
        }
    }

    test("renders title bar with navigation in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/title_bar_light",
            width = 960,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
        ) {
            IntegratedTitleBar(
                state =
                    WorkbenchScreen.State(
                        canGoBack = true,
                        canGoForward = true,
                        activeDocumentTitle = "ADR-0014.md",
                        localUsername = "Local User",
                    ),
            )
        }
    }

    test("renders title bar with back button hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/title_bar_nav_hovered_dark",
            width = 960,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverClickable(0) },
        ) {
            IntegratedTitleBar(
                state =
                    WorkbenchScreen.State(
                        canGoBack = true,
                        canGoForward = false,
                        activeDocumentTitle = "ADR-0014.md",
                        localUsername = "Local User",
                    ),
            )
        }
    }

    test("renders title bar with omnibar hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/title_bar_omnibar_hovered_dark",
            width = 960,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("Quick Switcher...") },
        ) {
            IntegratedTitleBar(
                state =
                    WorkbenchScreen.State(
                        canGoBack = true,
                        canGoForward = false,
                        activeDocumentTitle = "ADR-0014.md",
                        localUsername = "Local User",
                    ),
            )
        }
    }
}
