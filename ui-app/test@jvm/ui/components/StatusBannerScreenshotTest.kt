package io.github.ptitjes.lava.ui.components

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.core.foundation.ThemeMode

val StatusBannerScreenshotTest by testSuite {
    test("renders idle status banner with icon in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/status_banner_idle_dark",
            width = 420,
            height = 100,
            themeMode = ThemeMode.DARK,
        ) {
            StatusBanner(status = "Sync completed successfully")
        }
    }

    test("renders idle status banner with icon in light theme.") {
        runDesktopScreenshotTest(
            name = "components/status_banner_idle_light",
            width = 420,
            height = 100,
            themeMode = ThemeMode.LIGHT,
        ) {
            StatusBanner(status = "Sync completed successfully")
        }
    }

    test("renders busy status banner with progress indicator.") {
        runDesktopScreenshotTest(
            name = "components/status_banner_busy_dark",
            width = 420,
            height = 100,
            themeMode = ThemeMode.DARK,
            beforeCapture = { advanceTimeBy(250L) },
        ) {
            StatusBanner(
                status = "Synchronizing peers...",
                isBusy = true,
            )
        }
    }
}
