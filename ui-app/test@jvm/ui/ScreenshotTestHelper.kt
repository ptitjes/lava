package io.github.ptitjes.lava.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.core.foundation.ThemeMode
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.fail
import kotlin.time.Duration
import org.jetbrains.jewel.foundation.theme.JewelTheme
import org.jetbrains.jewel.ui.component.styling.CircularProgressStyle
import org.jetbrains.jewel.ui.component.styling.LocalCircularProgressStyle
import org.jetbrains.jewel.ui.theme.circularProgressStyle

private const val RESOURCE_PREFIX = "screenshots"
private const val UPDATE_ENV_VAR = "UPDATE_SCREENSHOTS"
private const val UPDATE_SYS_PROP = "lava.updateScreenshots"

public class DesktopScreenshotScope
@OptIn(ExperimentalTestApi::class)
internal constructor(
    private val uiTest: ComposeUiTest,
) {
    @OptIn(ExperimentalTestApi::class)
    public fun hoverText(text: String) {
        uiTest.onNodeWithText(text).performMouseInput { moveTo(center) }
    }

    @OptIn(ExperimentalTestApi::class)
    public fun hoverContentDescription(description: String) {
        uiTest.onNodeWithContentDescription(description).performMouseInput { moveTo(center) }
    }

    @OptIn(ExperimentalTestApi::class)
    public fun hoverClickable(index: Int) {
        uiTest.onAllNodes(hasClickAction())[index].performMouseInput { moveTo(center) }
    }

    @OptIn(ExperimentalTestApi::class)
    public fun advanceTimeBy(milliseconds: Long) {
        uiTest.mainClock.advanceTimeBy(milliseconds)
    }
}

@OptIn(ExperimentalTestApi::class)
@Suppress("DEPRECATION")
public fun runDesktopScreenshotTest(
    name: String,
    width: Int = 480,
    height: Int = 320,
    themeMode: ThemeMode = ThemeMode.DARK,
    paddingDp: Int = 16,
    tolerance: Int = 2,
    maxDiffRatio: Double = 0.001,
    beforeCapture: DesktopScreenshotScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    runDesktopComposeUiTest(width = width, height = height) {
        setContent {
            LavaTheme(themeMode = themeMode) {
                val baseProgressStyle = JewelTheme.circularProgressStyle
                val staticProgressStyle =
                    CircularProgressStyle(
                        frameTime = Duration.INFINITE,
                        color = baseProgressStyle.color,
                    )
                CompositionLocalProvider(LocalCircularProgressStyle provides staticProgressStyle) {
                    LavaSurface {
                        Box(modifier = Modifier.padding(paddingDp.dp)) {
                            content()
                        }
                    }
                }
            }
        }
        waitForIdle()
        DesktopScreenshotScope(this).beforeCapture()
        waitForIdle()
        assertMatchesScreenshot(
            name = name,
            tolerance = tolerance,
            maxDiffRatio = maxDiffRatio,
        )
    }
}

@OptIn(ExperimentalTestApi::class)
public fun ComposeUiTest.assertMatchesScreenshot(
    name: String,
    tolerance: Int = 2,
    maxDiffRatio: Double = 0.001,
) {
    waitForIdle()
    val captured: ImageBitmap = onRoot().captureToImage()
    val actualImage: BufferedImage = captured.toAwtImage()
    val resourcePath = "$RESOURCE_PREFIX/$name.png"

    val shouldUpdate =
        System.getenv(UPDATE_ENV_VAR)?.equals("true", ignoreCase = true) == true ||
            System.getProperty(UPDATE_SYS_PROP)?.equals("true", ignoreCase = true) == true

    if (shouldUpdate) {
        val targetFile = resolveSourceResourceFile(resourcePath)
        targetFile.parentFile?.mkdirs()
        ImageIO.write(actualImage, "png", targetFile)
        return
    }

    val resourceStream =
        Thread.currentThread().contextClassLoader.getResourceAsStream(resourcePath)
            ?: run {
                val failureDir = writeFailureArtifacts(name, actualImage, expected = null, diff = null)
                fail(
                    "Golden screenshot resource '$resourcePath' not found in shared/resources@jvm. " +
                        "Actual screenshot saved to '${failureDir.absolutePath}/actual.png'. " +
                        "Run with $UPDATE_ENV_VAR=true to record golden screenshots.",
                )
            }

    val expectedImage = resourceStream.use { ImageIO.read(it) }
    val comparison = compareImages(expectedImage, actualImage, tolerance)
    if (comparison.diffRatio > maxDiffRatio || comparison.dimensionMismatch) {
        val failureDir =
            writeFailureArtifacts(
                name = name,
                actual = actualImage,
                expected = expectedImage,
                diff = comparison.diffImage,
            )
        val reason =
            if (comparison.dimensionMismatch) {
                "dimensions differ (expected ${expectedImage.width}x${expectedImage.height}, " +
                    "actual ${actualImage.width}x${actualImage.height})"
            } else {
                "${comparison.diffPixels} / ${comparison.totalPixels} pixels differ " +
                    "(${"%.4f".format(comparison.diffRatio * 100)}% > max ${"%.4f".format(maxDiffRatio * 100)}%)"
            }
        fail(
            "Screenshot mismatch for '$name': $reason. " +
                "Artifacts written to '${failureDir.absolutePath}'. " +
                "Run with $UPDATE_ENV_VAR=true to update golden screenshots.",
        )
    }
}

private fun resolveSourceResourceFile(resourcePath: String): File {
    val moduleRoot =
        if (File("module.yaml").exists()) {
            File(".")
        } else {
            File("app/shared")
        }
    return File(moduleRoot, "resources@jvm/$resourcePath")
}

private fun writeFailureArtifacts(
    name: String,
    actual: BufferedImage,
    expected: BufferedImage?,
    diff: BufferedImage?,
): File {
    val baseDir =
        listOf(File("app/shared/build/screenshot-diffs"), File("build/screenshot-diffs"))
            .firstOrNull { it.parentFile?.exists() == true }
            ?: File("build/screenshot-diffs")
    val targetDir = File(baseDir, name)
    targetDir.mkdirs()
    ImageIO.write(actual, "png", File(targetDir, "actual.png"))
    if (expected != null) {
        ImageIO.write(expected, "png", File(targetDir, "expected.png"))
    }
    if (diff != null) {
        ImageIO.write(diff, "png", File(targetDir, "diff.png"))
    }
    return targetDir
}

private data class ImageComparison(
    val dimensionMismatch: Boolean,
    val diffPixels: Int,
    val totalPixels: Int,
    val diffRatio: Double,
    val diffImage: BufferedImage?,
)

private fun compareImages(
    expected: BufferedImage,
    actual: BufferedImage,
    tolerance: Int,
): ImageComparison {
    if (expected.width != actual.width || expected.height != actual.height) {
        return ImageComparison(
            dimensionMismatch = true,
            diffPixels = expected.width * expected.height,
            totalPixels = expected.width * expected.height,
            diffRatio = 1.0,
            diffImage = null,
        )
    }

    val width = expected.width
    val height = expected.height
    val diffImage = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    var diffPixels = 0

    for (y in 0 until height) {
        for (x in 0 until width) {
            val eRgb = expected.getRGB(x, y)
            val aRgb = actual.getRGB(x, y)

            val eA = (eRgb ushr 24) and 0xFF
            val eR = (eRgb ushr 16) and 0xFF
            val eG = (eRgb ushr 8) and 0xFF
            val eB = eRgb and 0xFF

            val aA = (aRgb ushr 24) and 0xFF
            val aR = (aRgb ushr 16) and 0xFF
            val aG = (aRgb ushr 8) and 0xFF
            val aB = aRgb and 0xFF

            val isDifferent =
                abs(eA - aA) > tolerance ||
                    abs(eR - aR) > tolerance ||
                    abs(eG - aG) > tolerance ||
                    abs(eB - aB) > tolerance

            if (isDifferent) {
                diffPixels++
                diffImage.setRGB(x, y, Color.MAGENTA.rgb)
            } else {
                // Dim matching pixels for easy visual inspection
                val dimmed =
                    ((aA / 2) shl 24) or ((aR / 2) shl 16) or ((aG / 2) shl 8) or (aB / 2)
                diffImage.setRGB(x, y, dimmed)
            }
        }
    }

    val totalPixels = width * height
    val diffRatio = if (totalPixels == 0) 0.0 else diffPixels.toDouble() / totalPixels.toDouble()
    return ImageComparison(
        dimensionMismatch = false,
        diffPixels = diffPixels,
        totalPixels = totalPixels,
        diffRatio = diffRatio,
        diffImage = diffImage,
    )
}
