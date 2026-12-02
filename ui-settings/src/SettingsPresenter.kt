package io.github.ptitjes.lava.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.runtime.Navigator
import com.slack.circuit.runtime.presenter.Presenter
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import io.github.ptitjes.lava.ui.contracts.SettingsNode
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanel
import io.github.ptitjes.lava.ui.contracts.SettingsScreen

@AssistedInject
public class SettingsPresenter(
    @Assisted private val screen: SettingsScreen,
    @Assisted private val navigator: Navigator,
    private val settingsNodes: Set<SettingsNode> = emptySet(),
    private val settingsPanels: Set<SettingsPanel> = emptySet(),
) : Presenter<SettingsScreen.State> {

    @CircuitInject(SettingsScreen::class, AppScope::class)
    @AssistedFactory
    public fun interface Factory {
        public fun create(screen: SettingsScreen, navigator: Navigator): SettingsPresenter
    }

    private data class NavState(
        val expandedNodeIds: Set<SettingsNodeId>,
        val selectedNodeId: SettingsNodeId?,
        val compactBackStack: List<SettingsNodeId>,
    )

    @Composable
    override fun present(): SettingsScreen.State {
        var navState by remember {
            mutableStateOf(
                NavState(
                    expandedNodeIds = settingsNodes.map { it.id }.toSet(),
                    selectedNodeId = screen.initialNodeId,
                    compactBackStack = listOfNotNull(screen.initialNodeId),
                ),
            )
        }

        val rootTreeNodes =
            remember(settingsNodes, settingsPanels, navState.expandedNodeIds) {
                assembleTree(
                    nodes = settingsNodes,
                    panels = settingsPanels,
                    expandedNodeIds = navState.expandedNodeIds,
                )
            }

        val effectiveSelectedNodeId =
            navState.selectedNodeId ?: rootTreeNodes.firstOrNull()?.node?.id

        val selectedTreeNode =
            remember(rootTreeNodes, effectiveSelectedNodeId) {
                effectiveSelectedNodeId?.let { findNodeInTree(rootTreeNodes, it) }
            }

        val currentCompactNodeId = navState.compactBackStack.lastOrNull()
        val currentCompactTreeNode =
            remember(rootTreeNodes, currentCompactNodeId) {
                currentCompactNodeId?.let { findNodeInTree(rootTreeNodes, it) }
            }

        return SettingsScreen.State(
            rootNodes = rootTreeNodes,
            selectedNodeId = effectiveSelectedNodeId,
            selectedNode = selectedTreeNode,
            compactBackStack = navState.compactBackStack,
            currentCompactNode = currentCompactTreeNode,
            eventSink = { event ->
                navState = handleEvent(navState, event, navigator)
            },
        )
    }

    private fun handleEvent(
        currentState: NavState,
        event: SettingsScreen.Event,
        navigator: Navigator,
    ): NavState =
        when (event) {
            is SettingsScreen.Event.SelectNode -> {
                currentState.copy(selectedNodeId = event.nodeId)
            }

            is SettingsScreen.Event.ToggleNodeExpansion -> {
                val newExpanded =
                    if (currentState.expandedNodeIds.contains(event.nodeId)) {
                        currentState.expandedNodeIds - event.nodeId
                    } else {
                        currentState.expandedNodeIds + event.nodeId
                    }
                currentState.copy(expandedNodeIds = newExpanded)
            }

            is SettingsScreen.Event.DrillDown -> {
                currentState.copy(
                    compactBackStack = currentState.compactBackStack + event.nodeId,
                    selectedNodeId = event.nodeId,
                )
            }

            is SettingsScreen.Event.NavigateBack -> {
                if (currentState.compactBackStack.isNotEmpty()) {
                    currentState.copy(
                        compactBackStack = currentState.compactBackStack.dropLast(1),
                    )
                } else {
                    navigator.pop()
                    currentState
                }
            }

            is SettingsScreen.Event.Close -> {
                navigator.pop()
                currentState
            }
        }

    public companion object {
        public fun assembleTree(
            nodes: Set<SettingsNode>,
            panels: Set<SettingsPanel>,
            expandedNodeIds: Set<SettingsNodeId> = emptySet(),
        ): List<SettingsScreen.TreeNode> {
            val panelsByNode = panels.groupBy { it.nodeId }
            val nodesByParent = nodes.groupBy { it.parentId }

            fun buildNodes(parentId: SettingsNodeId?): List<SettingsScreen.TreeNode> {
                val children =
                    nodesByParent[parentId]
                        .orEmpty()
                        .sortedWith(
                            compareBy<SettingsNode> { it.order }
                                .thenBy { it.titleKey }
                                .thenBy { it.id.value },
                        )
                return children.map { node ->
                    val nodePanels =
                        panelsByNode[node.id]
                            .orEmpty()
                            .sortedWith(
                                compareBy<SettingsPanel> { it.order }.thenBy { it.id.value },
                            )
                    SettingsScreen.TreeNode(
                        node = node,
                        children = buildNodes(node.id),
                        panels = nodePanels,
                        isExpanded = expandedNodeIds.contains(node.id),
                    )
                }
            }

            return buildNodes(null)
        }

        public fun findNodeInTree(
            tree: List<SettingsScreen.TreeNode>,
            nodeId: SettingsNodeId,
        ): SettingsScreen.TreeNode? {
            for (item in tree) {
                if (item.node.id == nodeId) return item
                val foundInChildren = findNodeInTree(item.children, nodeId)
                if (foundInChildren != null) return foundInChildren
            }
            return null
        }
    }
}
