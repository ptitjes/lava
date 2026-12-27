package io.github.ptitjes.lava.ui.theme

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.test.ExperimentalTestApi
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.composeUiTest
import kotlin.test.assertEquals
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.intui.standalone.styling.dark
import org.jetbrains.jewel.intui.standalone.styling.light
import org.jetbrains.jewel.ui.component.styling.ScrollbarStyle
import org.jetbrains.jewel.ui.theme.scrollbarStyle
import io.github.ptitjes.lava.core.foundation.ThemeMode

@OptIn(ExperimentalTestApi::class)
val LavaThemeJvmTest by
    testSuite(testConfig = TestConfig.composeUiTest()) {
        composeUiTest("uses rounded scrollbar thumb corners in dark theme.") {
            val expectedBase = ScrollbarStyle.dark()
            var actualStyle: ScrollbarStyle? = null

            setContent {
                LavaTheme(themeMode = ThemeMode.DARK) {
                    actualStyle = JewelTheme.scrollbarStyle
                }
            }

            waitForIdle()
            val style = requireNotNull(actualStyle)
            assertEquals(CornerSize(100), style.metrics.thumbCornerSize)
            assertEquals(expectedBase.metrics.minThumbLength, style.metrics.minThumbLength)
            assertEquals(expectedBase.colors, style.colors)
            assertEquals(expectedBase.trackClickBehavior, style.trackClickBehavior)
            assertEquals(expectedBase.scrollbarVisibility, style.scrollbarVisibility)
        }

        composeUiTest("uses rounded scrollbar thumb corners in light theme.") {
            val expectedBase = ScrollbarStyle.light()
            var actualStyle: ScrollbarStyle? = null

            setContent {
                LavaTheme(themeMode = ThemeMode.LIGHT) {
                    actualStyle = JewelTheme.scrollbarStyle
                }
            }

            waitForIdle()
            val style = requireNotNull(actualStyle)
            assertEquals(CornerSize(100), style.metrics.thumbCornerSize)
            assertEquals(expectedBase.metrics.minThumbLength, style.metrics.minThumbLength)
            assertEquals(expectedBase.colors, style.colors)
            assertEquals(expectedBase.trackClickBehavior, style.trackClickBehavior)
            assertEquals(expectedBase.scrollbarVisibility, style.scrollbarVisibility)
        }
    }
