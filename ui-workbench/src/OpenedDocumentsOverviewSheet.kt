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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.text.md.BlockWrapperProjection
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperProjection
import io.github.ptitjes.lava.core.text.md.WrapperStepProjection
import io.github.ptitjes.lava.core.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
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
import io.github.ptitjes.lava.ui.theme.LavaColors
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.theme.LavaTypography
import kotlin.math.abs
import kotlin.math.roundToInt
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
private val GroupTileSpacing = 1.dp
private val PinButtonSize = 24.dp
private val PinButtonCornerRadius = 6.dp
private val PinIconSize = 16.dp
private val DropTargetBorderWidth = 2.dp
private val InsertionBarWidth = 2.dp
private const val EDGE_DROP_FRACTION = 0.2f
private const val SWIPE_DISMISS_THRESHOLD_FRACTION = 0.4f
private val MinSwipeDismissDp = 72.dp
private const val SWIPE_DISMISS_ANIM_DURATION_MS = 180
private const val DRAG_PREVIEW_SCALE = 1.04f
private const val DRAGGED_SOURCE_ALPHA = 0.3f
private const val THUMBNAIL_ASPECT_RATIO = 1f

private sealed interface OverviewGridItem {
    val key: String

    data class Group(
        val group: DocumentTabGroup,
        val tabs: List<EditorTab>,
    ) : OverviewGridItem {
        override val key: String = groupGridKey(group.id)
    }

    data class Document(val tab: EditorTab) : OverviewGridItem {
        override val key: String = tabGridKey(tab.id)
    }
}

private enum class InsertionSide {
    LEFT,
    RIGHT,
}

private sealed interface OverviewDropTarget {
    data class OnDocument(val targetKey: String, val targetTab: EditorTab) : OverviewDropTarget

    data class OnGroup(val targetKey: String, val targetGroup: DocumentTabGroup) :
        OverviewDropTarget

    data class Between(
        val anchorKey: String,
        val side: InsertionSide,
        val insertIndex: Int,
        val barRectInRoot: Rect,
    ) : OverviewDropTarget
}

private fun groupGridKey(groupId: String): String = "group:$groupId"

private fun tabGridKey(tabId: String): String = "tab:$tabId"

/**
 * Modal bottom sheet presenting a 2-column grid overview of all opened documents with
 * Firefox-for-Android-style document grouping, content thumbnails, long-press drag-to-group and
 * drag-to-reorder gestures, and swipe-to-close gestures.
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
    itemOrder: List<String>? = null,
    onItemOrderChange: ((List<String>) -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    var isNewDocSheetOpen by remember { mutableStateOf(false) }
    var isDraggingCard by remember { mutableStateOf(false) }
    var pendingGroupPair by remember { mutableStateOf<Pair<EditorTab, EditorTab>?>(null) }
    var localItemOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val effectiveItemOrder = itemOrder ?: localItemOrder
    val updateItemOrder: (List<String>) -> Unit = { updated ->
        localItemOrder = updated
        onItemOrderChange?.invoke(updated)
    }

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

    val orderedItems =
        remember(activeGroups, effectiveTabById, ungroupedTabs, effectiveItemOrder) {
            resolveOrderedGridItems(
                activeGroups = activeGroups,
                effectiveTabById = effectiveTabById,
                ungroupedTabs = ungroupedTabs,
                savedOrder = effectiveItemOrder,
            )
        }

    val currentActiveTab =
        remember(effectiveTabs, activeTabId, activeDocId, activeRootId) {
            resolveCurrentActiveTab(effectiveTabs, activeTabId, activeDocId, activeRootId)
        }

    val expandedGroup = activeGroups.firstOrNull { it.id == expandedGroupId }

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetGesturesEnabled = !isDraggingCard,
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
                orderedItems = orderedItems,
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
                onAddTabToGroup = { groupId, tabId ->
                    onTabGroupsChange(addTabToGroup(tabGroups, groupId, tabId))
                    val nextOrder =
                        orderedItems.map { it.key }.filterNot { it == tabGridKey(tabId) }
                    updateItemOrder(nextOrder)
                },
                onReorderItem = { sourceKey, insertIndex ->
                    val currentKeys = orderedItems.map { it.key }
                    val fromIndex = currentKeys.indexOf(sourceKey)
                    val updatedOrder = moveItemToSlot(currentKeys, fromIndex, insertIndex)
                    if (updatedOrder != currentKeys) {
                        updateItemOrder(updatedOrder)
                    }
                },
                onReorderGroupTab = { groupId, sourceTabId, insertIndex ->
                    val updated =
                        reorderGroupTabList(
                            tabGroups = tabGroups,
                            effectiveTabById = effectiveTabById,
                            groupId = groupId,
                            sourceTabId = sourceTabId,
                            insertIndex = insertIndex,
                        )
                    if (updated != null) {
                        onTabGroupsChange(updated)
                    }
                },
                onRemoveTabFromGroup = { groupId, tabId ->
                    val updated = removeTabFromGroupList(tabGroups, groupId, tabId)
                    onTabGroupsChange(updated)
                    if (updated.none { it.id == groupId }) expandedGroupId = null
                },
                onDraggingChange = { isDraggingCard = it },
            )
        }
    }

    pendingGroupPair?.let { (targetTab, draggedTab) ->
        CreateGroupNameDialog(
            defaultName = "Group ${activeGroups.size + 1}",
            firstTabTitle = targetTab.title,
            secondTabTitle = draggedTab.title,
            onDismiss = { pendingGroupPair = null },
            onConfirm = { name ->
                val updatedGroups =
                    createGroupForTabs(
                        tabGroups = tabGroups,
                        tabIds = listOf(targetTab.id, draggedTab.id),
                        name = name,
                    )
                onTabGroupsChange(updatedGroups)
                updatedGroups.lastOrNull()?.let { createdGroup ->
                    updateItemOrder(
                        replaceTabWithGroupInOrder(
                            currentOrder = orderedItems.map { it.key },
                            targetTabId = targetTab.id,
                            draggedTabId = draggedTab.id,
                            newGroupId = createdGroup.id,
                        ),
                    )
                }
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

private fun addTabToGroup(
    tabGroups: List<DocumentTabGroup>,
    groupId: String,
    tabId: String,
): List<DocumentTabGroup> =
    tabGroups
        .map { group ->
            when {
                group.id == groupId ->
                    if (tabId in group.tabIds) group else group.copy(tabIds = group.tabIds + tabId)
                tabId in group.tabIds -> group.copy(tabIds = group.tabIds.filterNot { it == tabId })
                else -> group
            }
        }
        .filter { it.tabIds.isNotEmpty() }

private fun resolveOrderedGridItems(
    activeGroups: List<DocumentTabGroup>,
    effectiveTabById: Map<String, EditorTab>,
    ungroupedTabs: List<EditorTab>,
    savedOrder: List<String>,
): List<OverviewGridItem> {
    val available = LinkedHashMap<String, OverviewGridItem>()
    for (group in activeGroups) {
        val groupTabs = group.tabIds.mapNotNull { effectiveTabById[it] }
        val item = OverviewGridItem.Group(group = group, tabs = groupTabs)
        available[item.key] = item
    }
    for (tab in ungroupedTabs) {
        val item = OverviewGridItem.Document(tab = tab)
        available[item.key] = item
    }
    if (savedOrder.isEmpty()) return available.values.toList()

    val ordered = ArrayList<OverviewGridItem>(available.size)
    for (key in savedOrder) {
        val item = available.remove(key) ?: continue
        ordered.add(item)
    }
    ordered.addAll(available.values)
    return ordered
}

private fun <T> moveItemToSlot(
    items: List<T>,
    fromIndex: Int,
    insertIndex: Int,
): List<T> {
    if (fromIndex !in items.indices) return items
    val targetIndex = insertIndex.coerceIn(0, items.size)
    if (targetIndex == fromIndex || targetIndex == fromIndex + 1) return items
    val mutable = items.toMutableList()
    val item = mutable.removeAt(fromIndex)
    val adjustedIndex = if (targetIndex > fromIndex) targetIndex - 1 else targetIndex
    mutable.add(adjustedIndex, item)
    return mutable
}

private fun replaceTabWithGroupInOrder(
    currentOrder: List<String>,
    targetTabId: String,
    draggedTabId: String,
    newGroupId: String,
): List<String> {
    val targetKey = tabGridKey(targetTabId)
    val draggedKey = tabGridKey(draggedTabId)
    val newGroupKey = groupGridKey(newGroupId)
    var inserted = false
    val result = ArrayList<String>(currentOrder.size)
    for (key in currentOrder) {
        when (key) {
            targetKey -> {
                result.add(newGroupKey)
                inserted = true
            }
            draggedKey -> Unit
            else -> result.add(key)
        }
    }
    if (!inserted) {
        result.add(newGroupKey)
    }
    return result
}

private fun computeInsertionBarRectInRoot(
    anchorRect: Rect,
    side: InsertionSide,
    spacingPx: Float,
    barWidthPx: Float,
    containerBounds: Rect?,
): Rect {
    val barCenterX =
        when (side) {
            InsertionSide.LEFT -> anchorRect.left - spacingPx / 2f
            InsertionSide.RIGHT -> anchorRect.right + spacingPx / 2f
        }
    val halfBar = barWidthPx / 2f
    val top =
        if (containerBounds != null) maxOf(anchorRect.top, containerBounds.top) else anchorRect.top
    val bottom =
        if (containerBounds != null) minOf(anchorRect.bottom, containerBounds.bottom)
        else anchorRect.bottom
    return Rect(
        left = barCenterX - halfBar,
        top = top,
        right = barCenterX + halfBar,
        bottom = maxOf(top, bottom),
    )
}

private fun reorderGroupTabList(
    tabGroups: List<DocumentTabGroup>,
    effectiveTabById: Map<String, EditorTab>,
    groupId: String,
    sourceTabId: String,
    insertIndex: Int,
): List<DocumentTabGroup>? {
    val group = tabGroups.firstOrNull { it.id == groupId } ?: return null
    val currentTabIds = group.tabIds.filter { it in effectiveTabById }
    val fromIndex = currentTabIds.indexOf(sourceTabId)
    val updatedTabIds = moveItemToSlot(currentTabIds, fromIndex, insertIndex)
    if (updatedTabIds == currentTabIds) return null
    return tabGroups.map { existing ->
        if (existing.id == groupId) existing.copy(tabIds = updatedTabIds) else existing
    }
}

private fun resolveOverviewDropTarget(
    pointerInRoot: Offset,
    items: List<OverviewGridItem>,
    draggedKey: String,
    cardBounds: Map<String, Rect>,
    spacingPx: Float,
    barWidthPx: Float,
    containerBounds: Rect?,
    allowDropOnCards: Boolean,
): OverviewDropTarget? {
    val draggedIndex = items.indexOfFirst { it.key == draggedKey }
    if (draggedIndex < 0) return null

    if (allowDropOnCards) {
        val centerTarget = findCenterDropTarget(pointerInRoot, items, draggedKey, cardBounds)
        if (centerTarget != null) return centerTarget
    }

    return findBetweenDropTarget(
        pointerInRoot = pointerInRoot,
        items = items,
        draggedIndex = draggedIndex,
        cardBounds = cardBounds,
        spacingPx = spacingPx,
        barWidthPx = barWidthPx,
        containerBounds = containerBounds,
    )
}

private fun findCenterDropTarget(
    pointerInRoot: Offset,
    items: List<OverviewGridItem>,
    draggedKey: String,
    cardBounds: Map<String, Rect>,
): OverviewDropTarget? {
    for (item in items) {
        if (item.key == draggedKey) continue
        val rect = cardBounds[item.key] ?: continue
        val edgeWidth = rect.width * EDGE_DROP_FRACTION
        val inCenter =
            rect.contains(pointerInRoot) &&
                pointerInRoot.x >= rect.left + edgeWidth &&
                pointerInRoot.x <= rect.right - edgeWidth
        if (inCenter) {
            return when (item) {
                is OverviewGridItem.Document ->
                    OverviewDropTarget.OnDocument(targetKey = item.key, targetTab = item.tab)
                is OverviewGridItem.Group ->
                    OverviewDropTarget.OnGroup(targetKey = item.key, targetGroup = item.group)
            }
        }
    }
    return null
}

private fun findBetweenDropTarget(
    pointerInRoot: Offset,
    items: List<OverviewGridItem>,
    draggedIndex: Int,
    cardBounds: Map<String, Rect>,
    spacingPx: Float,
    barWidthPx: Float,
    containerBounds: Rect?,
): OverviewDropTarget.Between? =
    items
        .mapIndexedNotNull { index, item ->
            resolveBetweenCandidateForItem(
                pointerInRoot = pointerInRoot,
                index = index,
                item = item,
                items = items,
                draggedIndex = draggedIndex,
                cardBounds = cardBounds,
                spacingPx = spacingPx,
                barWidthPx = barWidthPx,
                containerBounds = containerBounds,
            )
        }
        .minByOrNull { abs(pointerInRoot.x - it.barRectInRoot.center.x) }

private fun resolveBetweenCandidateForItem(
    pointerInRoot: Offset,
    index: Int,
    item: OverviewGridItem,
    items: List<OverviewGridItem>,
    draggedIndex: Int,
    cardBounds: Map<String, Rect>,
    spacingPx: Float,
    barWidthPx: Float,
    containerBounds: Rect?,
): OverviewDropTarget.Between? {
    val rect = cardBounds[item.key] ?: return null
    if (pointerInRoot.y < rect.top || pointerInRoot.y > rect.bottom) return null

    val hasRightSibling = hasCardToRightOnRow(item.key, rect, items, cardBounds)
    val leftBound = rect.left - spacingPx
    val rightBound =
        if (!hasRightSibling && pointerInRoot.x > rect.right + spacingPx) {
            pointerInRoot.x
        } else {
            rect.right + spacingPx
        }
    if (pointerInRoot.x < leftBound || pointerInRoot.x > rightBound) return null

    val side =
        if (pointerInRoot.x <= (rect.left + rect.right) / 2f) InsertionSide.LEFT
        else InsertionSide.RIGHT
    val insertIndex = if (side == InsertionSide.LEFT) index else index + 1
    if (insertIndex == draggedIndex || insertIndex == draggedIndex + 1) return null

    return OverviewDropTarget.Between(
        anchorKey = item.key,
        side = side,
        insertIndex = insertIndex,
        barRectInRoot =
            computeInsertionBarRectInRoot(
                anchorRect = rect,
                side = side,
                spacingPx = spacingPx,
                barWidthPx = barWidthPx,
                containerBounds = containerBounds,
            ),
    )
}

private fun hasCardToRightOnRow(
    itemKey: String,
    rect: Rect,
    items: List<OverviewGridItem>,
    cardBounds: Map<String, Rect>,
): Boolean = items.any { other ->
    val otherRect = cardBounds[other.key]
    other.key != itemKey &&
        otherRect != null &&
        otherRect.top < rect.bottom &&
        otherRect.bottom > rect.top &&
        otherRect.left >= rect.right - 1f
}

private fun dispatchOverviewDrop(
    source: EditorTab?,
    sourceKey: String,
    target: OverviewDropTarget?,
    onRequestCreateGroup: (targetTab: EditorTab, draggedTab: EditorTab) -> Unit,
    onAddTabToGroup: (groupId: String, tabId: String) -> Unit,
    onReorderItem: (sourceKey: String, insertIndex: Int) -> Unit,
) {
    if (source == null) return
    when (target) {
        is OverviewDropTarget.OnDocument -> {
            if (target.targetTab.id != source.id) {
                onRequestCreateGroup(target.targetTab, source)
            }
        }
        is OverviewDropTarget.OnGroup -> onAddTabToGroup(target.targetGroup.id, source.id)
        is OverviewDropTarget.Between -> onReorderItem(sourceKey, target.insertIndex)
        null -> Unit
    }
}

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
    orderedItems: List<OverviewGridItem>,
    expandedGroup: DocumentTabGroup?,
    currentActiveTabId: String?,
    documentPreviews: Map<String, String>,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onCloseGroup: (DocumentTabGroup, List<EditorTab>) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onOpenGroup: (String) -> Unit,
    onRequestCreateGroup: (targetTab: EditorTab, draggedTab: EditorTab) -> Unit,
    onAddTabToGroup: (groupId: String, tabId: String) -> Unit,
    onReorderItem: (sourceKey: String, insertIndex: Int) -> Unit,
    onReorderGroupTab: (groupId: String, sourceTabId: String, insertIndex: Int) -> Unit,
    onRemoveTabFromGroup: (groupId: String, tabId: String) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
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
            val groupItems =
                remember(expandedGroup.tabIds, effectiveTabById) {
                    expandedGroup.tabIds.mapNotNull { tabId ->
                        effectiveTabById[tabId]?.let { OverviewGridItem.Document(it) }
                    }
                }
            ExpandedGroupGrid(
                groupId = expandedGroup.id,
                items = groupItems,
                currentActiveTabId = currentActiveTabId,
                documentPreviews = documentPreviews,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onTogglePinTab = onTogglePinTab,
                onReorderGroupTab = { sourceTabId, insertIndex ->
                    onReorderGroupTab(expandedGroup.id, sourceTabId, insertIndex)
                },
                onRemoveTabFromGroup = { tabId -> onRemoveTabFromGroup(expandedGroup.id, tabId) },
                onDraggingChange = onDraggingChange,
            )
        }
        else -> {
            MainOverviewGrid(
                items = orderedItems,
                currentActiveTabId = currentActiveTabId,
                documentPreviews = documentPreviews,
                onSelectTab = onSelectTab,
                onCloseTab = onCloseTab,
                onCloseGroup = onCloseGroup,
                onTogglePinTab = onTogglePinTab,
                onOpenGroup = onOpenGroup,
                onRequestCreateGroup = onRequestCreateGroup,
                onAddTabToGroup = onAddTabToGroup,
                onReorderItem = onReorderItem,
                onDraggingChange = onDraggingChange,
            )
        }
    }
}

@Composable
private fun ExpandedGroupGrid(
    groupId: String,
    items: List<OverviewGridItem.Document>,
    currentActiveTabId: String?,
    documentPreviews: Map<String, String>,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onReorderGroupTab: (sourceTabId: String, insertIndex: Int) -> Unit,
    onRemoveTabFromGroup: (tabId: String) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
) {
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current
    val spacingPx = with(density) { spacing.xl.toPx() }
    val barWidthPx = with(density) { InsertionBarWidth.toPx() }

    val gridState = rememberLazyGridState()
    var pendingScrollRestore by remember(groupId) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(items) {
        val restore = pendingScrollRestore ?: return@LaunchedEffect
        pendingScrollRestore = null
        gridState.scrollToItem(restore.first, restore.second)
    }

    var containerCoordinates by remember(groupId) { mutableStateOf<LayoutCoordinates?>(null) }
    val cardBounds = remember(groupId) { mutableStateMapOf<String, Rect>() }
    val cardSizes = remember(groupId) { mutableStateMapOf<String, IntSize>() }
    var draggedTab by remember(groupId) { mutableStateOf<EditorTab?>(null) }
    var dragPointerInRoot by remember(groupId) { mutableStateOf(Offset.Zero) }
    var dragGrabOffset by remember(groupId) { mutableStateOf(Offset.Zero) }
    var dropTarget by remember(groupId) { mutableStateOf<OverviewDropTarget?>(null) }

    val latestItems by rememberUpdatedState(items)
    val latestOnReorderGroupTab by rememberUpdatedState(onReorderGroupTab)
    val latestOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val isDraggingAny = draggedTab != null
    DisposableEffect(groupId) {
        onDispose { latestOnDraggingChange(false) }
    }

    Box(
        modifier =
            Modifier.fillMaxWidth().onGloballyPositioned { coords ->
                containerCoordinates = coords
            },
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(0.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.xl),
            userScrollEnabled = !isDraggingAny,
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        ) {
            items(items, key = { it.key }) { item ->
                val tab = item.tab
                DraggableDocumentGridItem(
                    itemKey = item.key,
                    tab = tab,
                    previewText = documentPreviews[tab.docId.value],
                    isActive = tab.id == currentActiveTabId,
                    isDraggedSource = draggedTab?.id == tab.id,
                    isDropTarget = false,
                    isDraggingAny = isDraggingAny,
                    cardBounds = cardBounds,
                    cardSizes = cardSizes,
                    onSelect = { onSelectTab(tab) },
                    onClose = { onCloseTab(tab) },
                    onTogglePin = { onTogglePinTab(tab) },
                    onRemoveFromGroup = { onRemoveTabFromGroup(tab.id) },
                    onDragStart = { startOffset, rootPos ->
                        draggedTab = tab
                        dragGrabOffset = startOffset
                        dragPointerInRoot = rootPos
                        dropTarget = null
                        latestOnDraggingChange(true)
                    },
                    onDragMove = { rootPos ->
                        dragPointerInRoot = rootPos
                        val containerBounds =
                            containerCoordinates?.takeIf { it.isAttached }?.boundsInRoot()
                        dropTarget =
                            resolveOverviewDropTarget(
                                pointerInRoot = rootPos,
                                items = latestItems,
                                draggedKey = item.key,
                                cardBounds = cardBounds,
                                spacingPx = spacingPx,
                                barWidthPx = barWidthPx,
                                containerBounds = containerBounds,
                                allowDropOnCards = false,
                            )
                    },
                    onDragEnd = {
                        val source = draggedTab
                        val target = dropTarget
                        draggedTab = null
                        dropTarget = null
                        latestOnDraggingChange(false)
                        if (source != null && target is OverviewDropTarget.Between) {
                            pendingScrollRestore =
                                gridState.firstVisibleItemIndex to
                                    gridState.firstVisibleItemScrollOffset
                            latestOnReorderGroupTab(source.id, target.insertIndex)
                        }
                    },
                    onDragCancel = {
                        draggedTab = null
                        dropTarget = null
                        latestOnDraggingChange(false)
                    },
                )
            }
        }

        val rootContainerCoords = containerCoordinates
        val betweenTarget = dropTarget as? OverviewDropTarget.Between
        if (
            betweenTarget != null && rootContainerCoords != null && rootContainerCoords.isAttached
        ) {
            InsertionBarOverlay(
                containerCoordinates = rootContainerCoords,
                barRectInRoot = betweenTarget.barRectInRoot,
            )
        }

        val activeDragTab = draggedTab
        if (
            activeDragTab != null && rootContainerCoords != null && rootContainerCoords.isAttached
        ) {
            DragOverlayCard(
                tab = activeDragTab,
                previewText = documentPreviews[activeDragTab.docId.value],
                containerCoordinates = rootContainerCoords,
                dragPointerInRoot = dragPointerInRoot,
                dragGrabOffset = dragGrabOffset,
                cardSize = cardSizes[tabGridKey(activeDragTab.id)],
            )
        }
    }
}

@Composable
private fun MainOverviewGrid(
    items: List<OverviewGridItem>,
    currentActiveTabId: String?,
    documentPreviews: Map<String, String>,
    onSelectTab: (EditorTab) -> Unit,
    onCloseTab: (EditorTab) -> Unit,
    onCloseGroup: (DocumentTabGroup, List<EditorTab>) -> Unit,
    onTogglePinTab: (EditorTab) -> Unit,
    onOpenGroup: (String) -> Unit,
    onRequestCreateGroup: (targetTab: EditorTab, draggedTab: EditorTab) -> Unit,
    onAddTabToGroup: (groupId: String, tabId: String) -> Unit,
    onReorderItem: (sourceKey: String, insertIndex: Int) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
) {
    val spacing = LavaTheme.spacing
    val density = LocalDensity.current
    val spacingPx = with(density) { spacing.xl.toPx() }
    val barWidthPx = with(density) { InsertionBarWidth.toPx() }

    val gridState = rememberLazyGridState()
    var pendingScrollRestore by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(items) {
        val restore = pendingScrollRestore ?: return@LaunchedEffect
        pendingScrollRestore = null
        gridState.scrollToItem(restore.first, restore.second)
    }

    var containerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val cardBounds = remember { mutableStateMapOf<String, Rect>() }
    val cardSizes = remember { mutableStateMapOf<String, IntSize>() }
    var draggedTab by remember { mutableStateOf<EditorTab?>(null) }
    var dragPointerInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
    var dropTarget by remember { mutableStateOf<OverviewDropTarget?>(null) }

    val latestItems by rememberUpdatedState(items)
    val latestOnRequestCreateGroup by rememberUpdatedState(onRequestCreateGroup)
    val latestOnAddTabToGroup by rememberUpdatedState(onAddTabToGroup)
    val latestOnReorderItem by rememberUpdatedState(onReorderItem)
    val latestOnDraggingChange by rememberUpdatedState(onDraggingChange)
    val isDraggingAny = draggedTab != null
    DisposableEffect(Unit) {
        onDispose { latestOnDraggingChange(false) }
    }

    Box(
        modifier =
            Modifier.fillMaxWidth().onGloballyPositioned { coords ->
                containerCoordinates = coords
            },
    ) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(0.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.xl),
            userScrollEnabled = !isDraggingAny,
            modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        ) {
            items(items, key = { it.key }) { item ->
                when (item) {
                    is OverviewGridItem.Group -> {
                        val group = item.group
                        val groupTabs = item.tabs
                        val containsActive = group.tabIds.contains(currentActiveTabId)
                        val isGroupDropTarget =
                            (dropTarget as? OverviewDropTarget.OnGroup)?.targetKey == item.key
                        DisposableEffect(item.key) {
                            onDispose {
                                cardBounds.remove(item.key)
                                cardSizes.remove(item.key)
                            }
                        }
                        SwipeToDismissCard(
                            key = item.key,
                            enabled = !isDraggingAny,
                            onDismiss = { onCloseGroup(group, groupTabs) },
                        ) {
                            DocumentGroupCard(
                                group = group,
                                tabs = groupTabs,
                                documentPreviews = documentPreviews,
                                containsActive = containsActive,
                                isDropTarget = isGroupDropTarget,
                                onOpenGroup = { onOpenGroup(group.id) },
                                modifier =
                                    Modifier.onGloballyPositioned { coords ->
                                        if (coords.isAttached) {
                                            cardBounds[item.key] = coords.boundsInRoot()
                                            cardSizes[item.key] = coords.size
                                        }
                                    },
                            )
                        }
                    }
                    is OverviewGridItem.Document -> {
                        val tab = item.tab
                        val isDocDropTarget =
                            (dropTarget as? OverviewDropTarget.OnDocument)?.targetKey == item.key
                        DraggableDocumentGridItem(
                            itemKey = item.key,
                            tab = tab,
                            previewText = documentPreviews[tab.docId.value],
                            isActive = tab.id == currentActiveTabId,
                            isDraggedSource = draggedTab?.id == tab.id,
                            isDropTarget = isDocDropTarget,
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
                                dropTarget = null
                                latestOnDraggingChange(true)
                            },
                            onDragMove = { rootPos ->
                                dragPointerInRoot = rootPos
                                val containerBounds =
                                    containerCoordinates?.takeIf { it.isAttached }?.boundsInRoot()
                                dropTarget =
                                    resolveOverviewDropTarget(
                                        pointerInRoot = rootPos,
                                        items = latestItems,
                                        draggedKey = item.key,
                                        cardBounds = cardBounds,
                                        spacingPx = spacingPx,
                                        barWidthPx = barWidthPx,
                                        containerBounds = containerBounds,
                                        allowDropOnCards = true,
                                    )
                            },
                            onDragEnd = {
                                val source = draggedTab
                                val target = dropTarget
                                draggedTab = null
                                dropTarget = null
                                latestOnDraggingChange(false)
                                dispatchOverviewDrop(
                                    source = source,
                                    sourceKey = item.key,
                                    target = target,
                                    onRequestCreateGroup = latestOnRequestCreateGroup,
                                    onAddTabToGroup = latestOnAddTabToGroup,
                                    onReorderItem = { sourceKey, insertIndex ->
                                        pendingScrollRestore =
                                            gridState.firstVisibleItemIndex to
                                                gridState.firstVisibleItemScrollOffset
                                        latestOnReorderItem(sourceKey, insertIndex)
                                    },
                                )
                            },
                            onDragCancel = {
                                draggedTab = null
                                dropTarget = null
                                latestOnDraggingChange(false)
                            },
                        )
                    }
                }
            }
        }

        val rootContainerCoords = containerCoordinates
        val betweenTarget = dropTarget as? OverviewDropTarget.Between
        if (
            betweenTarget != null && rootContainerCoords != null && rootContainerCoords.isAttached
        ) {
            InsertionBarOverlay(
                containerCoordinates = rootContainerCoords,
                barRectInRoot = betweenTarget.barRectInRoot,
            )
        }

        val activeDragTab = draggedTab
        if (
            activeDragTab != null && rootContainerCoords != null && rootContainerCoords.isAttached
        ) {
            DragOverlayCard(
                tab = activeDragTab,
                previewText = documentPreviews[activeDragTab.docId.value],
                containerCoordinates = rootContainerCoords,
                dragPointerInRoot = dragPointerInRoot,
                dragGrabOffset = dragGrabOffset,
                cardSize = cardSizes[tabGridKey(activeDragTab.id)],
            )
        }
    }
}

@Composable
private fun InsertionBarOverlay(
    containerCoordinates: LayoutCoordinates,
    barRectInRoot: Rect,
) {
    val colors = LavaTheme.colors
    val density = LocalDensity.current
    val containerOrigin = containerCoordinates.localToRoot(Offset.Zero)
    val leftPx = barRectInRoot.left - containerOrigin.x
    val topPx = barRectInRoot.top - containerOrigin.y
    val widthDp = with(density) { barRectInRoot.width.toDp() }
    val heightDp = with(density) { barRectInRoot.height.toDp() }

    Box(
        modifier =
            Modifier.offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                .size(width = widthDp, height = heightDp)
                .clip(RoundedCornerShape(InsertionBarWidth / 2))
                .background(colors.accentPrimary)
                .semantics { contentDescription = "Insertion bar" },
    )
}

@Composable
private fun DraggableDocumentGridItem(
    itemKey: String,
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
    onRemoveFromGroup: (() -> Unit)? = null,
) {
    var itemCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragMove by rememberUpdatedState(onDragMove)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestOnDragCancel by rememberUpdatedState(onDragCancel)
    val latestIsDraggedSource by rememberUpdatedState(isDraggedSource)
    DisposableEffect(itemKey) {
        onDispose {
            cardBounds.remove(itemKey)
            cardSizes.remove(itemKey)
            if (latestIsDraggedSource) {
                latestOnDragCancel()
            }
        }
    }

    SwipeToDismissCard(
        key = itemKey,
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
            onRemoveFromGroup = onRemoveFromGroup,
            modifier =
                Modifier.onGloballyPositioned { coords ->
                        itemCoordinates = coords
                        if (coords.isAttached) {
                            cardBounds[itemKey] = coords.boundsInRoot()
                            cardSizes[itemKey] = coords.size
                        }
                    }
                    .graphicsLayer { alpha = if (isDraggedSource) DRAGGED_SOURCE_ALPHA else 1f }
                    .pointerInput(itemKey) {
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
            sizeModifier
                .graphicsLayer {
                    translationX = overlayOffset.x
                    translationY = overlayOffset.y
                    scaleX = DRAG_PREVIEW_SCALE
                    scaleY = DRAG_PREVIEW_SCALE
                    alpha = 0.94f
                }
                .clearAndSetSemantics {},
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
    isDropTarget: Boolean = false,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val cardShape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
    val headerColor = GroupHeaderColors[group.colorIndex % GroupHeaderColors.size]
    val borderModifier =
        when {
            isDropTarget -> Modifier.border(DropTargetBorderWidth, colors.accentPrimary, cardShape)
            containsActive ->
                Modifier.border(ActiveCardBorderWidth, colors.accentPrimary, cardShape)
            else -> Modifier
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
                style = typography.labelSmall,
                color = Color(0xFF1A1A1A),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        // 2x2 mini-preview grid of documents in the group with 4dp outer left/bottom/right borders
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(
                        start = CardContentBorderWidth,
                        end = CardContentBorderWidth,
                        bottom = CardContentBorderWidth,
                    )
                    .aspectRatio(THUMBNAIL_ASPECT_RATIO)
                    .clip(CardThumbnailShape),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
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
                                        .clipToBounds()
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
                                                    fontSize =
                                                        typography.labelSmall.fontSize * 0.68f,
                                                    lineHeight =
                                                        typography.labelSmall.fontSize * 0.8f,
                                                    fontWeight = FontWeight.SemiBold,
                                                ),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        DocumentContentThumbnail(
                                            previewText = documentPreviews[tab.docId.value],
                                            docTypeId = tab.docTypeId,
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

            if (isDropTarget) {
                Box(
                    modifier =
                        Modifier.matchParentSize()
                            .background(colors.accentPrimary.copy(alpha = 0.14f)),
                )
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
                    typography.labelSmall.copy(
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
                    .aspectRatio(THUMBNAIL_ASPECT_RATIO)
                    .clip(CardThumbnailShape)
                    .background(colors.surfaceContainer),
            contentAlignment = Alignment.TopStart,
        ) {
            DocumentContentThumbnail(
                previewText = previewText,
                docTypeId = tab.docTypeId,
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

private data class ThumbnailInlineSpan(
    val start: Int,
    val end: Int,
    val style: MdSpanStyle? = null,
    val semanticRole: MdLdSemanticRole? = null,
)

private data class ThumbnailBlock(
    val kind: MdBlockKind,
    val projection: BlockWrapperProjection,
    val plainText: String,
    val inlineSpans: List<ThumbnailInlineSpan>,
)

private fun parseThumbnailBlocks(
    previewText: String,
    docTypeId: String?,
): List<ThumbnailBlock> {
    if (docTypeId == DocTypeIds.TEXT) {
        val block = MdBlock(kind = MdBlockKind.Paragraph)
        val projection = WrapperProjection.project(listOf(block)).first()
        return listOf(
            ThumbnailBlock(
                kind = MdBlockKind.Paragraph,
                projection = projection,
                plainText = previewText,
                inlineSpans = emptyList(),
            ),
        )
    }

    if (docTypeId == DocTypeIds.MARKDOWN_LD) {
        val parsed = MDLDCodec.parseMdLdBlocks(previewText)
        if (parsed.isEmpty()) return emptyList()
        val projections = WrapperProjection.project(parsed.map { it.block.markdown })
        return parsed.zip(projections).map { (entry, projection) ->
            val spans =
                entry.inlineSpans.map { span ->
                    when (val attr = span.attributes) {
                        is MdLdSpan.Formatting ->
                            ThumbnailInlineSpan(
                                start = span.start,
                                end = span.end,
                                style = attr.style,
                            )
                        is MdLdSpan.Semantic ->
                            ThumbnailInlineSpan(
                                start = span.start,
                                end = span.end,
                                semanticRole = attr.payload.semanticRole,
                            )
                    }
                }
            ThumbnailBlock(
                kind = entry.block.markdown.kind,
                projection = projection,
                plainText = entry.plainText,
                inlineSpans = spans,
            )
        }
    }

    val parsed = MarkdownCodec.parseBlocks(previewText)
    if (parsed.isEmpty()) return emptyList()
    val projections = WrapperProjection.project(parsed.map { it.block })
    return parsed.zip(projections).map { (entry, projection) ->
        ThumbnailBlock(
            kind = entry.block.kind,
            projection = projection,
            plainText = entry.plainText,
            inlineSpans =
                entry.inlineSpans.map { span ->
                    ThumbnailInlineSpan(
                        start = span.start,
                        end = span.end,
                        style = span.attributes.style,
                    )
                },
        )
    }
}

private fun buildThumbnailAnnotatedString(
    plainText: String,
    inlineSpans: List<ThumbnailInlineSpan>,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): AnnotatedString = buildAnnotatedString {
    append(plainText)
    val sortedSpans = inlineSpans.sortedBy { span ->
        if (span.style is MdSpanStyle.Highlight) 1 else 0
    }
    for (span in sortedSpans) {
        val start = span.start.coerceIn(0, plainText.length)
        val end = span.end.coerceIn(start, plainText.length)
        if (start >= end) continue

        val spanStyle = resolveThumbnailSpanStyle(span, colors, typography, isHeading)
        if (spanStyle != null) {
            addStyle(spanStyle, start, end)
        }
    }
}

private fun resolveThumbnailSpanStyle(
    span: ThumbnailInlineSpan,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): SpanStyle? =
    span.semanticRole?.let { role -> resolveSemanticSpanStyle(role, colors) }
        ?: span.style?.let { style ->
            resolveMdSpanStyle(style, colors, typography, isHeading)
        }

private fun resolveSemanticSpanStyle(
    role: MdLdSemanticRole,
    colors: LavaColors,
): SpanStyle {
    val fgColor =
        when (role) {
            MdLdSemanticRole.Subject -> colors.pillSubjectForeground
            MdLdSemanticRole.Predicate -> colors.pillPredicateForeground
            MdLdSemanticRole.ClassAnnotation -> colors.pillClassForeground
        }
    return SpanStyle(color = fgColor, fontWeight = FontWeight.Medium)
}

private fun resolveMdSpanStyle(
    style: MdSpanStyle,
    colors: LavaColors,
    typography: LavaTypography,
    isHeading: Boolean,
): SpanStyle =
    when (style) {
        MdSpanStyle.Bold ->
            SpanStyle(fontWeight = if (isHeading) FontWeight.Black else FontWeight.Bold)
        MdSpanStyle.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
        MdSpanStyle.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
        MdSpanStyle.Strikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
        is MdSpanStyle.Highlight ->
            SpanStyle(background = style.color.toThumbnailBackgroundColor(colors))
        MdSpanStyle.InlineCode ->
            SpanStyle(
                fontFamily = typography.codeMono.fontFamily,
                fontFeatureSettings = typography.codeMono.fontFeatureSettings,
                background = colors.surfaceElevated,
            )
        is MdSpanStyle.Link ->
            SpanStyle(
                color = colors.accentPrimary,
                textDecoration = TextDecoration.Underline,
            )
    }

private fun MdHighlightColor.toThumbnailBackgroundColor(colors: LavaColors): Color =
    when (this) {
        MdHighlightColor.Yellow -> colors.highlightYellow
        MdHighlightColor.Green -> colors.highlightGreen
        MdHighlightColor.Blue -> colors.highlightBlue
        MdHighlightColor.Pink -> colors.highlightPink
        MdHighlightColor.Purple -> colors.highlightPurple
        MdHighlightColor.Orange -> colors.highlightOrange
    }

private fun thumbnailCalloutAccentColor(kind: MdCalloutKind, colors: LavaColors): Color =
    when (kind) {
        MdCalloutKind.Note -> colors.accentPrimary
        MdCalloutKind.Tip -> colors.syncSynced
        MdCalloutKind.Info -> colors.pillSubjectForeground
        MdCalloutKind.Warning -> colors.syncConnecting
        MdCalloutKind.Danger -> colors.error
    }

@Composable
private fun DocumentContentThumbnail(
    previewText: String?,
    isPreview: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    docTypeId: String? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    val blocks =
        remember(previewText, docTypeId) {
            if (previewText.isNullOrBlank()) {
                emptyList()
            } else {
                parseThumbnailBlocks(previewText = previewText, docTypeId = docTypeId)
            }
        }

    if (blocks.isEmpty()) {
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
        modifier = modifier.wrapContentHeight(align = Alignment.Top, unbounded = true),
        verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 2.dp),
    ) {
        for (block in blocks) {
            ThumbnailBlockItem(block = block, compact = compact)
        }
    }
}

@Composable
private fun ThumbnailBlockItem(
    block: ThumbnailBlock,
    compact: Boolean,
) {
    val colors = LavaTheme.colors
    val scale = if (compact) 0.42f else 0.58f
    val steps = block.projection.steps

    val openedCallout =
        steps.firstOrNull { it.wrapper is MdBlockWrapper.Callout && it.opensNewContainer }?.wrapper
            as? MdBlockWrapper.Callout
    val activeCallout =
        steps.lastOrNull { it.wrapper is MdBlockWrapper.Callout }?.wrapper
            as? MdBlockWrapper.Callout
    val calloutAccent = activeCallout?.kind?.let { thumbnailCalloutAccentColor(it, colors) }
    val blockquoteSteps = steps.filter { it.wrapper is MdBlockWrapper.Blockquote }
    val quoteStepWidth = if (compact) 4.dp else 6.dp
    val containerModifier =
        thumbnailBlockContainerModifier(
            calloutAccent = calloutAccent,
            blockquoteSteps = blockquoteSteps,
            quoteBarColor = colors.accentPrimary.copy(alpha = 0.6f),
            quoteStepWidth = quoteStepWidth,
            compact = compact,
        )

    Row(
        modifier = containerModifier,
        verticalAlignment = Alignment.Top,
    ) {
        ThumbnailWrapperGutters(
            steps = steps,
            quoteStepWidth = quoteStepWidth,
            compact = compact,
            scale = scale,
        )

        Column(modifier = Modifier.weight(1f)) {
            if (openedCallout != null) {
                ThumbnailCalloutHeader(kind = openedCallout.kind, scale = scale)
            }
            ThumbnailBlockLeafContent(
                block = block,
                compact = compact,
                scale = scale,
                isQuoteOnly = blockquoteSteps.isNotEmpty() && calloutAccent == null,
            )
        }
    }
}

private fun thumbnailBlockContainerModifier(
    calloutAccent: Color?,
    blockquoteSteps: List<WrapperStepProjection>,
    quoteBarColor: Color,
    quoteStepWidth: Dp,
    compact: Boolean,
): Modifier {
    val base = Modifier.fillMaxWidth()
    return when {
        calloutAccent != null -> {
            val corner = RoundedCornerShape(if (compact) 2.dp else 3.dp)
            base
                .clip(corner)
                .background(calloutAccent.copy(alpha = 0.08f))
                .border(
                    width = if (compact) 0.5.dp else 1.dp,
                    color = calloutAccent.copy(alpha = 0.3f),
                    shape = corner,
                )
                .padding(if (compact) 2.dp else 3.dp)
        }
        blockquoteSteps.isNotEmpty() -> {
            val quoteBarWidth = if (compact) 1.dp else 2.dp
            base.drawBehind {
                val barW = quoteBarWidth.toPx()
                val stepW = quoteStepWidth.toPx()
                for (step in blockquoteSteps) {
                    drawRoundRect(
                        color = quoteBarColor,
                        topLeft = Offset(step.depth * stepW, 0f),
                        size = Size(barW, size.height),
                        cornerRadius = CornerRadius(barW / 2f),
                    )
                }
            }
        }
        else -> base
    }
}

@Composable
private fun ThumbnailWrapperGutters(
    steps: List<WrapperStepProjection>,
    quoteStepWidth: Dp,
    compact: Boolean,
    scale: Float,
) {
    for (step in steps) {
        when (val w = step.wrapper) {
            is MdBlockWrapper.Blockquote -> Spacer(modifier = Modifier.width(quoteStepWidth))
            is MdBlockWrapper.Callout -> Unit
            is MdBlockWrapper.ListItem -> {
                if (step.depth > 0) {
                    Spacer(modifier = Modifier.width(quoteStepWidth * step.depth))
                }
                ThumbnailListMarker(
                    wrapper = w,
                    opensNewContainer = step.opensNewContainer,
                    compact = compact,
                    scale = scale,
                )
            }
        }
    }
}

@Composable
private fun ThumbnailCalloutHeader(
    kind: MdCalloutKind,
    scale: Float,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale * 0.85f
    BasicText(
        text = kind.name.uppercase(),
        style =
            typography.labelSmall.copy(
                fontSize = fontSize,
                lineHeight = fontSize * 1.2f,
                fontWeight = FontWeight.Bold,
                color = thumbnailCalloutAccentColor(kind, colors),
            ),
    )
}

@Composable
private fun ThumbnailBlockLeafContent(
    block: ThumbnailBlock,
    compact: Boolean,
    scale: Float,
    isQuoteOnly: Boolean,
) {
    when (val kind = block.kind) {
        is MdBlockKind.HorizontalRule -> ThumbnailHorizontalRule(compact = compact)
        is MdBlockKind.CodeBlock ->
            ThumbnailCodeBlock(text = block.plainText, compact = compact, scale = scale)
        is MdBlockKind.Heading ->
            ThumbnailHeadingBlock(block = block, level = kind.level, scale = scale)
        else -> ThumbnailParagraphBlock(block = block, scale = scale, isQuoteOnly = isQuoteOnly)
    }
}

@Composable
private fun ThumbnailHorizontalRule(compact: Boolean) {
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .padding(vertical = if (compact) 2.dp else 3.dp)
                .height(if (compact) 0.5.dp else 1.dp)
                .background(LavaTheme.colors.borderDefault),
    )
}

@Composable
private fun ThumbnailCodeBlock(
    text: String,
    compact: Boolean,
    scale: Float,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale * 0.92f
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(2.dp))
                .background(colors.surfaceElevated)
                .padding(
                    horizontal = if (compact) 2.dp else 3.dp,
                    vertical = if (compact) 1.dp else 2.dp,
                ),
    ) {
        BasicText(
            text = text,
            style =
                typography.codeMono.copy(
                    fontSize = fontSize,
                    lineHeight = fontSize * 1.3f,
                    color = colors.textSecondary,
                ),
        )
    }
}

@Composable
private fun ThumbnailHeadingBlock(
    block: ThumbnailBlock,
    level: Int,
    scale: Float,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val headingFactor =
        when (level) {
            1 -> 1.25f
            2 -> 1.15f
            3 -> 1.08f
            else -> 1.0f
        }
    val fontSize = typography.labelSmall.fontSize * scale * headingFactor
    val annotated =
        remember(block.plainText, block.inlineSpans, colors, typography) {
            buildThumbnailAnnotatedString(
                plainText = block.plainText,
                inlineSpans = block.inlineSpans,
                colors = colors,
                typography = typography,
                isHeading = true,
            )
        }
    BasicText(
        text = annotated,
        style =
            typography.labelSmall.copy(
                fontSize = fontSize,
                lineHeight = fontSize * 1.25f,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            ),
    )
}

@Composable
private fun ThumbnailParagraphBlock(
    block: ThumbnailBlock,
    scale: Float,
    isQuoteOnly: Boolean,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale
    val annotated =
        remember(block.plainText, block.inlineSpans, colors, typography) {
            buildThumbnailAnnotatedString(
                plainText = block.plainText,
                inlineSpans = block.inlineSpans,
                colors = colors,
                typography = typography,
                isHeading = false,
            )
        }
    BasicText(
        text = annotated,
        style =
            typography.labelSmall.copy(
                fontSize = fontSize,
                lineHeight = fontSize * 1.25f,
                fontStyle = if (isQuoteOnly) FontStyle.Italic else FontStyle.Normal,
                color =
                    if (isQuoteOnly) colors.textSecondary
                    else colors.textPrimary.copy(alpha = 0.78f),
            ),
    )
}

@Composable
private fun ThumbnailListMarker(
    wrapper: MdBlockWrapper.ListItem,
    opensNewContainer: Boolean,
    compact: Boolean,
    scale: Float,
) {
    val markerGap = if (compact) 2.dp else 3.dp
    if (!opensNewContainer) {
        Spacer(modifier = Modifier.width(if (compact) 4.dp else 6.dp))
        return
    }

    when (wrapper.kind) {
        MdListKind.Bullet -> ThumbnailBulletMarker(compact = compact, markerGap = markerGap)
        MdListKind.Ordered ->
            ThumbnailOrderedMarker(
                ordinal = wrapper.ordinal ?: 1,
                scale = scale,
                markerGap = markerGap,
            )
        MdListKind.Task ->
            ThumbnailTaskMarker(
                isChecked = wrapper.checked == true,
                compact = compact,
                markerGap = markerGap,
            )
    }
}

@Composable
private fun ThumbnailBulletMarker(
    compact: Boolean,
    markerGap: Dp,
) {
    val dotSize = if (compact) 2.dp else 3.dp
    Box(
        modifier =
            Modifier.padding(
                    top = if (compact) 2.dp else 3.dp,
                    end = markerGap,
                )
                .size(dotSize)
                .clip(CircleShape)
                .background(LavaTheme.colors.textMuted),
    )
}

@Composable
private fun ThumbnailOrderedMarker(
    ordinal: Int,
    scale: Float,
    markerGap: Dp,
) {
    val typography = LavaTheme.typography
    val fontSize = typography.labelSmall.fontSize * scale
    BasicText(
        text = "$ordinal.",
        style =
            typography.labelSmall.copy(
                fontSize = fontSize,
                lineHeight = fontSize * 1.25f,
                fontWeight = FontWeight.Medium,
                color = LavaTheme.colors.textMuted,
            ),
        modifier = Modifier.padding(end = markerGap),
    )
}

@Composable
private fun ThumbnailTaskMarker(
    isChecked: Boolean,
    compact: Boolean,
    markerGap: Dp,
) {
    val colors = LavaTheme.colors
    val boxSize = if (compact) 3.dp else 5.dp
    val accent = if (isChecked) colors.accentPrimary else colors.textMuted
    Box(
        modifier =
            Modifier.padding(
                    top = if (compact) 1.5.dp else 2.dp,
                    end = markerGap,
                )
                .size(boxSize)
                .clip(RoundedCornerShape(1.dp))
                .background(if (isChecked) colors.accentPrimary else Color.Transparent)
                .border(
                    width = if (compact) 0.5.dp else 0.75.dp,
                    color = accent,
                    shape = RoundedCornerShape(1.dp),
                ),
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
