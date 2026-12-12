package io.github.ptitjes.lava.ui.settings

import com.slack.circuit.runtime.screen.Screen
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import io.github.ptitjes.lava.ui.contracts.SettingsPanelId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.Serializable

@Serializable
private data class DummyPanelScreen(val name: String) : Screen

val SettingsTreeAssemblyTest by testSuite {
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
}
