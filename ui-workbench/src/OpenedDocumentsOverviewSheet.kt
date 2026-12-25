@file:Suppress("LongMethod", "TooManyFunctions")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.contracts.DocumentStageAdapter
import io.github.ptitjes.lava.ui.contracts.EditorTab
import io.github.ptitjes.lava.ui.kit.LavaActionSheet
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetContent
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetDefaults
import io.github.ptitjes.lava.ui.kit.LavaBottomSheetGroupCard
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaIconButton
import io.github.ptitjes.lava.ui.kit.LavaModalBottomSheet
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextButton
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeFolderIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeTextDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronRightIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindowAddIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import kotlin.math.abs
import kotlinx.coroutines.launch

private val GroupHeaderColors: List<Color> =
    listOf(
        Color(0xFFF06292), // Pink
        Color(0xFF7986CB), // Indigo
        Color(0xFF4DB6AC), // Teal
        Color(0xFFFFB74D), // Amber
        Color(0xFF9575CD), // Purple
        Color(0xFF81C784), // Green
    )

private val CardContentBorderWidth = 4.dp
private val ActiveCardBorderWidth = 2.dp
private val CardHeaderHeight = 32.dp
private val CardInnerTopCornerRadius = 4.dp
private val CardInnerBottomCornerRadius =
    (LavaBottomSheetDefaults.CardCornerRadius - CardContentBorderWidth).coerceAtLeast(0.dp)
private val CardThumbnailShape =
    RoundedCornerShape(
        topStart = CardInnerTopCornerRadius,
        topEnd = CardInnerTopCornerRadius,
        bottomStart = CardInnerBottomCornerRadius,
        bottomEnd = CardInnerBottomCornerRadius,
    )
private val DocumentThumbnailHeight = 96.dp
private val GroupTileSpacing = 1.dp
private val PinButtonSize = 24.dp
private val PinButtonCornerRadius = 6.dp
private val PinIconSize = 16.dp
private val DropTargetBorderWidth = 2.dp
private const val SWIPE_DISMISS_THRESHOLD_FRACTION = 0.4f
private val MinSwipeDismissDp = 72.dp
private const val SWIPE_DISMISS_ANIM_DURATION_MS = 180
private const val DRAG_PREVIEW_SCALE = 1.04f
private const val DRAGGED_SOURCE_ALPHA = 0.3f
private const val THUMBNAIL_MAX_LINES = 10
private const val MINI_THUMBNAIL_MAX_LINES = 4

/**
 * Modal bottom sheet presenting a 2-column grid overview of all opened documents with
 * Firefox-for-Android-style document grouping, content thumbnails, long-press drag-to-group, and
 * swipe-to-close gestures.
 */
@Composable
public fun OpenedDocumentsOverviewSheet(
    tabs: List<EditorTab>,
    activeTabId: String?,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onCloseAllTabs: () -> Unit,
    onNewDocument: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activeDocId: String? = null,
    activeRootId: String? = null,
    activeDocTypeId: String? = null,
    activeDocumentTitle: String? = null,
    documentPreviews: Map<String, String> = emptyMap(),
    stageAdapters: List<DocumentStageAdapter> = emptyList(),
    onCreateDocument: (title: String, docTypeId: String) -> Unit = { _, _ -> onNewDocument() },
    tabGroups: List<DocumentTabGroup> = emptyList(),
    onTabGroupsChange: (List<DocumentTabGroup>) -> Unit = {},
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    var isNewDocSheetOpen by remember { mutableStateOf(false) }
    var pendingGroupPair by remember { mutableStateOf<Pair<EditorTab, EditorTab>?>(null) }

    val effectiveTabs =
        remember(tabs, activeDocId, activeRootId, activeDocTypeId, activeDocumentTitle) {
            resolveEffectiveTabs(
                tabs = tabs,
                activeDocId = activeDocId,
                activeRootId = activeRootId,
                activeDocTypeId = activeDocTypeId,
                activeDocumentTitle = activeDocumentTitle,
            )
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
        LavaBottomSheetContent(
            scrollable = false,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            OverviewSheetHeader(
                expandedGroup = expandedGroup,
                totalTabCount = effectiveTabs.size,
                hasTabs = effectiveTabs.isNotEmpty(),
                onBack = { expandedGroupId = null },
                onUngroup = { groupId ->
                    onTabGroupsChange(tabGroups.filterNot { it.id == groupId })
                    if (expandedGroupId == groupId) expandedGroupId = null
                },
                onCreateGroup = {
                    val seedTab = currentActiveTab ?: ungroupedTabs.firstOrNull()
                    if (seedTab != null) {
                        onTabGroupsChange(createGroupForTab(tabGroups, seedTab.id))
                    }
                },
                onCloseAll = onCloseAllTabs,
                onNewDocument = {
                    if (stageAdapters.isNotEmpty()) {
                        isNewDocSheetOpen = true
                    } else {
                        onNewDocument()
                    }
                },
            )

            OverviewSheetContent(
                effectiveTabs = effectiveTabs,
                effectiveTabById = effectiveTabById,
                activeGroups = activeGroups,
                ungroupedTabs = ungroupedTabs,
                expandedGroup = expandedGroup,
                currentActiveTabId = currentActiveTab?.id,
                documentPreviews = documentPreviews,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onCloseGroup = { group, groupTabs ->
                    onTabGroupsChange(tabGroups.filterNot { it.id == group.id })
                    if (expandedGroupId == group.id) expandedGroupId = null
                    groupTabs.forEach(onCloseTab)
                },
                onTogglePinTab = onTogglePinTab,
                onOpenGroup = { expandedGroupId = it },
                onRequestCreateGroup = { targetTab, draggedTab ->
                    pendingGroupPair = targetTab to draggedTab
                },
                onRemoveTabFromGroup = { groupId, tabId ->
                    val updated = removeTabFromGroupList(tabGroups, groupId, tabId)
                    onTabGroupsChange(updated)
                    if (updated.none { it.id == groupId }) expandedGroupId = null
                },
            )
        }
    }

    val groupPair = pendingGroupPair
    if (groupPair != null) {
        val (targetTab, draggedTab) = groupPair
        CreateGroupNameDialog(
            defaultName = "Group ${activeGroups.size + 1}",
            firstTabTitle = targetTab.title,
            secondTabTitle = draggedTab.title,
            onDismiss = { pendingGroupPair = null },
            onConfirm = { name ->
                onTabGroupsChange(
                    createGroupForTabs(
                        tabGroups = tabGroups,
                        tabIds = listOf(targetTab.id, draggedTab.id),
                        name = name,
                    ),
                )
                pendingGroupPair = null
            },
        )
    }

    if (isNewDocSheetOpen) {
        LavaActionSheet(
            expanded = true,
            onDismissRequest = { isNewDocSheetOpen = false },
            title = "New Document",
        ) {
            for (adapter in stageAdapters) {
                item(
                    onClick = {
                        isNewDocSheetOpen = false
                        onCreateDocument(adapter.defaultUntitledName, adapter.docTypeId)
                    },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                    ) {
                        adapter.RenderIcon(
                            tint = colors.accentPrimary,
                            modifier = Modifier.size(LavaBottomSheetDefaults.IconSize),
                        )
                        LavaText(text = adapter.displayName)
                    }
                }
            }
        }
    }
}

private fun resolveEffectiveTabs(
    tabs: List<EditorTab>,
    activeDocId: String?,
    activeRootId: String?,
    activeDocTypeId: String?,
    activeDocumentTitle: String?,
): List<EditorTab> =
    if (tabs.isEmpty() && activeDocId != null && activeRootId != null) {
        listOf(
            EditorTab(
                id = "tab-active",
                rootId = RootId(activeRootId),
                docId = DocId(activeDocId),
                title = activeDocumentTitle?.ifBlank { activeDocId } ?: activeDocId,
                docTypeId = activeDocTypeId,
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
    return createGroupForTabs(
        tabGroups = tabGroups,
        tabIds = listOf(seedTabId),
        name = "Group $newIndex",
    )
}

private fun createGroupForTabs(
    tabGroups: List<DocumentTabGroup>,
    tabIds: List<String>,
    name: String,
): List<DocumentTabGroup> {
    val distinctIds = tabIds.distinct()
    if (distinctIds.isEmpty()) return tabGroups
    val idSet = distinctIds.toSet()
    val cleaned =
        tabGroups
            .map { it.copy(tabIds = it.tabIds.filterNot { id -> id in idSet }) }
            .filter { it.tabIds.isNotEmpty() }
    val existingIds = cleaned.map { it.id }.toSet()
    var suffix = cleaned.size + 1
    while ("group-$suffix-${distinctIds.first()}" in existingIds) {
        suffix++
    }
    return cleaned +
        DocumentTabGroup(
            id = "group-$suffix-${distinctIds.first()}",
            name = name,
            colorIndex = (suffix - 1) % GroupHeaderColors.size,
            tabIds = distinctIds,
        )
}

@Composable
private fun CreateGroupNameDialog(
    defaultName: String,
    firstTabTitle: String,
    secondTabTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val spacing = LavaTheme.spacing
    val nameState = rememberTextFieldState(initialText = defaultName)
    val trimmedName = nameState.text.toString().trim()

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Create Group",
        subtitle = "Group \"$firstTabTitle\" and \"$secondTabTitle\"",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
            LavaTextField(
                state = nameState,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { LavaText(text = "Group name") },
                singleLine = true,
                onKeyboardAction = {
                    val value = nameState.text.toString().trim()
                    if (value.isNotEmpty()) {
                        onConfirm(value)
                    }
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaTextButton(onClick = onDismiss) {
                    LavaText(text = "Cancel")
                }
                LavaButton(
                    onClick = { onConfirm(trimmedName) },
                    enabled = trimmedName.isNotEmpty(),
                ) {
                    LavaText(text = "Create")
                }
            }
        }
    }
}

@Composable
private fun OverviewSheetHeader(
    expandedGroup: DocumentTabGroup?,
    totalTabCount: Int,
    hasTabs: Boolean,
    onBack: () -> Unit,
    onUngroup: (String) -> Unit,
    onCreateGroup: () -> Unit,
    onCloseAll: () -> Unit,
    onNewDocument: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier.fillMaxWidth().padding(start = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (expandedGroup != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaIconButton(
                    onClick = onBack,
                    modifier = Modifier.size(36.dp).semantics { contentDescription = "Back" },
                ) {
                    ChevronRightIcon(
                        tint = colors.textSecondary,
                        size = 18.dp,
                        modifier = Modifier.rotate(180f),
                    )
                }
                LavaText(
                    text = "${expandedGroup.name} (${expandedGroup.tabIds.size})",
                    style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textSecondary,
                )
            }
            LavaIconButton(
                onClick = { onUngroup(expandedGroup.id) },
                modifier =
                    Modifier.size(36.dp).semantics {
                        contentDescription = "Ungroup ${expandedGroup.name}"
                    },
            ) {
                CloseIcon(tint = colors.textSecondary, size = 18.dp)
            }
        } else {
            LavaText(
                text = "Opened Documents ($totalTabCount)",
                style = typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textSecondary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaIconButton(
                    onClick = onCreateGroup,
                    enabled = hasTabs,
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "New Group" },
                ) {
                    TreeFolderIcon(
                        tint = if (hasTabs) colors.textSecondary else colors.textMuted,
                        size = 20.dp,
                    )
                }
                LavaIconButton(
                    onClick = onCloseAll,
                    enabled = hasTabs,
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "Close All" },
                ) {
                    TrashIcon(
                        tint = if (hasTabs) colors.textSecondary else colors.textMuted,
                        size = 20.dp,
                    )
                }
                LavaIconButton(
                    onClick = onNewDocument,
                    modifier =
                        Modifier.size(40.dp).semantics { contentDescription = "New Document" },
                ) {
                    ToolWindowAddIcon(
                        tint = colors.textSecondary,
                        size = 22.dp,
                    )
                }
            }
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
    documentPreviews: Map<String, String>,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onCloseGroup: (DocumentTabGroup, List<EditorTab>) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onOpenGroup: (String) -> Unit,
    onRequestCreateGroup: (targetTab: EditorTab, draggedTab: EditorTab) -> Unit,
    onRemoveTabFromGroup: (groupId: String, tabId: String) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    when {
        effectiveTabs.isEmpty() -> {
            LavaBottomSheetGroupCard {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(spacing.xxl),
                    contentAlignment = Alignment.Center,
                ) {
                    LavaText(
                        text = "No open documents",
                        style = typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        }
        expandedGroup != null -> {
            val groupTabs = expandedGroup.tabIds.mapNotNull { effectiveTabById[it] }
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
            ) {
                items(groupTabs, key = { it.id }) { tab ->
                    SwipeToDismissCard(
                        key = tab.id,
                        enabled = true,
                        onDismiss = { onCloseTab(tab) },
                    ) {
                        OpenedDocumentCard(
                            tab = tab,
                            previewText = documentPreviews[tab.docId.value],
                            isActive = tab.id == currentActiveTabId,
                            onSelect = { onSelectTab(tab) },
                            onTogglePin = { onTogglePinTab(tab) },
                            onRemoveFromGroup = { onRemoveTabFromGroup(expandedGroup.id, tab.id) },
                        )
                    }
                }
            }
        }
        else -> {
            MainOverviewGrid(
                effectiveTabById = effectiveTabById,
                activeGroups = activeGroups,
                ungroupedTabs = ungroupedTabs,
                currentActiveTabId = currentActiveTabId,
                documentPreviews = documentPreviews,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onCloseGroup = onCloseGroup,
                onTogglePinTab = onTogglePinTab,
                onOpenGroup = onOpenGroup,
                onRequestCreateGroup = onRequestCreateGroup,
            )
        }
    }
}

@Composable
private fun MainOverviewGrid(
    effectiveTabById: Map<String, EditorTab>,
    activeGroups: List<DocumentTabGroup>,
    ungroupedTabs: List<EditorTab>,
    currentActiveTabId: String?,
    documentPreviews: Map<String, String>,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onCloseGroup: (DocumentTabGroup, List<EditorTab>) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onOpenGroup: (String) -> Unit,
    onRequestCreateGroup: (targetTab: EditorTab, draggedTab: EditorTab) -> Unit,
) {
    val spacing = LavaTheme.spacing
    var containerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val cardBounds = remember { mutableStateMapOf<String, Rect>() }
    val cardSizes = remember { mutableStateMapOf<String, IntSize>() }
    var draggedTab by remember { mutableStateOf<EditorTab?>(null) }
    var dragPointerInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
    var hoveredTargetTabId by remember { mutableStateOf<String?>(null) }

    val latestUngroupedTabs by rememberUpdatedState(ungroupedTabs)
    val latestOnRequestCreateGroup by rememberUpdatedState(onRequestCreateGroup)
    val isDraggingAny = draggedTab != null

    Box(
        modifier =
            Modifier.fillMaxWidth().onGloballyPositioned { coords ->
                containerCoordinates = coords
            },
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(0.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        ) {
            items(activeGroups, key = { "group:${it.id}" }) { group ->
                val groupTabs = group.tabIds.mapNotNull { effectiveTabById[it] }
                val containsActive = group.tabIds.contains(currentActiveTabId)
                SwipeToDismissCard(
                    key = "group:${group.id}",
                    enabled = !isDraggingAny,
                    onDismiss = { onCloseGroup(group, groupTabs) },
                ) {
                    DocumentGroupCard(
                        group = group,
                        tabs = groupTabs,
                        documentPreviews = documentPreviews,
                        containsActive = containsActive,
                        onOpenGroup = { onOpenGroup(group.id) },
                    )
                }
            }

            items(ungroupedTabs, key = { it.id }) { tab ->
                DraggableDocumentGridItem(
                    tab = tab,
                    previewText = documentPreviews[tab.docId.value],
                    isActive = tab.id == currentActiveTabId,
                    isDraggedSource = draggedTab?.id == tab.id,
                    isDropTarget = hoveredTargetTabId == tab.id,
                    isDraggingAny = isDraggingAny,
                    cardBounds = cardBounds,
                    cardSizes = cardSizes,
                    onSelect = { onSelectTab(tab) },
                    onClose = { onCloseTab(tab) },
                    onTogglePin = { onTogglePinTab(tab) },
                    onDragStart = { startOffset, rootPos ->
                        draggedTab = tab
                        dragGrabOffset = startOffset
                        dragPointerInRoot = rootPos
                        hoveredTargetTabId = null
                    },
                    onDragMove = { rootPos ->
                        dragPointerInRoot = rootPos
                        hoveredTargetTabId =
                            cardBounds.entries
                                .firstOrNull { (id, rect) ->
                                    id != tab.id && rect.contains(rootPos)
                                }
                                ?.key
                    },
                    onDragEnd = {
                        val source = draggedTab
                        val targetId = hoveredTargetTabId
                        val target = targetId?.let { id ->
                            latestUngroupedTabs.firstOrNull { it.id == id }
                        }
                        draggedTab = null
                        hoveredTargetTabId = null
                        if (source != null && target != null && target.id != source.id) {
                            latestOnRequestCreateGroup(target, source)
                        }
                    },
                    onDragCancel = {
                        draggedTab = null
                        hoveredTargetTabId = null
                    },
                )
            }
        }

        val activeDragTab = draggedTab
        val rootContainerCoords = containerCoordinates
        if (
            activeDragTab != null && rootContainerCoords != null && rootContainerCoords.isAttached
        ) {
            DragOverlayCard(
                tab = activeDragTab,
                previewText = documentPreviews[activeDragTab.docId.value],
                containerCoordinates = rootContainerCoords,
                dragPointerInRoot = dragPointerInRoot,
                dragGrabOffset = dragGrabOffset,
                cardSize = cardSizes[activeDragTab.id],
            )
        }
    }
}

@Composable
private fun DraggableDocumentGridItem(
    tab: EditorTab,
    previewText: String?,
    isActive: Boolean,
    isDraggedSource: Boolean,
    isDropTarget: Boolean,
    isDraggingAny: Boolean,
    cardBounds: MutableMap<String, Rect>,
    cardSizes: MutableMap<String, IntSize>,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    onTogglePin: () -> Unit,
    onDragStart: (startOffset: Offset, rootPos: Offset) -> Unit,
    onDragMove: (rootPos: Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    DisposableEffect(tab.id) {
        onDispose {
            cardBounds.remove(tab.id)
            cardSizes.remove(tab.id)
        }
    }
    var itemCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragMove by rememberUpdatedState(onDragMove)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestOnDragCancel by rememberUpdatedState(onDragCancel)

    SwipeToDismissCard(
        key = tab.id,
        enabled = !isDraggingAny,
        onDismiss = onClose,
    ) {
        OpenedDocumentCard(
            tab = tab,
            previewText = previewText,
            isActive = isActive,
            isDropTarget = isDropTarget,
            onSelect = onSelect,
            onTogglePin = onTogglePin,
            modifier =
                Modifier.onGloballyPositioned { coords ->
                        itemCoordinates = coords
                        if (coords.isAttached) {
                            cardBounds[tab.id] = coords.boundsInRoot()
                            cardSizes[tab.id] = coords.size
                        }
                    }
                    .graphicsLayer { alpha = if (isDraggedSource) DRAGGED_SOURCE_ALPHA else 1f }
                    .pointerInput(tab.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startOffset ->
                                val coords = itemCoordinates
                                val rootPos =
                                    if (coords != null && coords.isAttached) {
                                        coords.localToRoot(startOffset)
                                    } else {
                                        startOffset
                                    }
                                latestOnDragStart(startOffset, rootPos)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val coords = itemCoordinates
                                if (coords != null && coords.isAttached) {
                                    latestOnDragMove(coords.localToRoot(change.position))
                                }
                            },
                            onDragEnd = { latestOnDragEnd() },
                            onDragCancel = { latestOnDragCancel() },
                        )
                    },
        )
    }
}

@Composable
private fun DragOverlayCard(
    tab: EditorTab,
    previewText: String?,
    containerCoordinates: LayoutCoordinates,
    dragPointerInRoot: Offset,
    dragGrabOffset: Offset,
    cardSize: IntSize?,
) {
    val density = LocalDensity.current
    val containerOrigin = containerCoordinates.localToRoot(Offset.Zero)
    val overlayOffset = dragPointerInRoot - containerOrigin - dragGrabOffset
    val sizeModifier =
        if (cardSize != null && cardSize.width > 0) {
            with(density) { Modifier.width(cardSize.width.toDp()) }
        } else {
            Modifier.fillMaxWidth(0.48f)
        }

    Box(
        modifier =
            sizeModifier.graphicsLayer {
                translationX = overlayOffset.x
                translationY = overlayOffset.y
                scaleX = DRAG_PREVIEW_SCALE
                scaleY = DRAG_PREVIEW_SCALE
                alpha = 0.94f
            },
    ) {
        OpenedDocumentCard(
            tab = tab,
            previewText = previewText,
            isActive = true,
            onSelect = {},
            onTogglePin = {},
        )
    }
}

@Composable
private fun SwipeToDismissCard(
    key: Any,
    enabled: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val cardShape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
    val offsetX = remember(key) { Animatable(0f) }
    var cardWidthPx by remember(key) { mutableFloatStateOf(0f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val fallbackWidthPx = with(density) { 160.dp.toPx() }
    val minDismissPx = with(density) { MinSwipeDismissDp.toPx() }

    Box(
        modifier =
            modifier.fillMaxWidth().onSizeChanged { size ->
                cardWidthPx = size.width.toFloat()
            },
    ) {
        val currentOffset = offsetX.value
        if (currentOffset != 0f) {
            val widthForRatio = if (cardWidthPx > 0f) cardWidthPx else fallbackWidthPx
            val progress =
                (abs(currentOffset) / (widthForRatio * SWIPE_DISMISS_THRESHOLD_FRACTION)).coerceIn(
                    0f,
                    1f,
                )
            val iconAlignment =
                if (currentOffset < 0f) Alignment.CenterEnd else Alignment.CenterStart

            Box(
                modifier =
                    Modifier.matchParentSize()
                        .clip(cardShape)
                        .background(colors.error.copy(alpha = 0.14f + 0.18f * progress), cardShape)
                        .padding(horizontal = spacing.lg),
                contentAlignment = iconAlignment,
            ) {
                TrashIcon(
                    tint = colors.error.copy(alpha = 0.5f + 0.5f * progress),
                    size = 18.dp,
                )
            }
        }

        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .graphicsLayer {
                        translationX = offsetX.value
                        val widthForAlpha = if (cardWidthPx > 0f) cardWidthPx else fallbackWidthPx
                        alpha =
                            (1f - (abs(offsetX.value) / (widthForAlpha * 1.4f))).coerceIn(0.35f, 1f)
                    }
                    .pointerInput(key, enabled) {
                        if (!enabled) return@pointerInput
                        var dragTotal = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragTotal = offsetX.value
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                dragTotal += dragAmount
                                val target = dragTotal
                                scope.launch {
                                    offsetX.snapTo(target)
                                }
                            },
                            onDragEnd = {
                                val effectiveWidth =
                                    if (cardWidthPx > 0f) cardWidthPx else fallbackWidthPx
                                val threshold =
                                    (effectiveWidth * SWIPE_DISMISS_THRESHOLD_FRACTION)
                                        .coerceAtLeast(minDismissPx)
                                if (abs(dragTotal) >= threshold) {
                                    val direction = if (dragTotal < 0f) -1f else 1f
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue =
                                                direction * (effectiveWidth + minDismissPx),
                                            animationSpec =
                                                tween(
                                                    durationMillis = SWIPE_DISMISS_ANIM_DURATION_MS,
                                                ),
                                        )
                                        latestOnDismiss()
                                        offsetX.snapTo(0f)
                                    }
                                } else {
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec =
                                                tween(
                                                    durationMillis = SWIPE_DISMISS_ANIM_DURATION_MS,
                                                ),
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    offsetX.animateTo(
                                        targetValue = 0f,
                                        animationSpec =
                                            tween(
                                                durationMillis = SWIPE_DISMISS_ANIM_DURATION_MS,
                                            ),
                                    )
                                }
                            },
                        )
                    },
        ) {
            content()
        }
    }
}

@Composable
private fun DocumentGroupCard(
    group: DocumentTabGroup,
    tabs: List<EditorTab>,
    documentPreviews: Map<String, String>,
    containsActive: Boolean,
    onOpenGroup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val cardShape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
    val headerColor = GroupHeaderColors[group.colorIndex % GroupHeaderColors.size]
    val borderModifier =
        if (containsActive) {
            Modifier.border(ActiveCardBorderWidth, colors.accentPrimary, cardShape)
        } else {
            Modifier
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(LavaBottomSheetDefaults.cardColor, cardShape)
                .then(borderModifier)
                .clickable(onClick = onOpenGroup),
    ) {
        // Colored group header bar (Firefox style)
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .height(CardHeaderHeight)
                    .background(headerColor)
                    .padding(horizontal = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaText(
                text = group.name,
                style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFF1A1A1A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // 2x2 mini-preview grid of documents in the group with 4dp outer left/bottom/right borders
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        start = CardContentBorderWidth,
                        end = CardContentBorderWidth,
                        bottom = CardContentBorderWidth,
                    )
                    .height(DocumentThumbnailHeight)
                    .clip(CardThumbnailShape),
            verticalArrangement = Arrangement.spacedBy(GroupTileSpacing),
        ) {
            val previewTabs = tabs.take(4)
            for (rowIndex in 0..1) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(GroupTileSpacing),
                ) {
                    for (colIndex in 0..1) {
                        val tab = previewTabs.getOrNull(rowIndex * 2 + colIndex)
                        Box(
                            modifier =
                                Modifier.weight(1f)
                                    .fillMaxHeight()
                                    .background(colors.surfaceContainer),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            if (tab != null) {
                                Column(
                                    modifier =
                                        Modifier.fillMaxSize()
                                            .padding(
                                                start = spacing.xs,
                                                top = spacing.xs,
                                                end = spacing.xs,
                                            ),
                                    verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                                ) {
                                    LavaText(
                                        text = tab.title,
                                        style =
                                            typography.labelSmall.copy(
                                                fontSize = typography.labelSmall.fontSize * 0.68f,
                                                lineHeight = typography.labelSmall.fontSize * 0.8f,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    DocumentContentThumbnail(
                                        previewText = documentPreviews[tab.docId.value],
                                        isPreview = tab.isPreview,
                                        compact = true,
                                        modifier = Modifier.fillMaxWidth().weight(1f),
                                    )
                                }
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
    previewText: String?,
    isActive: Boolean,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier,
    isDropTarget: Boolean = false,
    onRemoveFromGroup: (() -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val cardShape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
    val borderModifier =
        when {
            isDropTarget -> Modifier.border(DropTargetBorderWidth, colors.accentPrimary, cardShape)
            isActive -> Modifier.border(ActiveCardBorderWidth, colors.accentPrimary, cardShape)
            else -> Modifier
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(LavaBottomSheetDefaults.cardColor, cardShape)
                .then(borderModifier)
                .clickable(onClick = onSelect),
    ) {
        // Header row: document type icon, title, pin button (in place of close button)
        Row(
            modifier =
                Modifier.fillMaxWidth().height(CardHeaderHeight).padding(horizontal = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val iconTint = if (isActive) colors.textPrimary else colors.textSecondary
            OpenedDocumentTypeIcon(docTypeId = tab.docTypeId, tint = iconTint)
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
            Spacer(modifier = Modifier.width(spacing.xxs))
            Box(
                modifier =
                    Modifier.size(PinButtonSize)
                        .clip(RoundedCornerShape(PinButtonCornerRadius))
                        .background(
                            if (tab.isPinned) colors.accentPrimary.copy(alpha = 0.14f)
                            else Color.Transparent,
                        )
                        .clickable(role = Role.Button, onClick = onTogglePin)
                        .semantics {
                            contentDescription =
                                if (tab.isPinned) "Unpin ${tab.title}" else "Pin ${tab.title}"
                        },
                contentAlignment = Alignment.Center,
            ) {
                PinIcon(
                    tint = if (tab.isPinned) colors.accentPrimary else colors.textMuted,
                    size = PinIconSize,
                )
            }
        }

        // Content thumbnail area with 4dp left, bottom, right border frame
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        start = CardContentBorderWidth,
                        end = CardContentBorderWidth,
                        bottom = CardContentBorderWidth,
                    )
                    .height(DocumentThumbnailHeight)
                    .clip(CardThumbnailShape)
                    .background(colors.surfaceContainer),
            contentAlignment = Alignment.TopStart,
        ) {
            DocumentContentThumbnail(
                previewText = previewText,
                isPreview = tab.isPreview,
                compact = false,
                modifier =
                    Modifier.fillMaxSize()
                        .padding(start = spacing.sm, top = spacing.sm, end = spacing.sm),
            )

            if (isDropTarget) {
                Box(
                    modifier =
                        Modifier.matchParentSize()
                            .background(colors.accentPrimary.copy(alpha = 0.14f)),
                )
            }

            if (onRemoveFromGroup != null) {
                Box(
                    modifier =
                        Modifier.align(Alignment.BottomEnd)
                            .padding(spacing.xs)
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surfaceElevated.copy(alpha = 0.92f))
                            .border(1.dp, colors.borderSubtle, RoundedCornerShape(6.dp))
                            .clickable(onClick = onRemoveFromGroup)
                            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
                ) {
                    LavaText(
                        text = "Remove",
                        style = typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

private sealed interface ThumbnailLine {
    data class Heading(val level: Int, val text: String) : ThumbnailLine

    data class Bullet(val text: String) : ThumbnailLine

    data class Quote(val text: String) : ThumbnailLine

    data class Code(val text: String) : ThumbnailLine

    data class Body(val text: String) : ThumbnailLine

    data object Blank : ThumbnailLine
}

private fun parseThumbnailLines(
    previewText: String,
    maxLines: Int,
): List<ThumbnailLine> {
    val lines = mutableListOf<ThumbnailLine>()
    var inCodeFence = false
    for (rawLine in previewText.lineSequence()) {
        if (lines.size >= maxLines) break
        val trimmed = rawLine.trim()
        if (trimmed.startsWith("```")) {
            inCodeFence = !inCodeFence
            continue
        }
        if (trimmed.isEmpty()) {
            if (lines.isNotEmpty() && lines.last() != ThumbnailLine.Blank) {
                lines.add(ThumbnailLine.Blank)
            }
            continue
        }
        lines.add(
            classifyThumbnailLine(rawLine = rawLine, trimmed = trimmed, inCodeFence = inCodeFence),
        )
    }
    while (lines.lastOrNull() == ThumbnailLine.Blank) {
        lines.removeAt(lines.lastIndex)
    }
    return lines
}

private fun classifyThumbnailLine(
    rawLine: String,
    trimmed: String,
    inCodeFence: Boolean,
): ThumbnailLine =
    when {
        inCodeFence -> ThumbnailLine.Code(rawLine.trimEnd())
        trimmed.startsWith("### ") -> ThumbnailLine.Heading(3, trimmed.removePrefix("### "))
        trimmed.startsWith("## ") -> ThumbnailLine.Heading(2, trimmed.removePrefix("## "))
        trimmed.startsWith("# ") -> ThumbnailLine.Heading(1, trimmed.removePrefix("# "))
        trimmed.startsWith("> ") -> ThumbnailLine.Quote(trimmed.removePrefix("> "))
        trimmed.startsWith("- [x] ", ignoreCase = true) || trimmed.startsWith("- [ ] ") ->
            ThumbnailLine.Bullet(trimmed.substring(6))
        trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") ->
            ThumbnailLine.Bullet(trimmed.substring(2))
        else -> ThumbnailLine.Body(trimmed)
    }

@Composable
private fun DocumentContentThumbnail(
    previewText: String?,
    isPreview: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    val lines =
        remember(previewText, compact) {
            if (previewText.isNullOrBlank()) {
                emptyList()
            } else {
                parseThumbnailLines(
                    previewText = previewText,
                    maxLines = if (compact) MINI_THUMBNAIL_MAX_LINES else THUMBNAIL_MAX_LINES,
                )
            }
        }

    if (lines.isEmpty()) {
        if (isPreview && !compact) {
            LavaText(
                text = "Preview",
                style = typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = modifier,
            )
        } else {
            ThumbnailSkeletonLines(compact = compact, modifier = modifier)
        }
        return
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 2.dp),
    ) {
        for (line in lines) {
            ThumbnailLineItem(line = line, compact = compact)
        }
    }
}

@Composable
private fun ThumbnailLineItem(
    line: ThumbnailLine,
    compact: Boolean,
) {
    val scale = if (compact) 0.50f else 0.68f
    when (line) {
        ThumbnailLine.Blank -> Spacer(modifier = Modifier.height(if (compact) 2.dp else 4.dp))
        is ThumbnailLine.Heading -> ThumbnailHeadingLine(line = line, scale = scale)
        is ThumbnailLine.Bullet ->
            ThumbnailBulletLine(text = line.text, compact = compact, scale = scale)
        is ThumbnailLine.Quote ->
            ThumbnailQuoteLine(text = line.text, compact = compact, scale = scale)
        is ThumbnailLine.Code ->
            ThumbnailCodeLine(text = line.text, compact = compact, scale = scale)
        is ThumbnailLine.Body -> ThumbnailBodyLine(text = line.text, scale = scale)
    }
}

@Composable
private fun ThumbnailHeadingLine(line: ThumbnailLine.Heading, scale: Float) {
    val typography = LavaTheme.typography
    val headingFactor = if (line.level == 1) 1.25f else 1.1f
    val fontSize = typography.labelSmall.fontSize * scale * headingFactor
    LavaText(
        text = line.text,
        style =
            typography.labelSmall.copy(
                fontSize = fontSize,
                lineHeight = fontSize * 1.25f,
                fontWeight = FontWeight.Bold,
            ),
        color = LavaTheme.colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ThumbnailBulletLine(text: String, compact: Boolean, scale: Float) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale
    Row(
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier.size(if (compact) 2.dp else 3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(colors.textMuted),
        )
        LavaText(
            text = text,
            style = typography.labelSmall.copy(fontSize = fontSize, lineHeight = fontSize * 1.25f),
            color = colors.textPrimary.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThumbnailQuoteLine(text: String, compact: Boolean, scale: Float) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
                Modifier.width(if (compact) 1.dp else 2.dp)
                    .height(if (compact) 6.dp else 8.dp)
                    .background(colors.accentPrimary.copy(alpha = 0.6f)),
        )
        Spacer(modifier = Modifier.width(LavaTheme.spacing.xxs))
        LavaText(
            text = text,
            style =
                typography.labelSmall.copy(
                    fontSize = fontSize,
                    lineHeight = fontSize * 1.25f,
                    fontStyle = FontStyle.Italic,
                ),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThumbnailCodeLine(text: String, compact: Boolean, scale: Float) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale * 0.92f
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(2.dp))
                .background(colors.surfaceElevated)
                .padding(horizontal = if (compact) 2.dp else 3.dp),
    ) {
        LavaText(
            text = text,
            style = typography.codeMono.copy(fontSize = fontSize, lineHeight = fontSize * 1.3f),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThumbnailBodyLine(text: String, scale: Float) {
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale
    LavaText(
        text = text,
        style = typography.labelSmall.copy(fontSize = fontSize, lineHeight = fontSize * 1.25f),
        color = LavaTheme.colors.textPrimary.copy(alpha = 0.78f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ThumbnailSkeletonLines(
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val barColor = LavaTheme.colors.borderSubtle.copy(alpha = 0.75f)
    val barHeight = if (compact) 3.dp else 5.dp
    val fractions = if (compact) listOf(0.8f, 0.55f) else listOf(0.55f, 0.92f, 0.84f, 0.70f)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 5.dp),
    ) {
        for (fraction in fractions) {
            Box(
                modifier =
                    Modifier.fillMaxWidth(fraction)
                        .height(barHeight)
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor),
            )
        }
    }
}

@Composable
private fun OpenedDocumentTypeIcon(
    docTypeId: String?,
    tint: Color,
) {
    when (docTypeId) {
        io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN_LD ->
            TreeMarkdownLdDocumentIcon(tint = tint, size = 16.dp)
        io.github.ptitjes.lava.core.document.DocTypeIds.MARKDOWN ->
            TreeMarkdownDocumentIcon(tint = tint, size = 16.dp)
        io.github.ptitjes.lava.core.document.DocTypeIds.TEXT ->
            TreeTextDocumentIcon(tint = tint, size = 16.dp)
        else -> TreeDocumentIcon(tint = tint, size = 16.dp)
    }
}
