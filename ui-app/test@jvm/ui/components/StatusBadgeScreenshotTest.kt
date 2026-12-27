package io.github.ptitjes.lava.ui.components

import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.core.foundation.ThemeMode

val StatusBadgeScreenshotTest by testSuite {
    test("renders default badge in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/status_badge_default_dark",
            width = 240,
            height = 80,
            themeMode = ThemeMode.DARK,
        ) {
            StatusBadge(text = "Direct P2P Mesh")
        }
    }

    test("renders default badge in light theme.") {
        runDesktopScreenshotTest(
            name = "components/status_badge_default_light",
            width = 240,
            height = 80,
            themeMode = ThemeMode.LIGHT,
        ) {
            StatusBadge(text = "Direct P2P Mesh")
        }
    }

    test("renders accent badge in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/status_badge_accent_dark",
            width = 240,
            height = 80,
            themeMode = ThemeMode.DARK,
        ) {
            StatusBadge(
                text = "Connected",
                textColor = Color.White,
                backgroundColor = LavaTheme.colors.accentPrimary,
            )
        }
    }
}
