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

/** A named, color-coded group of opened documents (inspired by Firefox for Android tab groups). */
public data class DocumentTabGroup(
    val id: String,
    val name: String,
    val colorIndex: Int = 0,
    val tabIds: List<String> = emptyList(),
)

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
            effectiveTabs.firstOrNull { it.id == activeTabId }
                ?: effectiveTabs.firstOrNull {
                    it.docId.value == activeDocId && it.rootId.value == activeRootId
                }
                ?: effectiveTabs.firstOrNull()
        }

    val expandedGroup = activeGroups.firstOrNull { it.id == expandedGroupId }

    fun addTabToGroup(tabId: String) {
        val cleaned = tabGroups.map { it.copy(tabIds = it.tabIds.filterNot { id -> id == tabId }) }
        val targetGroup = cleaned.firstOrNull()
        if (targetGroup != null) {
            onTabGroupsChange(
                cleaned.map { g ->
                    if (g.id == targetGroup.id) g.copy(tabIds = g.tabIds + tabId) else g
                },
            )
        } else {
            val newIndex = tabGroups.size + 1
            onTabGroupsChange(
                listOf(
                    DocumentTabGroup(
                        id = "group-$newIndex-${tabId}",
                        name = "Group $newIndex",
                        colorIndex = (newIndex - 1) % GroupHeaderColors.size,
                        tabIds = listOf(tabId),
                    ),
                ),
            )
        }
    }

    fun removeTabFromGroup(groupId: String, tabId: String) {
        val updated =
            tabGroups
                .map { g ->
                    if (g.id == groupId) g.copy(tabIds = g.tabIds.filterNot { it == tabId }) else g
                }
                .filter { it.tabIds.isNotEmpty() }
        onTabGroupsChange(updated)
        if (updated.none { it.id == groupId }) {
            expandedGroupId = null
        }
    }

    fun ungroup(groupId: String) {
        onTabGroupsChange(tabGroups.filterNot { it.id == groupId })
        if (expandedGroupId == groupId) {
            expandedGroupId = null
        }
    }

    fun createNewGroupFromActiveTab() {
        val seedTab = currentActiveTab ?: ungroupedTabs.firstOrNull() ?: return
        val newIndex = tabGroups.size + 1
        val cleaned =
            tabGroups
                .map { it.copy(tabIds = it.tabIds.filterNot { id -> id == seedTab.id }) }
                .filter { it.tabIds.isNotEmpty() }
        onTabGroupsChange(
            cleaned +
                DocumentTabGroup(
                    id = "group-$newIndex-${seedTab.id}",
                    name = "Group $newIndex",
                    colorIndex = (newIndex - 1) % GroupHeaderColors.size,
                    tabIds = listOf(seedTab.id),
                ),
        )
    }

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
            // Header with Title and Global Actions
            Row(
                modifier =
                    Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (expandedGroup != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    ) {
                        LavaOutlinedButton(onClick = { expandedGroupId = null }) {
                            LavaText("‹ Back", style = typography.labelSmall)
                        }
                        LavaText(
                            text = "${expandedGroup.name} (${expandedGroup.tabIds.size})",
                            style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                    }
                    LavaOutlinedButton(onClick = { ungroup(expandedGroup.id) }) {
                        LavaText("Ungroup", style = typography.labelSmall)
                    }
                } else {
                    LavaText(
                        text = "Opened Documents (${effectiveTabs.size})",
                        style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                    )

                    LavaButton(
                        onClick = onNewDocument,
                    ) {
                        LavaText("+ New Document", style = typography.labelMedium)
                    }
                }
            }

            // Secondary Action Row (New Group / Close Others / Close All)
            if (expandedGroup == null && effectiveTabs.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = spacing.md, vertical = spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LavaOutlinedButton(
                        onClick = { createNewGroupFromActiveTab() },
                    ) {
                        LavaText("+ Group", style = typography.labelSmall)
                    }

                    if (currentActiveTab != null && effectiveTabs.size > 1) {
                        LavaOutlinedButton(
                            onClick = { onCloseOtherTabs(currentActiveTab.id) },
                        ) {
                            LavaText("Close Others", style = typography.labelSmall)
                        }
                    }

                    LavaOutlinedButton(
                        onClick = onCloseAllTabs,
                    ) {
                        LavaText("Close All", style = typography.labelSmall)
                    }
                }
            }

            LavaHorizontalDivider(
                color = colors.borderSubtle,
                modifier = Modifier.padding(vertical = spacing.xs),
            )

            // 2-column grid of documents and groups (Firefox for Android style)
            if (effectiveTabs.isEmpty()) {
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
            } else if (expandedGroup != null) {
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
                            isActive = tab.id == currentActiveTab?.id,
                            onSelect = { onSelectTab(tab) },
                            onClose = { onCloseTab(tab) },
                            onTogglePin = { onTogglePinTab(tab) },
                            groupActionLabel = "Remove",
                            onGroupAction = { removeTabFromGroup(expandedGroup.id, tab.id) },
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                ) {
                    items(activeGroups, key = { "group:${it.id}" }) { group ->
                        val groupTabs = group.tabIds.mapNotNull { effectiveTabById[it] }
                        val containsActive = group.tabIds.contains(currentActiveTab?.id)
                        DocumentGroupCard(
                            group = group,
                            tabs = groupTabs,
                            containsActive = containsActive,
                            onOpenGroup = { expandedGroupId = group.id },
                            onUngroup = { ungroup(group.id) },
                        )
                    }

                    items(ungroupedTabs, key = { it.id }) { tab ->
                        OpenedDocumentCard(
                            tab = tab,
                            isActive = tab.id == currentActiveTab?.id,
                            onSelect = { onSelectTab(tab) },
                            onClose = { onCloseTab(tab) },
                            onTogglePin = { onTogglePinTab(tab) },
                            groupActionLabel = "Group",
                            onGroupAction = { addTabToGroup(tab.id) },
                        )
                    }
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
