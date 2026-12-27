package io.github.ptitjes.lava.ui.components

import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.core.foundation.ThemeMode

val AvatarCircleScreenshotTest by testSuite {
    test("renders single initial in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/avatar_circle_initial_dark",
            width = 120,
            height = 120,
            themeMode = ThemeMode.DARK,
        ) {
            AvatarCircle(text = "Alice")
        }
    }

    test("renders single initial in light theme.") {
        runDesktopScreenshotTest(
            name = "components/avatar_circle_initial_light",
            width = 120,
            height = 120,
            themeMode = ThemeMode.LIGHT,
        ) {
            AvatarCircle(text = "Alice")
        }
    }

    test("renders two-letter abbreviation with custom accent colors.") {
        runDesktopScreenshotTest(
            name = "components/avatar_circle_abbreviation_accent",
            width = 120,
            height = 120,
            themeMode = ThemeMode.DARK,
        ) {
            AvatarCircle(
                text = "AB",
                textColor = Color.White,
                backgroundColor = LavaTheme.colors.accentPrimary,
            )
        }
    }
}
