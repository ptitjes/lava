package io.github.ptitjes.lava.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.CircuitContent
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsScreen
import io.github.ptitjes.lava.ui.icons.LavaIcons
import io.github.ptitjes.lava.ui.kit.LavaIcon
import io.github.ptitjes.lava.ui.kit.LavaSurface
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
import io.github.ptitjes.lava.ui.theme.LavaTheme

public val LocalOnSettingsTitleChanged: ProvidableCompositionLocal<((String) -> Unit)?> =
    staticCompositionLocalOf {
        null
    }

@CircuitInject(SettingsScreen::class, AppScope::class)
@Composable
public fun SettingsUi(state: SettingsScreen.State, modifier: Modifier = Modifier) {
    val onTitleChanged = LocalOnSettingsTitleChanged.current
    val selectedTitle = state.selectedNode?.node?.titleKey ?: "Settings"
    LaunchedEffect(onTitleChanged, selectedTitle) {
        onTitleChanged?.invoke(selectedTitle)
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(LavaTheme.colors.surfaceTitleBar),
    ) {
        val isCompact = maxWidth < 600.dp

        if (isCompact) {
            CompactSettingsView(state = state)
        } else {
            ExpandedSettingsView(
                state = state,
                showHeader = onTitleChanged == null,
            )
        }
    }
}

@Composable
private fun ExpandedSettingsView(
    state: SettingsScreen.State,
    showHeader: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors

    Row(modifier = modifier.fillMaxSize()) {
        SettingsTreeSidebar(
            state = state,
            showHeader = showHeader,
            modifier = Modifier.width(260.dp).fillMaxHeight(),
        )

        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(colors.borderSubtle))

        SettingsDetailPane(
            state = state,
            showHeader = showHeader,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun SettingsTreeSidebar(
    state: SettingsScreen.State,
    showHeader: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = modifier.background(colors.surfaceTitleBar).padding(vertical = spacing.md),
    ) {
        if (showHeader) {
            Row(
                modifier =
                    Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text = "Settings",
                    style = typography.titleMedium,
                    color = colors.textPrimary,
                )
            }

            Spacer(modifier = Modifier.height(spacing.sm))
        }

        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
        ) {
            for (rootNode in state.rootNodes) {
                TreeNodeItem(
                    treeNode = rootNode,
                    selectedNodeId = state.selectedNodeId,
                    depth = 0,
                    onSelectNode = { state.eventSink(SettingsScreen.Event.SelectNode(it)) },
                    onToggleExpansion = {
                        state.eventSink(SettingsScreen.Event.ToggleNodeExpansion(it))
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsDetailPane(
    state: SettingsScreen.State,
    showHeader: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(modifier = modifier.background(colors.surfaceTitleBar)) {
        if (showHeader) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colors.surfaceTitleBar)
                        .padding(horizontal = spacing.lg, vertical = spacing.md),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text = state.selectedNode?.node?.titleKey ?: "Settings",
                    style = typography.titleMedium,
                    color = colors.textPrimary,
                )

                LavaTextButton(onClick = { state.eventSink(SettingsScreen.Event.Close) }) {
                    LavaText(
                        text = "✕",
                        style = typography.bodyMedium,
                        color = colors.textMuted,
                    )
                }
            }

            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle))
        }

        SettingsPanelList(
            selectedNode = state.selectedNode,
            onSelectNode = { state.eventSink(SettingsScreen.Event.SelectNode(it)) },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun SettingsPanelList(
    selectedNode: SettingsScreen.TreeNode?,
    onSelectNode: (SettingsNodeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(spacing.lg),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        if (selectedNode != null) {
            for (panel in selectedNode.panels) {
                CircuitContent(screen = panel.screen, modifier = Modifier.fillMaxWidth())
            }

            if (selectedNode.children.isNotEmpty()) {
                if (selectedNode.panels.isNotEmpty()) {
                    LavaText(
                        text = "Subcategories",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    for (child in selectedNode.children) {
                        ChildCategoryCard(
                            treeNode = child,
                            onClick = { onSelectNode(child.node.id) },
                        )
                    }
                }
            }

            if (selectedNode.panels.isEmpty() && selectedNode.children.isEmpty()) {
                LavaText(
                    text = "No settings available in this category.",
                    style = typography.bodyMedium,
                    color = colors.textMuted,
                )
            }
        } else {
            LavaText(
                text = "Select a category from the left.",
                style = typography.bodyMedium,
                color = colors.textMuted,
            )
        }
    }
}

@Composable
private fun TreeNodeItem(
    treeNode: SettingsScreen.TreeNode,
    selectedNodeId: SettingsNodeId?,
    depth: Int,
    onSelectNode: (SettingsNodeId) -> Unit,
    onToggleExpansion: (SettingsNodeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSelected = treeNode.node.id == selectedNodeId
    val hasChildren = treeNode.children.isNotEmpty()

    Column(modifier = modifier.fillMaxWidth()) {
        TreeNodeRow(
            treeNode = treeNode,
            isSelected = isSelected,
            hasChildren = hasChildren,
            depth = depth,
            onSelectNode = onSelectNode,
            onToggleExpansion = onToggleExpansion,
        )

        if (hasChildren && treeNode.isExpanded) {
            for (child in treeNode.children) {
                TreeNodeItem(
                    treeNode = child,
                    selectedNodeId = selectedNodeId,
                    depth = depth + 1,
                    onSelectNode = onSelectNode,
                    onToggleExpansion = onToggleExpansion,
                )
            }
        }
    }
}

@Composable
private fun TreeNodeRow(
    treeNode: SettingsScreen.TreeNode,
    isSelected: Boolean,
    hasChildren: Boolean,
    depth: Int,
    onSelectNode: (SettingsNodeId) -> Unit,
    onToggleExpansion: (SettingsNodeId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val background = if (isSelected) colors.accentSelected else Color.Transparent

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.xs, vertical = 2.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(background)
                .clickable { onSelectNode(treeNode.node.id) }
                .padding(start = (depth * 16 + 8).dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasChildren) {
            Box(
                modifier = Modifier.size(20.dp).clickable { onToggleExpansion(treeNode.node.id) },
                contentAlignment = Alignment.Center,
            ) {
                LavaIcon(
                    imageVector =
                        if (treeNode.isExpanded) LavaIcons.chevronDown else LavaIcons.chevronRight,
                    contentDescription = if (treeNode.isExpanded) "Collapse" else "Expand",
                    tint = if (isSelected) colors.textPrimary else colors.textMuted,
                    modifier = Modifier.size(14.dp),
                )
            }
        } else {
            Spacer(modifier = Modifier.size(20.dp))
        }

        Spacer(modifier = Modifier.width(spacing.xs))

        val icon = treeNode.node.icon
        if (icon != null) {
            LavaIcon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(spacing.xs))
        }

        LavaText(
            text = treeNode.node.titleKey,
            style = typography.bodyMedium,
            color = if (isSelected) colors.textPrimary else colors.textMuted,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ChildCategoryCard(
    treeNode: SettingsScreen.TreeNode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaSurface(
        modifier =
            modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick),
        color = colors.surfaceElevated,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.sm),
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

            LavaIcon(
                imageVector = LavaIcons.chevronRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun CompactSettingsView(
    state: SettingsScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val currentNode = state.currentCompactNode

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
                for (rootNode in state.rootNodes) {
                    CompactRowItem(
                        treeNode = rootNode,
                        onClick = {
                            state.eventSink(SettingsScreen.Event.DrillDown(rootNode.node.id))
                        },
                    )
                }
            } else {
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
                            onClick = {
                                state.eventSink(SettingsScreen.Event.DrillDown(child.node.id))
                            },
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
        }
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
            LavaText(
                text = "Settings",
                style = typography.titleMedium,
                color = colors.textPrimary,
            )
        }

        LavaTextButton(onClick = onClose) {
            LavaText(
                text = "✕",
                style = typography.bodyMedium,
                color = colors.textMuted,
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
