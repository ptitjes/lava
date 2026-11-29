package io.github.ptitjes.lava.ui.screens.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import io.github.ptitjes.lava.ui.di.AppGraph
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.PeerId

@Serializable
private data class DummyPanelScreen(val name: String) : Screen

val SettingsCircuitTest by testSuite {
    testSuite("Circuit DI Registration") {
        test("resolves presenter and ui factories from AppGraph.") {
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = InMemoryDurableStore(),
                        projectionDriver = null,
                        peerId = "peer-settings-test",
                        loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-settings-test")),
                        dispatcher = Dispatchers.Default,
                    )
            val appGraph =
                createGraphFactory<AppGraph.Factory>()
                    .create(
                        coreGraph = coreGraph,
                    )
            coreGraph.start()
            try {
                val circuit = appGraph.circuit
                assertNotNull(circuit)

                val screen = SettingsScreen()
                val navigator = FakeNavigator(screen)

                val presenter = circuit.presenter(screen, navigator)
                assertNotNull(presenter, "SettingsPresenter should be registered in Circuit")

                val ui = circuit.ui(screen)
                assertNotNull(ui, "SettingsUi should be registered in Circuit")
            } finally {
                appGraph.close()
                coreGraph.close()
            }
        }
    }

    testSuite("Tree Assembly & Deterministic Ordering") {
        test("assembles hierarchical tree with correct sibling, panel, and depth ordering.") {
            val rootGeneral =
                SettingsNode(
                    id = SettingsNodeId("general"),
                    parentId = null,
                    order = 10,
                    titleKey = "General",
                )
            val rootAppearance =
                SettingsNode(
                    id = SettingsNodeId("appearance"),
                    parentId = null,
                    order = 20,
                    titleKey = "Appearance",
                )
            val rootAdvanced =
                SettingsNode(
                    id = SettingsNodeId("advanced"),
                    parentId = null,
                    order = 30,
                    titleKey = "Advanced",
                )

            // Child nodes under General (depth 2)
            val childAbout =
                SettingsNode(
                    id = SettingsNodeId("general.about"),
                    parentId = SettingsNodeId("general"),
                    order = 2,
                    titleKey = "About",
                )
            val childAccount =
                SettingsNode(
                    id = SettingsNodeId("general.account"),
                    parentId = SettingsNodeId("general"),
                    order = 1,
                    titleKey = "Account",
                )

            // Deep child under Account (depth 3)
            val deepSecurity =
                SettingsNode(
                    id = SettingsNodeId("general.account.security"),
                    parentId = SettingsNodeId("general.account"),
                    order = 1,
                    titleKey = "Security & Keys",
                )

            // Panels contributed across modules
            val panelGeneral1 =
                SettingsPanel(
                    id = SettingsPanelId("gen-overview"),
                    nodeId = SettingsNodeId("general"),
                    order = 1,
                    screen = DummyPanelScreen("GeneralOverview"),
                )
            val panelGeneral2 =
                SettingsPanel(
                    id = SettingsPanelId("gen-info"),
                    nodeId = SettingsNodeId("general"),
                    order = 2,
                    screen = DummyPanelScreen("GeneralInfo"),
                )
            val panelAccount =
                SettingsPanel(
                    id = SettingsPanelId("acc-details"),
                    nodeId = SettingsNodeId("general.account"),
                    order = 0,
                    screen = DummyPanelScreen("AccountDetails"),
                )
            val panelSecurity =
                SettingsPanel(
                    id = SettingsPanelId("sec-keys"),
                    nodeId = SettingsNodeId("general.account.security"),
                    order = 0,
                    screen = DummyPanelScreen("SecurityKeys"),
                )

            val allNodes =
                setOf(
                    rootAdvanced,
                    rootAppearance,
                    rootGeneral,
                    childAbout,
                    childAccount,
                    deepSecurity,
                )
            val allPanels = setOf(panelGeneral2, panelGeneral1, panelAccount, panelSecurity)

            val tree =
                SettingsPresenter.assembleTree(
                    nodes = allNodes,
                    panels = allPanels,
                    expandedNodeIds = setOf(SettingsNodeId("general")),
                )

            // Verify root node ordering
            assertEquals(3, tree.size)
            assertEquals("general", tree[0].node.id.value)
            assertEquals("appearance", tree[1].node.id.value)
            assertEquals("advanced", tree[2].node.id.value)

            // Verify General node has panels and children
            val generalNode = tree[0]
            assertEquals(2, generalNode.panels.size)
            assertEquals("gen-overview", generalNode.panels[0].id.value)
            assertEquals("gen-info", generalNode.panels[1].id.value)

            assertEquals(2, generalNode.children.size)
            assertEquals("general.account", generalNode.children[0].node.id.value)
            assertEquals("general.about", generalNode.children[1].node.id.value)

            // Verify depth 3 child
            val accountNode = generalNode.children[0]
            assertEquals(1, accountNode.panels.size)
            assertEquals("acc-details", accountNode.panels[0].id.value)

            assertEquals(1, accountNode.children.size)
            val securityNode = accountNode.children[0]
            assertEquals("general.account.security", securityNode.node.id.value)
            assertEquals(1, securityNode.panels.size)
            assertEquals("sec-keys", securityNode.panels[0].id.value)

            // Verify node lookup
            val foundDeep =
                SettingsPresenter.findNodeInTree(tree, SettingsNodeId("general.account.security"))
            assertNotNull(foundDeep)
            assertEquals("Security & Keys", foundDeep.node.titleKey)

            val notFound =
                SettingsPresenter.findNodeInTree(tree, SettingsNodeId("nonexistent"))
            assertNull(notFound)
        }
    }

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
        test("renders expanded dual-pane layout and responds to node selection.") {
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

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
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
        }

        test("renders compact drill-down layout with back navigation.") {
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

            @OptIn(ExperimentalTestApi::class)
            runComposeUiTest {
                setContent {
                    LavaTheme {
                        Box(modifier = Modifier.size(360.dp, 600.dp)) {
                            SettingsUi(state = state)
                        }
                    }
                }

                onNodeWithText("Back").assertExists()
                onNodeWithText("General").assertExists()
                onNodeWithText("Account").assertExists()

                onNodeWithText("Back").performClick()
                assertTrue(backClicked)
            }
        }
    }
}
