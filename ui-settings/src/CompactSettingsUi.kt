package io.github.ptitjes.lava.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.slack.circuit.foundation.CircuitContent
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.kit.LavaBackHandler
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDefaults
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

private const val PANEL_ANIM_DURATION_MS = 240
private const val PANEL_FADE_IN_DURATION_MS = 200
private const val PANEL_FADE_OUT_DURATION_MS = 160

@Composable
internal fun CompactSettingsView(
    state: SettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val currentNode = state.currentCompactNode

    LavaBackHandler(enabled = true) {
        if (currentNode != null) {
            state.eventSink(SettingsScreen.Event.NavigateBack)
        } else {
            state.eventSink(SettingsScreen.Event.Close)
        }
    }

    Column(modifier = modifier.fillMaxSize().background(colors.surface)) {
        CompactSettingsHeader(
            backStack = state.compactBackStack,
            rootNodes = state.rootNodes,
            currentNode = currentNode,
            onBack = { state.eventSink(SettingsScreen.Event.NavigateBack) },
            onClose = { state.eventSink(SettingsScreen.Event.Close) },
        )

        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle))

        CompactSettingsAnimatedPanel(
            state = state,
            currentNode = currentNode,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun CompactSettingsAnimatedPanel(
    state: SettingsScreen.State,
    currentNode: SettingsScreen.TreeNode?,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    AnimatedContent(
        targetState = state.compactBackStack,
        modifier = modifier,
        transitionSpec = {
            compactPanelTransition(isForward = targetState.size >= initialState.size)
        },
        label = "compact_settings_panel",
    ) { targetBackStack ->
        val targetNode =
            if (targetBackStack == state.compactBackStack) {
                currentNode
            } else {
                findTreeNode(state.rootNodes, targetBackStack)
            }

        Column(
            modifier =
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            if (targetNode == null) {
                CompactSettingsRootList(
                    rootNodes = state.rootNodes,
                    onDrillDown = { state.eventSink(SettingsScreen.Event.DrillDown(it)) },
                )
            } else {
                CompactSettingsCategoryDetail(
                    currentNode = targetNode,
                    onDrillDown = { state.eventSink(SettingsScreen.Event.DrillDown(it)) },
                )
            }
        }
    }
}

private fun AnimatedContentTransitionScope<*>.compactPanelTransition(isForward: Boolean) =
    (if (isForward) {
            slideInHorizontally(
                animationSpec = tween(PANEL_ANIM_DURATION_MS),
                initialOffsetX = { it },
            ) + fadeIn(animationSpec = tween(PANEL_FADE_IN_DURATION_MS)) togetherWith
                slideOutHorizontally(
                    animationSpec = tween(PANEL_ANIM_DURATION_MS),
                    targetOffsetX = { -it / 3 },
                ) + fadeOut(animationSpec = tween(PANEL_FADE_OUT_DURATION_MS))
        } else {
            slideInHorizontally(
                animationSpec = tween(PANEL_ANIM_DURATION_MS),
                initialOffsetX = { -it / 3 },
            ) + fadeIn(animationSpec = tween(PANEL_FADE_IN_DURATION_MS)) togetherWith
                slideOutHorizontally(
                    animationSpec = tween(PANEL_ANIM_DURATION_MS),
                    targetOffsetX = { it },
                ) + fadeOut(animationSpec = tween(PANEL_FADE_OUT_DURATION_MS))
        })
        .using(SizeTransform(clip = true))

@Composable
private fun CompactSettingsRootList(
    rootNodes: List<SettingsScreen.TreeNode>,
    onDrillDown: (SettingsNodeId) -> Unit,
) {
    for (rootNode in rootNodes) {
        CompactRowItem(
            treeNode = rootNode,
            onClick = { onDrillDown(rootNode.node.id) },
        )
    }
}

@Composable
private fun CompactSettingsCategoryDetail(
    currentNode: SettingsScreen.TreeNode,
    onDrillDown: (SettingsNodeId) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    for (panel in currentNode.panels) {
        CircuitContent(screen = panel.screen, modifier = Modifier.fillMaxWidth())
    }

    if (currentNode.children.isNotEmpty()) {
        if (currentNode.panels.isNotEmpty()) {
            LavaText(
                text = "Subcategories",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }

        for (child in currentNode.children) {
            CompactRowItem(
                treeNode = child,
                onClick = { onDrillDown(child.node.id) },
            )
        }
    }

    if (currentNode.panels.isEmpty() && currentNode.children.isEmpty()) {
        LavaText(
            text = "No settings available in this category.",
            style = typography.bodyMedium,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun CompactSettingsHeader(
    backStack: List<SettingsNodeId>,
    rootNodes: List<SettingsScreen.TreeNode>,
    currentNode: SettingsScreen.TreeNode?,
    onBack: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val headerHeight = spacing.titleBarHeightTouch + 4.dp

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(headerHeight)
                .background(colors.surfaceElevated)
                .padding(horizontal = spacing.xs),
    ) {
        AnimatedContent(
            targetState = backStack,
            modifier = Modifier.fillMaxSize().padding(end = headerHeight),
            transitionSpec = {
                compactPanelTransition(isForward = targetState.size >= initialState.size)
            },
            label = "compact_settings_header",
        ) { targetBackStack ->
            val targetNode =
                if (targetBackStack == backStack) {
                    currentNode
                } else {
                    findTreeNode(rootNodes, targetBackStack)
                }

            CompactSettingsHeaderContent(
                title = targetNode?.node?.titleKey ?: "Settings",
                headerHeight = headerHeight,
                onBackClick = if (targetNode != null) onBack else onClose,
            )
        }

        LavaIconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterEnd).size(headerHeight),
        ) {
            LavaIcon(
                imageVector = LavaIcons.close,
                contentDescription = "Close",
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CompactSettingsHeaderContent(
    title: String,
    headerHeight: Dp,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(modifier = modifier.fillMaxSize()) {
        LavaIconButton(
            onClick = onBackClick,
            modifier = Modifier.align(Alignment.CenterStart).size(headerHeight),
        ) {
            LavaIcon(
                imageVector = LavaIcons.arrowBack,
                contentDescription = "Back",
                tint = colors.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }

        LavaText(
            text = title,
            style = typography.titleMedium,
            color = colors.textPrimary,
            modifier = Modifier.align(Alignment.Center).padding(start = headerHeight),
        )
    }
}

@Composable
private fun CompactRowItem(
    treeNode: SettingsScreen.TreeNode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val hasNavigation = treeNode.children.isNotEmpty() || treeNode.panels.isNotEmpty()

    LavaSurface(
        modifier =
            modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        color = colors.surfaceElevated,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = LavaBottomSheetDefaults.RowMinHeight)
                    .padding(horizontal = spacing.lg, vertical = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val icon = treeNode.node.icon
                if (icon != null) {
                    LavaIcon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(spacing.md))
                }

                LavaText(
                    text = treeNode.node.titleKey,
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                )
            }

            if (hasNavigation) {
                LavaIcon(
                    imageVector = LavaIcons.chevronRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun findTreeNode(
    rootNodes: List<SettingsScreen.TreeNode>,
    backStack: List<SettingsNodeId>,
): SettingsScreen.TreeNode? {
    val targetId = backStack.lastOrNull() ?: return null
    return findTreeNodeById(rootNodes, targetId)
}

private fun findTreeNodeById(
    nodes: List<SettingsScreen.TreeNode>,
    id: SettingsNodeId,
): SettingsScreen.TreeNode? {
    for (node in nodes) {
        if (node.node.id == id) return node
        val found = findTreeNodeById(node.children, id)
        if (found != null) return found
    }
    return null
}
