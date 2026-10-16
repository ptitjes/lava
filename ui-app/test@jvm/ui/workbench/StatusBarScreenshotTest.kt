package io.github.ptitjes.lava.ui.workbench

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.workbench.BreadcrumbKind
import io.github.ptitjes.lava.ui.workbench.BreadcrumbSegment
import io.github.ptitjes.lava.ui.workbench.CursorPosition
import io.github.ptitjes.lava.ui.workbench.StatusBar
import io.github.ptitjes.lava.ui.workbench.SyncStatus
import io.github.ptitjes.lava.ui.workbench.WorkbenchOverlay
import io.github.ptitjes.lava.ui.workbench.WorkbenchScreen
import io.github.ptitjes.lava.ui.theme.ThemeMode

val StatusBarScreenshotTest by testSuite {
    test("renders synced status bar with cursor and word count in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/status_bar_synced_dark",
            width = 800,
            height = 48,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            StatusBar(
                state =
                    WorkbenchScreen.State(
                        syncStatus = SyncStatus.SYNCED,
                        networkTopology = "Direct P2P Mesh",
                        collaboratorCount = 3,
                        lamportEpoch = 42L,
                        wordCount = 1280,
                        cursorPosition = CursorPosition(line = 14, column = 22),
                    ),
            )
        }
    }

    test("renders synced status bar with cursor and word count in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/status_bar_synced_light",
            width = 800,
            height = 48,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
        ) {
            StatusBar(
                state =
                    WorkbenchScreen.State(
                        syncStatus = SyncStatus.SYNCED,
                        networkTopology = "Direct P2P Mesh",
                        collaboratorCount = 3,
                        lamportEpoch = 42L,
                        wordCount = 1280,
                        cursorPosition = CursorPosition(line = 14, column = 22),
                    ),
            )
        }
    }

    test("renders offline status bar with diagnostics drawer open.") {
        runDesktopScreenshotTest(
            name = "workbench/status_bar_offline_diagnostics_dark",
            width = 800,
            height = 48,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            StatusBar(
                state =
                    WorkbenchScreen.State(
                        syncStatus = SyncStatus.OFFLINE,
                        networkTopology = "Local Only",
                        collaboratorCount = 0,
                        lamportEpoch = 15L,
                        overlay = WorkbenchOverlay.DiagnosticsDrawer,
                    ),
            )
        }
    }

    test("renders status bar with breadcrumb dropdown hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/status_bar_breadcrumb_hovered_dark",
            width = 800,
            height = 48,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("Architecture") },
        ) {
            StatusBar(
                state =
                    WorkbenchScreen.State(
                        syncStatus = SyncStatus.SYNCED,
                        networkTopology = "Direct P2P Mesh",
                        collaboratorCount = 3,
                        lamportEpoch = 42L,
                        wordCount = 1280,
                        cursorPosition = CursorPosition(line = 14, column = 22),
                        breadcrumbSegments =
                            listOf(
                                BreadcrumbSegment(
                                    id = "seg-root",
                                    title = "Workspace",
                                    kind = BreadcrumbKind.ROOT,
                                ),
                                BreadcrumbSegment(
                                    id = "seg-folder",
                                    title = "Architecture",
                                    kind = BreadcrumbKind.FOLDER,
                                ),
                            ),
                    ),
            )
        }
    }
}
