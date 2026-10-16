package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowHideIcon
import org.jetbrains.jewel.intui.standalone.theme.IntUiTheme
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
val ToolWindowIconsReproTest by testSuite {
    test("ToolWindowHideIcon does not render as a solid grey square") {
        runDesktopComposeUiTest(width = 32, height = 32) {
            setContent {
                IntUiTheme(isDark = true) {
                    Box(
                        modifier = Modifier.size(32.dp).background(Color.Black).testTag("iconBox"),
                    ) {
                        ToolWindowHideIcon(
                            tint = Color.Gray,
                            size = 16.dp,
                        )
                    }
                }
            }
            val pixelMap = onNodeWithTag("iconBox").captureToImage().toPixelMap()
            var blackPixels = 0
            var grayPixels = 0
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val c = pixelMap[x, y]
                    if (c == Color.Black) {
                        blackPixels++
                    } else {
                        grayPixels++
                    }
                }
            }
            assertTrue(
                blackPixels > 0 && grayPixels > 0,
                "Expected icon to have both background ($blackPixels) and foreground ($grayPixels) pixels, not a solid square",
            )
        }
    }
}
