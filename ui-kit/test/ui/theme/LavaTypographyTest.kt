package io.github.ptitjes.lava.ui.theme

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.testing.awaitCompletion
import io.github.ptitjes.lava.ui.testing.composeUiTest
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.awaitPendingResourceStateLoads

val LavaTypographyTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("Default Lava Typography") {
        test("uses bundled Inter and JetBrains Mono font families by default.") {
            @OptIn(ExperimentalTestApi::class, ExperimentalResourceApi::class)
            runComposeUiTest {
                var typography: LavaTypography? = null
                var expectedInter: FontFamily? = null
                var expectedMono: FontFamily? = null
                setContent {
                    LavaTheme {
                        typography = LavaTheme.typography
                        expectedInter = interFontFamily()
                        expectedMono = jetbrainsMonoFontFamily()
                    }
                }

                waitForIdle()
                awaitPendingResourceStateLoads()
                waitForIdle()
                val currentTypography = typography
                requireNotNull(currentTypography) { "Typography must be provided by LavaTheme" }

                val inter = requireNotNull(expectedInter) { "Inter font family must be resolved" }
                val mono =
                    requireNotNull(expectedMono) { "JetBrains Mono font family must be resolved" }

                // Assert that default UI and editor typography styles use the configured Inter font family
                assertEquals(inter, currentTypography.titleLarge.fontFamily)
                assertEquals(inter, currentTypography.titleMedium.fontFamily)
                assertEquals(inter, currentTypography.titleSmall.fontFamily)
                assertEquals(inter, currentTypography.bodyLarge.fontFamily)
                assertEquals(inter, currentTypography.bodyMedium.fontFamily)
                assertEquals(inter, currentTypography.bodySmall.fontFamily)
                assertEquals(inter, currentTypography.labelMedium.fontFamily)
                assertEquals(inter, currentTypography.labelSmall.fontFamily)
                assertEquals(inter, currentTypography.statusLabel.fontFamily)

                // Code mono uses bundled JetBrains Mono rather than system FontFamily.Monospace
                assertEquals(mono, currentTypography.codeMono.fontFamily)
                assertNotEquals(inter, currentTypography.codeMono.fontFamily)
                assertNotEquals(FontFamily.Monospace, currentTypography.codeMono.fontFamily)
            }.awaitCompletion()
        }
    }
}
