package io.github.ptitjes.lava.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.core.foundation.ThemeMode

val SectionCardScreenshotTest by testSuite {
    test("renders full section card with items in dark theme.") {
        runDesktopScreenshotTest(
            name = "components/section_card_full_dark",
            width = 460,
            height = 240,
            themeMode = ThemeMode.DARK,
        ) {
            SectionCard(
                title = "Telemetry Section",
                subtitle = "Real-time metrics overview",
                headerTrailing = { StatusBadge(text = "Live") },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionCardItem(trailing = { LavaText("12 ms") }) {
                        LavaText("Peer Latency")
                    }
                    SectionCardItem(trailing = { LavaText("3 active") }) {
                        LavaText("Mesh Connections")
                    }
                }
            }
        }
    }

    test("renders full section card with items in light theme.") {
        runDesktopScreenshotTest(
            name = "components/section_card_full_light",
            width = 460,
            height = 240,
            themeMode = ThemeMode.LIGHT,
        ) {
            SectionCard(
                title = "Telemetry Section",
                subtitle = "Real-time metrics overview",
                headerTrailing = { StatusBadge(text = "Live") },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionCardItem(trailing = { LavaText("12 ms") }) {
                        LavaText("Peer Latency")
                    }
                    SectionCardItem(trailing = { LavaText("3 active") }) {
                        LavaText("Mesh Connections")
                    }
                }
            }
        }
    }

    test("renders minimal section card without subtitle or trailing.") {
        runDesktopScreenshotTest(
            name = "components/section_card_minimal_dark",
            width = 460,
            height = 160,
            themeMode = ThemeMode.DARK,
        ) {
            SectionCard(title = "General") {
                SectionCardItem {
                    LavaText("Single item")
                }
            }
        }
    }
}
