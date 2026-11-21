package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeAddIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderClosedIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderOpenIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeRootIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeShareIcon
import io.github.ptitjes.lava.ui.screens.workbench.ActivityItem
import io.github.ptitjes.lava.ui.screens.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronRightIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.SearchIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun IslandsLeftPanel(
    state: IslandsMockupState,
    onSelectDoc: (String) -> Unit,
    onHidePanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val title = leftActivityTitle(state.activeLeftActivity)

    IslandContainer(
        modifier = modifier.fillMaxHeight().width(IslandsTokens.LeftIslandWidth),
    ) {
        IslandsPanelHeader(
            title = title,
            showDropdown = state.activeLeftActivity == ActivityItem.EXPLORER,
            onClose = onHidePanel,
            actions = {
                if (state.activeLeftActivity == ActivityItem.EXPLORER) {
                    IslandsIconAction(isActive = false, onClick = {}) { tint ->
                        TreeAddIcon(tint = tint, size = 14.dp)
                    }
                    IslandsIconAction(isActive = false, onClick = {}) { tint ->
                        TreeShareIcon(tint = tint, size = 13.dp)
                    }
                }
            },
        )

        Column(
            modifier =
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (state.activeLeftActivity == ActivityItem.EXPLORER) {
                for (entry in IslandsSampleData.treeEntries) {
                    IslandsTreeRow(
                        entry = entry,
                        isSelected = entry.docId != null && entry.docId == state.activePrimaryDocId,
                        onClick = { entry.docId?.let(onSelectDoc) },
                    )
                }
            } else {
                IslandsActivityPlaceholder(
                    activity = state.activeLeftActivity,
                    onSelectDoc = onSelectDoc,
                )
            }
        }
    }
}

private fun leftActivityTitle(activity: ActivityItem): String =
    when (activity) {
        ActivityItem.EXPLORER -> "Explorer"
        ActivityItem.SEARCH -> "Search"
        ActivityItem.KEYRING -> "Keyring & Peers"
        ActivityItem.BACKLINKS -> "Knowledge Graph"
        ActivityItem.SETTINGS -> "Preferences"
    }

@Composable
internal fun IslandsPanelHeader(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    showDropdown: Boolean = false,
    actions: @Composable () -> Unit = {},
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(IslandsTokens.IslandHeaderHeight)
                .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            LavaText(
                text = title,
                style = typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = IslandsTokens.TextPrimary,
            )
            if (showDropdown) {
                ChevronDownIcon(tint = IslandsTokens.TextSecondary, size = 10.dp)
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            actions()
            IslandsIconAction(isActive = false, onClick = onClose) { tint ->
                CloseIcon(tint = tint, size = 12.dp)
            }
        }
    }
}

@Composable
private fun IslandsTreeRow(
    entry: MockTreeEntry,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val bg =
        when {
            isSelected -> IslandsTokens.TreeSelectedPill
            isHovered -> IslandsTokens.TreeHoverPill
            else -> Color.Transparent
        }
    val textColor =
        when {
            isSelected -> IslandsTokens.TextSelected
            entry.isModified -> IslandsTokens.TextModified
            else -> IslandsTokens.TextPrimary
        }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(IslandsTokens.TreeRowHeight)
                .clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                .background(bg)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(start = (entry.depth * 14 + 4).dp, end = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        IslandsTreeChevron(entry = entry)
        IslandsTreeNodeIcon(entry = entry, isSelected = isSelected)
        LavaText(
            text = entry.label,
            style =
                typography.bodySmall.copy(
                    fontWeight =
                        if (entry.isRoot || isSelected) FontWeight.Medium else FontWeight.Normal,
                ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        entry.badge?.let { IslandsTreeBadge(text = it) }
    }
}

@Composable
private fun IslandsTreeChevron(entry: MockTreeEntry) {
    Box(modifier = Modifier.size(14.dp), contentAlignment = Alignment.Center) {
        if (entry.isRoot || entry.isFolder) {
            if (entry.isExpanded) {
                ChevronDownIcon(tint = IslandsTokens.TextMuted, size = 10.dp)
            } else {
                ChevronRightIcon(tint = IslandsTokens.TextMuted, size = 10.dp)
            }
        }
    }
}

@Composable
private fun IslandsTreeNodeIcon(
    entry: MockTreeEntry,
    isSelected: Boolean,
) {
    when {
        entry.isRoot -> TreeRootIcon(tint = IslandsTokens.AccentBlue, size = 15.dp)
        entry.isFolder && entry.isExpanded ->
            TreeFolderOpenIcon(tint = IslandsTokens.AccentBlue, size = 15.dp)
        entry.isFolder -> TreeFolderClosedIcon(tint = IslandsTokens.TextSecondary, size = 15.dp)
        entry.kind == MockDocKind.MARKDOWN_LD ->
            TreeMarkdownLdDocumentIcon(
                tint = if (isSelected) IslandsTokens.TextSelected else IslandsTokens.AccentBlue,
                size = 15.dp,
            )
        entry.kind == MockDocKind.MARKDOWN ->
            TreeMarkdownDocumentIcon(
                tint = if (isSelected) IslandsTokens.TextSelected else IslandsTokens.TextSecondary,
                size = 15.dp,
            )
        else -> TreeDocumentIcon(tint = IslandsTokens.TextSecondary, size = 15.dp)
    }
}

@Composable
private fun IslandsTreeBadge(text: String) {
    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(IslandsTokens.InnerCardSurface)
                .border(1.dp, IslandsTokens.InnerCardBorder, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        LavaText(
            text = text,
            style =
                LavaTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                ),
            color = IslandsTokens.AccentBlue,
        )
    }
}

@Composable
private fun IslandsActivityPlaceholder(
    activity: ActivityItem,
    onSelectDoc: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column(
        modifier = modifier.fillMaxWidth().padding(spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        if (activity == ActivityItem.SEARCH) {
            IslandsInspectorCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    SearchIcon(tint = IslandsTokens.TextMuted, size = 13.dp)
                    LavaText(
                        text = "tachyon-induction",
                        style = typography.bodySmall,
                        color = IslandsTokens.TextPrimary,
                    )
                }
            }
            IslandsInspectorCard(onClick = { onSelectDoc(IslandsSampleData.DOC_HQBD) }) {
                LavaText(
                    text = "HQBD 9000 XT.md",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = IslandsTokens.TextPrimary,
                )
                LavaText(
                    text = "dual-core tachyon-induction grid...",
                    style = typography.labelSmall,
                    color = IslandsTokens.TextSecondary,
                )
            }
        } else {
            IslandsInspectorCard {
                LavaText(
                    text = "${leftActivityTitle(activity)} Island",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = IslandsTokens.TextPrimary,
                )
                LavaText(
                    text =
                        "Paired keys, RDF backlinks, and local workspace preferences appear here.",
                    style = typography.labelSmall,
                    color = IslandsTokens.TextSecondary,
                )
            }
        }
    }
}
