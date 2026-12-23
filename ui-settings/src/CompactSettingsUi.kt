package io.github.ptitjes.lava.ui.settings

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
import androidx.compose.ui.unit.dp
import com.slack.circuit.foundation.CircuitContent
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.kit.LavaBackHandler
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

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
            currentNode = currentNode,
            onBack = { state.eventSink(SettingsScreen.Event.NavigateBack) },
            onClose = { state.eventSink(SettingsScreen.Event.Close) },
        )

        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle))

        Column(
            modifier =
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            if (currentNode == null) {
                CompactSettingsRootList(
                    rootNodes = state.rootNodes,
                    onDrillDown = { state.eventSink(SettingsScreen.Event.DrillDown(it)) },
                )
            } else {
                CompactSettingsCategoryDetail(
                    currentNode = currentNode,
                    onDrillDown = { state.eventSink(SettingsScreen.Event.DrillDown(it)) },
                )
            }
        }
    }
}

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
    currentNode: SettingsScreen.TreeNode?,
    onBack: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.surfaceElevated)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (currentNode != null) {
            LavaTextButton(onClick = onBack) {
                LavaText("Back", color = colors.accentPrimary)
            }

            LavaText(
                text = currentNode.node.titleKey,
                style = typography.titleMedium,
                color = colors.textPrimary,
            )
        } else {
            LavaTextButton(onClick = onClose) {
                LavaText("Back", color = colors.accentPrimary)
            }

            LavaText(
                text = "Settings",
                style = typography.titleMedium,
                color = colors.textPrimary,
            )
        }

        LavaTextButton(onClick = onClose) {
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
                Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.md),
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
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(spacing.sm))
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
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
