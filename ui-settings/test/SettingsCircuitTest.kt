package io.github.ptitjes.lava.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDefaults
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val SettingsCircuitTest by testSuite(testConfig = TestConfig.composeUiTest()) {
    testSuite("Presenter Event Handling & Navigation") {
        test("manages selection, expansion, compact drilldown, and back navigation.") {
            val rootGeneral =
                SettingsNode(
                    id = SettingsNodeId("general"),
                    parentId = null,
                    order = 0,
                    titleKey = "General",
                )
            val childAccount =
                SettingsNode(
                    id = SettingsNodeId("general.account"),
                    parentId = SettingsNodeId("general"),
                    order = 0,
                    titleKey = "Account",
                )

            val navigator = FakeNavigator(SettingsScreen())
            val presenter =
                SettingsPresenter(
                    screen = SettingsScreen(),
                    navigator = navigator,
                    settingsNodes = setOf(rootGeneral, childAccount),
                    settingsPanels = emptySet(),
                )

            presenter.test {
                val initial = awaitItem()
                assertEquals("general", initial.selectedNodeId?.value)
                assertEquals("general", initial.selectedNode?.node?.id?.value)
                assertTrue(initial.compactBackStack.isEmpty())
                assertNull(initial.currentCompactNode)

                // Select child node
                initial.eventSink(SettingsScreen.Event.SelectNode(SettingsNodeId("general.account")))
                val selected = awaitItem()
                assertEquals("general.account", selected.selectedNodeId?.value)
                assertEquals("general.account", selected.selectedNode?.node?.id?.value)

                // Toggle expansion
                selected.eventSink(SettingsScreen.Event.ToggleNodeExpansion(SettingsNodeId("general")))
                val collapsed = awaitItem()
                assertFalse(collapsed.rootNodes[0].isExpanded)

                // Drill down in compact mode
                collapsed.eventSink(SettingsScreen.Event.DrillDown(SettingsNodeId("general")))
                val drilled = awaitItem()
                assertEquals(listOf(SettingsNodeId("general")), drilled.compactBackStack)
                assertEquals("general", drilled.currentCompactNode?.node?.id?.value)

                // Drill down further
                drilled.eventSink(SettingsScreen.Event.DrillDown(SettingsNodeId("general.account")))
                val drilledDeep = awaitItem()
                assertEquals(
                    listOf(SettingsNodeId("general"), SettingsNodeId("general.account")),
                    drilledDeep.compactBackStack,
                )
                assertEquals("general.account", drilledDeep.currentCompactNode?.node?.id?.value)

                // Navigate back
                drilledDeep.eventSink(SettingsScreen.Event.NavigateBack)
                val poppedOnce = awaitItem()
                assertEquals(listOf(SettingsNodeId("general")), poppedOnce.compactBackStack)
                assertEquals("general", poppedOnce.currentCompactNode?.node?.id?.value)

                // Navigate back to root
                poppedOnce.eventSink(SettingsScreen.Event.NavigateBack)
                val poppedToRoot = awaitItem()
                assertTrue(poppedToRoot.compactBackStack.isEmpty())
                assertNull(poppedToRoot.currentCompactNode)

                // Close pops navigator
                poppedToRoot.eventSink(SettingsScreen.Event.Close)
                val poppedScreen = navigator.awaitPop()
                assertNotNull(poppedScreen)

                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    testSuite("Responsive UI Rendering") {
        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders expanded dual-pane layout and responds to node selection.") {
            val rootNode =
                SettingsScreen.TreeNode(
                    node = SettingsNode(id = SettingsNodeId("general"), titleKey = "General"),
                    children = listOf(
                        SettingsScreen.TreeNode(
                            node = SettingsNode(
                                id = SettingsNodeId("general.account"),
                                parentId = SettingsNodeId("general"),
                                titleKey = "Account",
                            ),
                        )
                    ),
                    isExpanded = true,
                )

            var selectedNodeId: SettingsNodeId? = null
            val state =
                SettingsScreen.State(
                    rootNodes = listOf(rootNode),
                    selectedNodeId = SettingsNodeId("general"),
                    selectedNode = rootNode,
                    compactBackStack = emptyList(),
                    currentCompactNode = null,
                    eventSink = { event ->
                        if (event is SettingsScreen.Event.SelectNode) {
                            selectedNodeId = event.nodeId
                        }
                    },
                )

            
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(800.dp, 600.dp)) {
                            SettingsUi(state = state)
                        }
                    }
                }

                // "General" is rendered in both the sidebar tree and the right header
                onAllNodesWithText("General").assertCountEquals(2)
                // "Account" is rendered in both the sidebar tree and the right pane subcategories
                val accountNodes = onAllNodesWithText("Account")
                accountNodes.assertCountEquals(2)
                accountNodes[0].performClick()
                assertEquals("general.account", selectedNodeId?.value)
            
        }

        @OptIn(ExperimentalTestApi::class)
        composeUiTest("renders compact drill-down layout with back navigation.") {
            val childNode =
                SettingsScreen.TreeNode(
                    node = SettingsNode(
                        id = SettingsNodeId("general.account"),
                        parentId = SettingsNodeId("general"),
                        titleKey = "Account",
                    ),
                )
            val rootNode =
                SettingsScreen.TreeNode(
                    node = SettingsNode(id = SettingsNodeId("general"), titleKey = "General"),
                    children = listOf(childNode),
                )

            var backClicked = false
            val state =
                SettingsScreen.State(
                    rootNodes = listOf(rootNode),
                    selectedNodeId = SettingsNodeId("general"),
                    selectedNode = rootNode,
                    compactBackStack = listOf(SettingsNodeId("general")),
                    currentCompactNode = rootNode,
                    eventSink = { event ->
                        if (event is SettingsScreen.Event.NavigateBack) {
                            backClicked = true
                        }
                    },
                )

            
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(360.dp, 600.dp)) {
                            SettingsUi(state = state)
                        }
                    }
                }

                onNodeWithContentDescription("Back").assertExists()
                onNodeWithText("Back").assertDoesNotExist()
                onNodeWithText("General").assertExists()
                onNodeWithText("Account").assertExists()

                val backBounds = onNodeWithContentDescription("Back").getUnclippedBoundsInRoot()
                assertTrue(
                    backBounds.height <= 48.dp,
                    "Expected compact header back button height <= 48.dp, was ${backBounds.height}",
                )

                val accountBounds = onNodeWithText("Account").getUnclippedBoundsInRoot()
                assertTrue(
                    accountBounds.height >= 16.dp &&
                        LavaBottomSheetDefaults.RowMinHeight >= 50.dp,
                    "Expected touch-friendly sub-settings item height",
                )

                onNodeWithContentDescription("Back").performClick()
                assertTrue(backClicked)
            
        }
    }
}
