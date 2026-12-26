package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun sampleTabs(count: Int): List<EditorTab> =
    (1..count).map { index ->
        EditorTab(
            id = "tab-$index",
            rootId = RootId("root-1"),
            docId = DocId("doc-$index"),
            title = "Doc $index.md",
        )
    }

@OptIn(ExperimentalTestApi::class)
val OpenedDocumentsOverviewScrollTest by
    testSuite(testConfig = TestConfig.composeUiTest()) {
        composeUiTest("reveals an active document located below the fold when opened.") {
            val tabs = sampleTabs(20)
            val scrollState = OpenedDocumentsOverviewScrollState()
            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = tabs,
                        activeTabId = "tab-20",
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasText("Doc 20.md")).assertExists()
            assertTrue(
                scrollState.mainGridPosition.firstVisibleItemIndex > 0,
                "Expected main grid to scroll down to reveal tab-20, got ${scrollState.mainGridPosition}",
            )
        }

        composeUiTest("reveals a group card containing the active document when opened.") {
            val tabs = sampleTabs(20)
            val group =
                DocumentTabGroup(
                    id = "group-bottom",
                    name = "Bottom Group",
                    tabIds = listOf("tab-19", "tab-20"),
                )
            val order =
                (1..18).map { "tab:tab-$it" } + "group:group-bottom"
            val scrollState = OpenedDocumentsOverviewScrollState()

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = tabs,
                        activeTabId = "tab-20",
                        tabGroups = listOf(group),
                        itemOrder = order,
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasText("Bottom Group")).assertExists()
            assertTrue(scrollState.mainGridPosition.firstVisibleItemIndex > 0)
        }

        composeUiTest("reveals the active document inside an expanded group.") {
            val tabs = sampleTabs(16)
            val group =
                DocumentTabGroup(
                    id = "group-large",
                    name = "Large Group",
                    tabIds = tabs.map { it.id },
                )
            val scrollState = OpenedDocumentsOverviewScrollState()

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = tabs,
                        activeTabId = "tab-16",
                        tabGroups = listOf(group),
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasText("Large Group")).performClick()
            waitForIdle()

            onNode(hasText("Doc 16.md")).assertExists()
            assertTrue(
                scrollState.groupGridPosition("group-large").firstVisibleItemIndex > 0,
                "Expected expanded group grid to scroll to reveal tab-16",
            )
        }

        composeUiTest("remembers main grid scroll position across close and reopen when active doc is unchanged.") {
            val tabs = sampleTabs(20)
            val scrollState = OpenedDocumentsOverviewScrollState()
            var isOpen by mutableStateOf(true)

            setContent {
                LavaTheme {
                    if (isOpen) {
                        OpenedDocumentsOverviewSheet(
                            tabs = tabs,
                            activeTabId = "tab-1",
                            scrollState = scrollState,
                            onSelectTab = {},
                            onCloseTab = {},
                            onTogglePinTab = {},
                            onCloseAllTabs = {},
                            onNewDocument = {},
                            onDismiss = { isOpen = false },
                        )
                    }
                }
            }

            waitForIdle()
            // Scroll down so tab-1 is no longer at the top
            onNode(hasText("Doc 1.md")).performTouchInput { swipeUp() }
            waitForIdle()

            // Close and reopen while tab-1 is still active
            isOpen = false
            waitForIdle()
            val savedPosition = scrollState.mainGridPosition
            assertTrue(
                savedPosition.firstVisibleItemIndex > 0 || savedPosition.firstVisibleItemScrollOffset > 0,
                "Expected scroll position to be saved on dismiss, got $savedPosition",
            )

            isOpen = true
            waitForIdle()
            assertEquals(savedPosition, scrollState.mainGridPosition)
            onNode(hasText("Doc ${savedPosition.firstVisibleItemIndex + 1}.md")).assertExists()
        }

        composeUiTest("re-reveals the new active document when reopened after active doc changes.") {
            val tabs = sampleTabs(20)
            val scrollState = OpenedDocumentsOverviewScrollState()
            var isOpen by mutableStateOf(true)
            var activeTabId by mutableStateOf("tab-20")

            setContent {
                LavaTheme {
                    if (isOpen) {
                        OpenedDocumentsOverviewSheet(
                            tabs = tabs,
                            activeTabId = activeTabId,
                            scrollState = scrollState,
                            onSelectTab = {},
                            onCloseTab = {},
                            onTogglePinTab = {},
                            onCloseAllTabs = {},
                            onNewDocument = {},
                            onDismiss = { isOpen = false },
                        )
                    }
                }
            }

            waitForIdle()
            onNode(hasText("Doc 20.md")).assertExists()

            // Dismiss, switch active doc to tab-1, reopen
            isOpen = false
            waitForIdle()
            activeTabId = "tab-1"
            isOpen = true
            waitForIdle()

            onNode(hasText("Doc 1.md")).assertExists()
            assertEquals(0, scrollState.mainGridPosition.firstVisibleItemIndex)
        }

        composeUiTest("does not scroll when reopening if the new active document is already visible.") {
            val tabs = sampleTabs(20)
            val scrollState = OpenedDocumentsOverviewScrollState()
            var isOpen by mutableStateOf(true)
            var activeTabId by mutableStateOf("tab-20")

            setContent {
                LavaTheme {
                    if (isOpen) {
                        OpenedDocumentsOverviewSheet(
                            tabs = tabs,
                            activeTabId = activeTabId,
                            scrollState = scrollState,
                            onSelectTab = {},
                            onCloseTab = {},
                            onTogglePinTab = {},
                            onCloseAllTabs = {},
                            onNewDocument = {},
                            onDismiss = { isOpen = false },
                        )
                    }
                }
            }

            waitForIdle()
            val positionAfterFirstReveal = scrollState.mainGridPosition
            assertTrue(positionAfterFirstReveal.firstVisibleItemIndex > 0)

            // tab-19 is in the same visible bottom row as tab-20
            isOpen = false
            waitForIdle()
            activeTabId = "tab-19"
            isOpen = true
            waitForIdle()

            onNode(hasText("Doc 19.md")).assertExists()
            assertEquals(positionAfterFirstReveal, scrollState.mainGridPosition)
        }

        composeUiTest("preserves main grid scroll position when entering a group and navigating back.") {
            val tabs = sampleTabs(20)
            val group =
                DocumentTabGroup(
                    id = "group-bottom",
                    name = "Bottom Group",
                    tabIds = listOf("tab-19", "tab-20"),
                )
            val order = (1..18).map { "tab:tab-$it" } + "group:group-bottom"
            val scrollState = OpenedDocumentsOverviewScrollState()

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = tabs,
                        activeTabId = "tab-20",
                        tabGroups = listOf(group),
                        itemOrder = order,
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            val positionBeforeEnteringGroup = scrollState.mainGridPosition
            assertTrue(positionBeforeEnteringGroup.firstVisibleItemIndex > 0)

            onNode(hasText("Bottom Group")).performClick()
            waitForIdle()
            onNode(hasText("Doc 20.md")).assertExists()

            onNode(hasContentDescription("Back")).performClick()
            waitForIdle()

            onNode(hasText("Bottom Group")).assertExists()
            assertEquals(positionBeforeEnteringGroup, scrollState.mainGridPosition)
        }

        composeUiTest("remembers expanded group scroll position across back navigation when active doc is unchanged.") {
            val tabs = sampleTabs(16)
            val group =
                DocumentTabGroup(
                    id = "group-large",
                    name = "Large Group",
                    tabIds = tabs.map { it.id },
                )
            val scrollState = OpenedDocumentsOverviewScrollState()

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = tabs,
                        activeTabId = "tab-1",
                        tabGroups = listOf(group),
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = {},
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            onNode(hasText("Large Group")).performClick()
            waitForIdle()

            onNode(hasText("Doc 1.md")).performTouchInput { swipeUp() }
            waitForIdle()

            onNode(hasContentDescription("Back")).performClick()
            waitForIdle()
            val savedGroupPos = scrollState.groupGridPosition("group-large")
            assertTrue(
                savedGroupPos.firstVisibleItemIndex > 0 || savedGroupPos.firstVisibleItemScrollOffset > 0,
                "Expected group scroll position to be saved, got $savedGroupPos",
            )

            onNode(hasText("Large Group")).performClick()
            waitForIdle()
            assertEquals(savedGroupPos, scrollState.groupGridPosition("group-large"))
            onNode(hasText("Doc ${savedGroupPos.firstVisibleItemIndex + 1}.md")).assertExists()
        }

        composeUiTest("resets scroll state and reveal markers on close all.") {
            val tabs = sampleTabs(20)
            val scrollState = OpenedDocumentsOverviewScrollState()
            var currentTabs by mutableStateOf(tabs)

            setContent {
                LavaTheme {
                    OpenedDocumentsOverviewSheet(
                        tabs = currentTabs,
                        activeTabId = "tab-20",
                        scrollState = scrollState,
                        onSelectTab = {},
                        onCloseTab = {},
                        onTogglePinTab = {},
                        onCloseAllTabs = { currentTabs = emptyList() },
                        onNewDocument = {},
                        onDismiss = {},
                    )
                }
            }

            waitForIdle()
            assertTrue(scrollState.mainGridPosition.firstVisibleItemIndex > 0)

            onNode(hasContentDescription("Close All")).performClick()
            waitForIdle()

            assertEquals(OverviewScrollPosition(), scrollState.mainGridPosition)
            assertEquals(null, scrollState.lastRevealedMainActiveTabId)
        }
    }
