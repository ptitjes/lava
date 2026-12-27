package io.github.ptitjes.lava.ui.workbench

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.contracts.PaneNode
import io.github.ptitjes.lava.ui.runDesktopScreenshotTest
import io.github.ptitjes.lava.ui.grid.EditorTabBar
import io.github.ptitjes.lava.core.foundation.ThemeMode

private val sampleLeaf =
    PaneNode.Leaf(
        id = "leaf-1",
        tabs =
            listOf(
                EditorTab(
                    id = "tab-1",
                    rootId = RootId("root-1"),
                    docId = DocId("doc-1"),
                    title = "README.md",
                    isPinned = true,
                    docTypeId = DocTypeIds.MARKDOWN,
                ),
                EditorTab(
                    id = "tab-2",
                    rootId = RootId("root-1"),
                    docId = DocId("doc-2"),
                    title = "Architecture.md",
                    isPinned = false,
                    docTypeId = DocTypeIds.MARKDOWN,
                ),
                EditorTab(
                    id = "tab-3",
                    rootId = RootId("root-1"),
                    docId = DocId("doc-3"),
                    title = "DraftNotes.md",
                    isPinned = false,
                    docTypeId = DocTypeIds.MARKDOWN,
                ),
            ),
        activeTabId = "tab-1",
    )

val EditorTabBarScreenshotTest by testSuite {
    test("renders editor tab bar with pinned and preview tabs in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_dark",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with pinned and preview tabs in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_light",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with preview tab active.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_preview_active_dark",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
        ) {
            EditorTabBar(
                leaf = sampleLeaf.copy(activeTabId = "tab-3"),
                activeTabId = "tab-3",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with inactive tab hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_inactive_hovered_dark",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("Architecture.md") },
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with active tab hovered in dark theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_active_hovered_dark",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.DARK,
            beforeCapture = { hoverText("README.md") },
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with inactive tab hovered in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_inactive_hovered_light",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
            beforeCapture = { hoverText("Architecture.md") },
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }

    test("renders editor tab bar with active tab hovered in light theme.") {
        runDesktopScreenshotTest(
            name = "workbench/editor_tab_bar_active_hovered_light",
            width = 680,
            height = 64,
            paddingDp = 0,
            themeMode = ThemeMode.LIGHT,
            beforeCapture = { hoverText("README.md") },
        ) {
            EditorTabBar(
                leaf = sampleLeaf,
                activeTabId = "tab-1",
                eventSink = {},
            )
        }
    }
}
