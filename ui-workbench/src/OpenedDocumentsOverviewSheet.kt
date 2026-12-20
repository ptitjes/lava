@file:Suppress("LongMethod")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaHorizontalDivider
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaModalBottomSheet
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

private val GroupHeaderColors: List<Color> =
    listOf(
        Color(0xFFF06292), // Pink
        Color(0xFF7986CB), // Indigo
        Color(0xFF4DB6AC), // Teal
        Color(0xFFFFB74D), // Amber
        Color(0xFF9575CD), // Purple
        Color(0xFF81C784), // Green
    )

/**
 * Modal bottom sheet presenting a 2-column grid overview of all opened documents with
 * Firefox-for-Android-style document grouping.
 */
@Composable
public fun OpenedDocumentsOverviewSheet(
    tabs: List<EditorTab>,
    activeTabId: String?,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onCloseOtherTabs: (keepTabId: String) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewDocument: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activeDocId: String? = null,
    activeRootId: String? = null,
    tabGroups: List<DocumentTabGroup> = emptyList(),
    onTabGroupsChange: (List<DocumentTabGroup>) -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    var expandedGroupId by remember { mutableStateOf<String?>(null) }

    val effectiveTabs =
        remember(tabs, activeDocId, activeRootId) {
            resolveEffectiveTabs(tabs, activeDocId, activeRootId)
        }

    val effectiveTabById = remember(effectiveTabs) { effectiveTabs.associateBy { it.id } }

    // Prune stale tab IDs from groups and drop empty groups
    val activeGroups =
        remember(tabGroups, effectiveTabById) {
            tabGroups
                .map { group ->
                    group.copy(tabIds = group.tabIds.filter { it in effectiveTabById })
                }
                .filter { it.tabIds.isNotEmpty() }
        }

    val groupedTabIds = remember(activeGroups) { activeGroups.flatMap { it.tabIds }.toSet() }

    val ungroupedTabs =
        remember(effectiveTabs, groupedTabIds) {
            effectiveTabs.filter { it.id !in groupedTabIds }.sortedByDescending { it.isPinned }
        }

    val currentActiveTab =
        remember(effectiveTabs, activeTabId, activeDocId, activeRootId) {
            resolveCurrentActiveTab(effectiveTabs, activeTabId, activeDocId, activeRootId)
        }

    val expandedGroup = activeGroups.firstOrNull { it.id == expandedGroupId }

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier.semantics { contentDescription = "Opened Documents Overview" },
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .padding(bottom = spacing.md),
        ) {
            OverviewSheetHeader(
                expandedGroup = expandedGroup,
                totalTabCount = effectiveTabs.size,
                onBack = { expandedGroupId = null },
                onUngroup = { groupId ->
                    onTabGroupsChange(tabGroups.filterNot { it.id == groupId })
                    if (expandedGroupId == groupId) expandedGroupId = null
                },
                onNewDocument = onNewDocument,
            )

            if (expandedGroup == null && effectiveTabs.isNotEmpty()) {
                OverviewSheetActionsRow(
                    canCloseOthers = currentActiveTab != null && effectiveTabs.size > 1,
                    onCreateGroup = {
                        val seedTab = currentActiveTab ?: ungroupedTabs.firstOrNull()
                        if (seedTab != null) {
                            onTabGroupsChange(createGroupForTab(tabGroups, seedTab.id))
                        }
                    },
                    onCloseOthers = { currentActiveTab?.let { onCloseOtherTabs(it.id) } },
                    onCloseAll = onCloseAllTabs,
                )
            }

            LavaHorizontalDivider(
                color = colors.borderSubtle,
                modifier = Modifier.padding(vertical = spacing.xs),
            )

            OverviewSheetContent(
                effectiveTabs = effectiveTabs,
                effectiveTabById = effectiveTabById,
                activeGroups = activeGroups,
                ungroupedTabs = ungroupedTabs,
                expandedGroup = expandedGroup,
                currentActiveTabId = currentActiveTab?.id,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onTogglePinTab = onTogglePinTab,
                onOpenGroup = { expandedGroupId = it },
                onAddTabToGroup = { tabId ->
                    onTabGroupsChange(addTabToFirstGroup(tabGroups, tabId))
                },
                onRemoveTabFromGroup = { groupId, tabId ->
                    val updated = removeTabFromGroupList(tabGroups, groupId, tabId)
                    onTabGroupsChange(updated)
                    if (updated.none { it.id == groupId }) expandedGroupId = null
                },
                onUngroup = { groupId ->
                    onTabGroupsChange(tabGroups.filterNot { it.id == groupId })
                    if (expandedGroupId == groupId) expandedGroupId = null
                },
            )
        }
    }
}

private fun resolveEffectiveTabs(
    tabs: List<EditorTab>,
    activeDocId: String?,
    activeRootId: String?,
): List<EditorTab> =
    if (tabs.isEmpty() && activeDocId != null && activeRootId != null) {
        listOf(
            EditorTab(
                id = "tab-active",
                rootId = RootId(activeRootId),
                docId = DocId(activeDocId),
                title = activeDocId,
            ),
        )
    } else {
        tabs
    }

private fun resolveCurrentActiveTab(
    effectiveTabs: List<EditorTab>,
    activeTabId: String?,
    activeDocId: String?,
    activeRootId: String?,
): EditorTab? =
    effectiveTabs.firstOrNull { it.id == activeTabId }
        ?: effectiveTabs.firstOrNull {
            it.docId.value == activeDocId && it.rootId.value == activeRootId
        }
        ?: effectiveTabs.firstOrNull()

private fun addTabToFirstGroup(
    tabGroups: List<DocumentTabGroup>,
    tabId: String,
): List<DocumentTabGroup> {
    val cleaned = tabGroups.map { it.copy(tabIds = it.tabIds.filterNot { id -> id == tabId }) }
    val targetGroup = cleaned.firstOrNull()
    return if (targetGroup != null) {
        cleaned.map { g ->
            if (g.id == targetGroup.id) g.copy(tabIds = g.tabIds + tabId) else g
        }
    } else {
        val newIndex = tabGroups.size + 1
        listOf(
            DocumentTabGroup(
                id = "group-$newIndex-$tabId",
                name = "Group $newIndex",
                colorIndex = (newIndex - 1) % GroupHeaderColors.size,
                tabIds = listOf(tabId),
            ),
        )
    }
}

private fun removeTabFromGroupList(
    tabGroups: List<DocumentTabGroup>,
    groupId: String,
    tabId: String,
): List<DocumentTabGroup> =
    tabGroups
        .map { g ->
            if (g.id == groupId) g.copy(tabIds = g.tabIds.filterNot { it == tabId }) else g
        }
        .filter { it.tabIds.isNotEmpty() }

private fun createGroupForTab(
    tabGroups: List<DocumentTabGroup>,
    seedTabId: String,
): List<DocumentTabGroup> {
    val newIndex = tabGroups.size + 1
    val cleaned =
        tabGroups
            .map { it.copy(tabIds = it.tabIds.filterNot { id -> id == seedTabId }) }
            .filter { it.tabIds.isNotEmpty() }
    return cleaned +
        DocumentTabGroup(
            id = "group-$newIndex-$seedTabId",
            name = "Group $newIndex",
            colorIndex = (newIndex - 1) % GroupHeaderColors.size,
            tabIds = listOf(seedTabId),
        )
}

@Composable
private fun OverviewSheetHeader(
    expandedGroup: DocumentTabGroup?,
    totalTabCount: Int,
    onBack: () -> Unit,
    onUngroup: (String) -> Unit,
    onNewDocument: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (expandedGroup != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaOutlinedButton(onClick = onBack) {
                    LavaText("‹ Back", style = typography.labelSmall)
                }
                LavaText(
                    text = "${expandedGroup.name} (${expandedGroup.tabIds.size})",
                    style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            LavaOutlinedButton(onClick = { onUngroup(expandedGroup.id) }) {
                LavaText("Ungroup", style = typography.labelSmall)
            }
        } else {
            LavaText(
                text = "Opened Documents ($totalTabCount)",
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            LavaButton(onClick = onNewDocument) {
                LavaText("+ New Document", style = typography.labelMedium)
            }
        }
    }
}

@Composable
private fun OverviewSheetActionsRow(
    canCloseOthers: Boolean,
    onCreateGroup: () -> Unit,
    onCloseOthers: () -> Unit,
    onCloseAll: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(onClick = onCreateGroup) {
            LavaText("+ Group", style = typography.labelSmall)
        }
        if (canCloseOthers) {
            LavaOutlinedButton(onClick = onCloseOthers) {
                LavaText("Close Others", style = typography.labelSmall)
            }
        }
        LavaOutlinedButton(onClick = onCloseAll) {
            LavaText("Close All", style = typography.labelSmall)
        }
    }
}

@Composable
private fun OverviewSheetContent(
    effectiveTabs: List<EditorTab>,
    effectiveTabById: Map<String, EditorTab>,
    activeGroups: List<DocumentTabGroup>,
    ungroupedTabs: List<EditorTab>,
    expandedGroup: DocumentTabGroup?,
    currentActiveTabId: String?,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onOpenGroup: (String) -> Unit,
    onAddTabToGroup: (String) -> Unit,
    onRemoveTabFromGroup: (groupId: String, tabId: String) -> Unit,
    onUngroup: (String) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    when {
        effectiveTabs.isEmpty() -> {
            Box(
                modifier = Modifier.fillMaxWidth().padding(spacing.xl),
                contentAlignment = Alignment.Center,
            ) {
                LavaText(
                    text = "No open documents",
                    style = typography.bodyMedium,
                    color = colors.textMuted,
                )
            }
        }
        expandedGroup != null -> {
            val groupTabs = expandedGroup.tabIds.mapNotNull { effectiveTabById[it] }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(spacing.md),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            ) {
                items(groupTabs, key = { it.id }) { tab ->
                    OpenedDocumentCard(
                        tab = tab,
                        isActive = tab.id == currentActiveTabId,
                        onSelect = { onSelectTab(tab) },
                        onClose = { onCloseTab(tab) },
                        onTogglePin = { onTogglePinTab(tab) },
                        groupActionLabel = "Remove",
                        onGroupAction = { onRemoveTabFromGroup(expandedGroup.id, tab.id) },
                    )
                }
            }
        }
        else -> {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(spacing.md),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            ) {
                items(activeGroups, key = { "group:${it.id}" }) { group ->
                    val groupTabs = group.tabIds.mapNotNull { effectiveTabById[it] }
                    val containsActive = group.tabIds.contains(currentActiveTabId)
                    DocumentGroupCard(
                        group = group,
                        tabs = groupTabs,
                        containsActive = containsActive,
                        onOpenGroup = { onOpenGroup(group.id) },
                        onUngroup = { onUngroup(group.id) },
                    )
                }

                items(ungroupedTabs, key = { it.id }) { tab ->
                    OpenedDocumentCard(
                        tab = tab,
                        isActive = tab.id == currentActiveTabId,
                        onSelect = { onSelectTab(tab) },
                        onClose = { onCloseTab(tab) },
                        onTogglePin = { onTogglePinTab(tab) },
                        groupActionLabel = "Group",
                        onGroupAction = { onAddTabToGroup(tab.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DocumentGroupCard(
    group: DocumentTabGroup,
    tabs: List<EditorTab>,
    containsActive: Boolean,
    onOpenGroup: () -> Unit,
    onUngroup: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val cardShape = RoundedCornerShape(14.dp)
    val headerColor = GroupHeaderColors[group.colorIndex % GroupHeaderColors.size]
    val borderColor = if (containsActive) colors.accentPrimary else colors.borderIsland

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(cardShape)
                .background(colors.surfaceElevated, cardShape)
                .border(if (containsActive) 2.dp else 1.dp, borderColor, cardShape)
                .clickable(onClick = onOpenGroup),
    ) {
        // Colored group header bar (Firefox style)
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .background(headerColor)
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LavaText(
                text = group.name,
                style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFF1A1A1A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LavaIconButton(
                onClick = onUngroup,
                modifier = Modifier.size(24.dp),
            ) {
                CloseIcon(tint = Color(0xFF1A1A1A), size = 14.dp)
            }
        }

        // 2x2 mini-preview grid of documents in the group
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            val previewTabs = tabs.take(4)
            for (rowIndex in 0..1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    for (colIndex in 0..1) {
                        val tab = previewTabs.getOrNull(rowIndex * 2 + colIndex)
                        Box(
                            modifier =
                                Modifier.weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.surfaceContainer)
                                    .padding(spacing.xxs),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            if (tab != null) {
                                LavaText(
                                    text = tab.title,
                                    style = typography.labelSmall,
                                    color = colors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenedDocumentCard(
    tab: EditorTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
    groupActionLabel: String,
    onGroupAction: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val cardShape = RoundedCornerShape(14.dp)
    val borderColor = if (isActive) colors.accentPrimary else colors.borderIsland

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(cardShape)
                .background(colors.surfaceElevated, cardShape)
                .border(if (isActive) 2.dp else 1.dp, borderColor, cardShape)
                .clickable(onClick = onSelect)
                .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        // Top header row: icon, title, close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconTint = if (isActive) colors.textPrimary else colors.textSecondary
            when {
                tab.title.endsWith(".mdld", ignoreCase = true) ->
                    TreeMarkdownLdDocumentIcon(tint = iconTint, size = 16.dp)
                tab.title.endsWith(".md", ignoreCase = true) ->
                    TreeMarkdownDocumentIcon(tint = iconTint, size = 16.dp)
                tab.title.endsWith(".txt", ignoreCase = true) ->
                    TreeTextDocumentIcon(tint = iconTint, size = 16.dp)
                else -> TreeDocumentIcon(tint = iconTint, size = 16.dp)
            }
            Spacer(modifier = Modifier.width(spacing.xs))
            LavaText(
                text = tab.title,
                style =
                    typography.labelMedium.copy(
                        fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                        fontStyle = if (tab.isPreview) FontStyle.Italic else FontStyle.Normal,
                    ),
                color = if (isActive) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            LavaIconButton(
                onClick = onClose,
                modifier = Modifier.size(24.dp),
            ) {
                CloseIcon(tint = colors.textSecondary, size = 14.dp)
            }
        }

        // Mini document preview area
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceContainer)
                    .padding(spacing.xs),
            contentAlignment = Alignment.TopStart,
        ) {
            LavaText(
                text = if (tab.isPreview) "Preview" else tab.title,
                style = typography.bodySmall,
                color = colors.textMuted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Footer actions: Pin + Group/Remove
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaIconButton(
                onClick = onTogglePin,
                modifier = Modifier.size(28.dp),
            ) {
                PinIcon(
                    tint = if (tab.isPinned) colors.accentPrimary else colors.textMuted,
                    size = 15.dp,
                )
            }

            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(colors.surfaceContainer)
                        .clickable(onClick = onGroupAction)
                        .padding(horizontal = spacing.xs, vertical = 2.dp),
            ) {
                LavaText(
                    text = groupActionLabel,
                    style = typography.labelSmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}
