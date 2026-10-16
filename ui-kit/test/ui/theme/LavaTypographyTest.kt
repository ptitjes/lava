package io.github.ptitjes.lava.ui.theme

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

val LavaTypographyTest by testSuite {
    testSuite("Default Lava Typography") {
        test("uses Inter font family by default across UI and editor styles.") {
            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                var typography: LavaTypography? = null
                setContent {
                    LavaTheme {
                        typography = LavaTheme.typography
                    }
                }

                waitForIdle()
                val currentTypography = typography
                requireNotNull(currentTypography) { "Typography must be provided by LavaTheme" }

                val inter = currentTypography.bodyLarge.fontFamily
                requireNotNull(inter) { "Default typography must configure an explicit fontFamily" }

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

                // Code mono remains monospace
                assertNotEquals(inter, currentTypography.codeMono.fontFamily)
            }
        }
    }
}
