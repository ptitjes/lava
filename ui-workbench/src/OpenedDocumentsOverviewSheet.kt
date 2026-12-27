@file:Suppress("LongMethod", "TooManyFunctions")

package io.github.ptitjes.lava.ui.workbench

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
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
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val CardContentBorderWidth = 4.dp
private val ActiveCardBorderWidth = 2.dp
private val CardHeaderHeight = 32.dp
private val CardInnerTopCornerRadius = 4.dp
private val CardInnerBottomCornerRadius =
    (LavaBottomSheetDefaults.CardCornerRadius - CardContentBorderWidth).coerceAtLeast(0.dp)
private val CardShape = RoundedCornerShape(LavaBottomSheetDefaults.CardCornerRadius)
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
private val PinButtonShape = RoundedCornerShape(PinButtonCornerRadius)
private val RemoveButtonShape = PinButtonShape
private val CompactSkeletonFractions = floatArrayOf(0.8f, 0.55f)
private val RegularSkeletonFractions = floatArrayOf(0.55f, 0.92f, 0.84f, 0.70f)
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

/** Saved scroll coordinates for a grid inside [OpenedDocumentsOverviewSheet]. */
internal data class OverviewScrollPosition(
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0,
)

/**
 * Retains grid scroll positions and last-revealed active document markers across sheet open/close
 * cycles and main-to-group grid navigation.
 */
@Stable
internal class OpenedDocumentsOverviewScrollState(
    initialMainGridPosition: OverviewScrollPosition = OverviewScrollPosition(),
) {
    public var mainGridPosition: OverviewScrollPosition by mutableStateOf(initialMainGridPosition)
        internal set

    internal var lastRevealedMainActiveTabId: String? = null
    internal var resetGeneration: Int = 0
        private set

    private val groupPositions: MutableMap<String, OverviewScrollPosition> = HashMap()
    private val lastRevealedGroupActiveTabIds: MutableMap<String, String?> = HashMap()

    public fun groupGridPosition(groupId: String): OverviewScrollPosition =
        groupPositions[groupId] ?: OverviewScrollPosition()

    public fun saveGroupGridPosition(groupId: String, position: OverviewScrollPosition) {
        groupPositions[groupId] = position
    }

    internal fun lastRevealedGroupActiveTabId(groupId: String): String? =
        lastRevealedGroupActiveTabIds[groupId]

    internal fun markGroupActiveTabRevealed(groupId: String, tabId: String?) {
        lastRevealedGroupActiveTabIds[groupId] = tabId
    }

    internal fun gridPosition(groupId: String?): OverviewScrollPosition =
        if (groupId != null) groupGridPosition(groupId) else mainGridPosition

    internal fun saveGridPosition(groupId: String?, position: OverviewScrollPosition) {
        if (groupId != null) {
            saveGroupGridPosition(groupId, position)
        } else {
            mainGridPosition = position
        }
    }

    internal fun lastRevealedActiveTabId(groupId: String?): String? =
        if (groupId != null) lastRevealedGroupActiveTabId(groupId) else lastRevealedMainActiveTabId

    internal fun markActiveTabRevealed(groupId: String?, tabId: String?) {
        if (groupId != null) {
            markGroupActiveTabRevealed(groupId, tabId)
        } else {
            lastRevealedMainActiveTabId = tabId
        }
    }

    internal fun clearGroup(groupId: String) {
        groupPositions.remove(groupId)
        lastRevealedGroupActiveTabIds.remove(groupId)
    }

    internal fun pruneGroups(validGroupIds: Set<String>) {
        groupPositions.keys.retainAll(validGroupIds)
        lastRevealedGroupActiveTabIds.keys.retainAll(validGroupIds)
    }

    public fun reset() {
        resetGeneration++
        mainGridPosition = OverviewScrollPosition()
        lastRevealedMainActiveTabId = null
        groupPositions.clear()
        lastRevealedGroupActiveTabIds.clear()
    }
}

/**
 * Modal bottom sheet presenting a 2-column grid overview of all opened documents with
 * Firefox-for-Android-style document grouping, content thumbnails, long-press drag-to-group and
 * drag-to-reorder gestures, and swipe-to-close gestures.
 */
@Composable
internal fun OpenedDocumentsOverviewSheet(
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
    scrollState: OpenedDocumentsOverviewScrollState = remember {
        OpenedDocumentsOverviewScrollState()
    },
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val thumbnailCache = rememberThumbnailCache()
    val thumbnailTextMeasurer = rememberThumbnailTextMeasurer()

    var expandedGroupId by remember { mutableStateOf<String?>(null) }
    var isNewDocSheetOpen by remember { mutableStateOf(false) }
    var isDraggingCard by remember { mutableStateOf(false) }
    var pendingGroupTabs by remember { mutableStateOf<List<EditorTab>?>(null) }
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

    LaunchedEffect(scrollState, activeGroups) {
        scrollState.pruneGroups(activeGroups.map { it.id }.toSet())
    }

    LavaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetGesturesEnabled = !isDraggingCard,
        modifier = modifier.semantics { contentDescription = "Opened Documents Overview" },
    ) {
        CompositionLocalProvider(
            LocalThumbnailCache provides thumbnailCache,
            LocalThumbnailTextMeasurer provides thumbnailTextMeasurer,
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
                        scrollState.clearGroup(groupId)
                        if (expandedGroupId == groupId) expandedGroupId = null
                    },
                    onCreateGroup = {
                        val seedTab = currentActiveTab ?: ungroupedTabs.firstOrNull()
                        if (seedTab != null) {
                            pendingGroupTabs = listOf(seedTab)
                        }
                    },
                    onCloseAll = {
                        scrollState.reset()
                        onCloseAllTabs()
                    },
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
                    scrollState = scrollState,
                    documentPreviews = documentPreviews,
                    onSelectTab = onSelectTab,
                    onCloseTab = onCloseTab,
                    onCloseGroup = { group, groupTabs ->
                        onTabGroupsChange(tabGroups.filterNot { it.id == group.id })
                        scrollState.clearGroup(group.id)
                        if (expandedGroupId == group.id) expandedGroupId = null
                        groupTabs.forEach(onCloseTab)
                    },
                    onTogglePinTab = onTogglePinTab,
                    onOpenGroup = { expandedGroupId = it },
                    onRequestCreateGroup = { targetTab, draggedTab ->
                        pendingGroupTabs = listOf(targetTab, draggedTab)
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
                        if (updated.none { it.id == groupId }) {
                            scrollState.clearGroup(groupId)
                            expandedGroupId = null
                        }
                    },
                    onDraggingChange = { isDraggingCard = it },
                )
            }
        }
    }

    pendingGroupTabs
        ?.takeIf { it.isNotEmpty() }
        ?.let { tabsToGroup ->
            val defaultColorIndex = activeGroups.size % GroupColorPresets.size
            val targetTab = tabsToGroup.first()
            val draggedTab = tabsToGroup.getOrNull(1)
            CreateGroupNameDialog(
                defaultName = "Group ${activeGroups.size + 1}",
                defaultColorIndex = defaultColorIndex,
                tabTitles = tabsToGroup.map { it.title },
                onDismiss = { pendingGroupTabs = null },
                onConfirm = { name, colorSelection ->
                    val updatedGroups =
                        createGroupForTabs(
                            tabGroups = tabGroups,
                            tabIds = tabsToGroup.map { it.id },
                            name = name,
                            color = colorSelection,
                        )
                    onTabGroupsChange(updatedGroups)
                    updatedGroups.lastOrNull()?.let { createdGroup ->
                        updateItemOrder(
                            replaceTabWithGroupInOrder(
                                currentOrder = orderedItems.map { it.key },
                                targetTabId = targetTab.id,
                                draggedTabId = draggedTab?.id,
                                newGroupId = createdGroup.id,
                            ),
                        )
                    }
                    pendingGroupTabs = null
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

@Composable
private fun rememberOverviewGridState(
    scrollState: OpenedDocumentsOverviewScrollState,
    items: List<OverviewGridItem>,
    currentActiveTabId: String?,
    groupId: String? = null,
): LazyGridState {
    val initialPosition = remember(scrollState, groupId) { scrollState.gridPosition(groupId) }
    val initialResetGeneration = remember(scrollState, groupId) { scrollState.resetGeneration }
    val gridState =
        rememberLazyGridState(
            initialFirstVisibleItemIndex = initialPosition.firstVisibleItemIndex,
            initialFirstVisibleItemScrollOffset = initialPosition.firstVisibleItemScrollOffset,
        )
    DisposableEffect(scrollState, groupId) {
        onDispose {
            if (scrollState.resetGeneration == initialResetGeneration) {
                scrollState.saveGridPosition(
                    groupId,
                    OverviewScrollPosition(
                        firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                    ),
                )
            }
        }
    }
    LaunchedEffect(scrollState, groupId, currentActiveTabId, items) {
        if (currentActiveTabId == null) return@LaunchedEffect
        if (scrollState.lastRevealedActiveTabId(groupId) == currentActiveTabId) {
            return@LaunchedEffect
        }
        val targetIndex = findActiveGridItemIndex(items, currentActiveTabId)
        if (targetIndex < 0) return@LaunchedEffect
        revealGridItemIfNeeded(gridState, targetIndex)
        scrollState.markActiveTabRevealed(groupId, currentActiveTabId)
        scrollState.saveGridPosition(
            groupId,
            OverviewScrollPosition(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
            ),
        )
    }
    return gridState
}

private fun findActiveGridItemIndex(
    items: List<OverviewGridItem>,
    activeTabId: String?,
): Int {
    if (activeTabId == null) return -1
    return items.indexOfFirst { item ->
        when (item) {
            is OverviewGridItem.Document -> item.tab.id == activeTabId
            is OverviewGridItem.Group -> activeTabId in item.group.tabIds
        }
    }
}

private suspend fun revealGridItemIfNeeded(
    gridState: LazyGridState,
    targetIndex: Int,
) {
    if (targetIndex < 0) return
    if (gridState.layoutInfo.visibleItemsInfo.isEmpty()) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
    }
    val layoutInfo = gridState.layoutInfo
    val visibleStart = layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding
    val visibleEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
    val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
    if (visibleItem == null) {
        gridState.scrollToItem(targetIndex)
    } else {
        val itemStart = visibleItem.offset.y
        val itemEnd = itemStart + visibleItem.size.height
        when {
            itemStart < visibleStart -> gridState.scrollToItem(targetIndex)
            itemEnd > visibleEnd -> {
                val delta = minOf(itemEnd - visibleEnd, itemStart - visibleStart)
                if (delta > 0) gridState.scrollBy(delta.toFloat())
            }
        }
    }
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
    draggedTabId: String? = null,
    newGroupId: String,
): List<String> {
    val targetKey = tabGridKey(targetTabId)
    val draggedKey = draggedTabId?.let(::tabGridKey)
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

private fun createGroupForTabs(
    tabGroups: List<DocumentTabGroup>,
    tabIds: List<String>,
    name: String,
    color: GroupColorSelection? = null,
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
            color = color ?: GroupColorSelection.Preset((suffix - 1) % GroupColorPresets.size),
            tabIds = distinctIds,
        )
}

@Composable
private fun CreateGroupNameDialog(
    defaultName: String,
    defaultColorIndex: Int,
    tabTitles: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, GroupColorSelection) -> Unit,
) {
    val spacing = LavaTheme.spacing
    val nameState = rememberTextFieldState(initialText = defaultName)
    var colorSelection by
        rememberSaveable(stateSaver = GroupColorSelectionSaver) {
            mutableStateOf<GroupColorSelection>(
                GroupColorSelection.Preset(defaultColorIndex % GroupColorPresets.size),
            )
        }
    val trimmedName = nameState.text.toString().trim()
    val subtitle =
        when (tabTitles.size) {
            0 -> null
            1 -> "Group \"${tabTitles.first()}\""
            else -> "Group \"${tabTitles[0]}\" and \"${tabTitles[1]}\""
        }

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Create Group",
        subtitle = subtitle,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            LavaTextField(
                state = nameState,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { LavaText(text = "Group name") },
                singleLine = true,
                onKeyboardAction = {
                    val value = nameState.text.toString().trim()
                    if (value.isNotEmpty()) {
                        onConfirm(value, colorSelection)
                    }
                },
            )
            GroupColorPicker(
                selection = colorSelection,
                onSelectionChange = { colorSelection = it },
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
                    onClick = { onConfirm(trimmedName, colorSelection) },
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
    scrollState: OpenedDocumentsOverviewScrollState,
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
            key(expandedGroup.id) {
                ExpandedGroupGrid(
                    groupId = expandedGroup.id,
                    items = groupItems,
                    currentActiveTabId = currentActiveTabId,
                    scrollState = scrollState,
                    documentPreviews = documentPreviews,
                    onSelectTab = onSelectTab,
                    onCloseTab = onCloseTab,
                    onTogglePinTab = onTogglePinTab,
                    onReorderGroupTab = { sourceTabId, insertIndex ->
                        onReorderGroupTab(expandedGroup.id, sourceTabId, insertIndex)
                    },
                    onRemoveTabFromGroup = { tabId ->
                        onRemoveTabFromGroup(expandedGroup.id, tabId)
                    },
                    onDraggingChange = onDraggingChange,
                )
            }
        }
        else -> {
            MainOverviewGrid(
                items = orderedItems,
                currentActiveTabId = currentActiveTabId,
                scrollState = scrollState,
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
    scrollState: OpenedDocumentsOverviewScrollState,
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

    val gridState =
        rememberOverviewGridState(
            scrollState = scrollState,
            items = items,
            currentActiveTabId = currentActiveTabId,
            groupId = groupId,
        )
    var pendingScrollRestore by remember(groupId) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(items) {
        val restore = pendingScrollRestore ?: return@LaunchedEffect
        pendingScrollRestore = null
        gridState.scrollToItem(restore.first, restore.second)
    }

    var containerCoordinates by remember(groupId) { mutableStateOf<LayoutCoordinates?>(null) }
    val cardBounds = remember(groupId) { HashMap<String, Rect>() }
    val cardSizes = remember(groupId) { HashMap<String, IntSize>() }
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
                if (containerCoordinates !== coords) {
                    containerCoordinates = coords
                }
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
    scrollState: OpenedDocumentsOverviewScrollState,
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

    val gridState =
        rememberOverviewGridState(
            scrollState = scrollState,
            items = items,
            currentActiveTabId = currentActiveTabId,
        )
    var pendingScrollRestore by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(items) {
        val restore = pendingScrollRestore ?: return@LaunchedEffect
        pendingScrollRestore = null
        gridState.scrollToItem(restore.first, restore.second)
    }

    var containerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val cardBounds = remember { HashMap<String, Rect>() }
    val cardSizes = remember { HashMap<String, IntSize>() }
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
                if (containerCoordinates !== coords) {
                    containerCoordinates = coords
                }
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
    val itemCoordinates = remember { LayoutCoordinatesRef() }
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
                        itemCoordinates.value = coords
                        if (coords.isAttached) {
                            cardBounds[itemKey] = coords.boundsInRoot()
                            cardSizes[itemKey] = coords.size
                        }
                    }
                    .graphicsLayer { alpha = if (isDraggedSource) DRAGGED_SOURCE_ALPHA else 1f }
                    .pointerInput(itemKey) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { startOffset ->
                                val coords = itemCoordinates.value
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
                                val coords = itemCoordinates.value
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

private class LayoutCoordinatesRef(var value: LayoutCoordinates? = null)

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
                        .clip(CardShape)
                        .background(colors.error.copy(alpha = 0.14f + 0.18f * progress), CardShape)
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
    val headerColor = group.color.resolveColor()
    val headerTextColor = contrastingHeaderTextColor(headerColor)
    val borderModifier =
        when {
            isDropTarget -> Modifier.border(DropTargetBorderWidth, colors.accentPrimary, CardShape)
            containsActive ->
                Modifier.border(ActiveCardBorderWidth, colors.accentPrimary, CardShape)
            else -> Modifier
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(LavaBottomSheetDefaults.cardColor, CardShape)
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
                color = headerTextColor,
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
                                            docId = tab.docId.value,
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

    val borderModifier =
        when {
            isDropTarget -> Modifier.border(DropTargetBorderWidth, colors.accentPrimary, CardShape)
            isActive -> Modifier.border(ActiveCardBorderWidth, colors.accentPrimary, CardShape)
            else -> Modifier
        }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(CardShape)
                .background(LavaBottomSheetDefaults.cardColor, CardShape)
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
                        .clip(PinButtonShape)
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
                docId = tab.docId.value,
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
                            .clip(RemoveButtonShape)
                            .background(colors.surfaceElevated.copy(alpha = 0.92f))
                            .border(1.dp, colors.borderSubtle, RemoveButtonShape)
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

@Composable
private fun rememberThumbnailCache(): ThumbnailDocumentCache =
    LocalThumbnailCache.current ?: remember { ThumbnailDocumentCache() }

@Composable
private fun rememberThumbnailTextMeasurer(): androidx.compose.ui.text.TextMeasurer =
    LocalThumbnailTextMeasurer.current
        ?: rememberTextMeasurer(cacheSize = DEFAULT_THUMBNAIL_TEXT_MEASURER_CACHE_SIZE)

private class LocalThumbnailBitmapRef(
    var spec: ThumbnailBitmapSpec? = null,
    var palette: ThumbnailStylePalette? = null,
    var bitmap: ImageBitmap? = null,
) {
    fun getIfMatches(
        spec: ThumbnailBitmapSpec,
        palette: ThumbnailStylePalette,
    ): ImageBitmap? = bitmap?.takeIf {
        this.palette === palette && this.spec?.matches(spec) == true
    }

    fun store(
        spec: ThumbnailBitmapSpec,
        palette: ThumbnailStylePalette,
        bitmap: ImageBitmap,
    ) {
        this.spec = spec
        this.palette = palette
        this.bitmap = bitmap
    }
}

private fun resolveOrRenderThumbnailBitmap(
    localBitmapRef: LocalThumbnailBitmapRef,
    thumbnailCache: ThumbnailDocumentCache,
    docId: String?,
    preparedDocument: PreparedThumbnailDocument,
    palette: ThumbnailStylePalette,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    widthPx: Int,
    heightPx: Int,
    density: androidx.compose.ui.unit.Density,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    compact: Boolean,
): ImageBitmap {
    thumbnailCache.bitmapCache.recordCardSize(
        compact = compact,
        widthPx = widthPx,
        heightPx = heightPx,
    )
    val spec =
        ThumbnailBitmapSpec(
            prepared = preparedDocument,
            widthPx = widthPx,
            heightPx = heightPx,
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            compact = compact,
        )
    localBitmapRef.getIfMatches(spec = spec, palette = palette)?.let {
        return it
    }

    val key = docId?.let { id -> ThumbnailBitmapKey(docId = id, spec = spec) }
    val resolved =
        key?.let(thumbnailCache.bitmapCache::get)
            ?: renderThumbnailBitmap(
                    blocks = preparedDocument.blocks,
                    palette = palette,
                    textMeasurer = textMeasurer,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    density = density,
                    layoutDirection = layoutDirection,
                )
                .bitmap
                .also { rendered ->
                    if (key != null) {
                        thumbnailCache.bitmapCache.put(key, rendered)
                    }
                }
    localBitmapRef.store(spec = spec, palette = palette, bitmap = resolved)
    return resolved
}

@Composable
private fun DocumentContentThumbnail(
    previewText: String?,
    isPreview: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    docId: String? = null,
    docTypeId: String? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val thumbnailCache = rememberThumbnailCache()
    val textMeasurer = rememberThumbnailTextMeasurer()
    val palette =
        remember(thumbnailCache, colors, typography, compact) {
            thumbnailCache.getStylePalette(
                colors = colors,
                typography = typography,
                compact = compact,
            )
        }

    val preparedDocument =
        remember(thumbnailCache, docId, previewText, docTypeId, colors, typography) {
            if (previewText.isNullOrBlank()) {
                null
            } else {
                thumbnailCache.getOrComputePrepared(
                    docId = docId,
                    previewText = previewText,
                    docTypeId = docTypeId,
                    colors = colors,
                    typography = typography,
                )
            }
        }

    if (preparedDocument == null || preparedDocument.blocks.isEmpty()) {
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
            ThumbnailSkeletonLines(palette = palette, modifier = modifier)
        }
        return
    }

    val localBitmapRef = remember { LocalThumbnailBitmapRef() }
    Spacer(
        modifier =
            modifier.clipToBounds().drawBehind {
                val widthPx = size.width.roundToInt()
                val heightPx = size.height.roundToInt()
                if (widthPx <= 0 || heightPx <= 0) return@drawBehind
                val bitmap =
                    resolveOrRenderThumbnailBitmap(
                        localBitmapRef = localBitmapRef,
                        thumbnailCache = thumbnailCache,
                        docId = docId,
                        preparedDocument = preparedDocument,
                        palette = palette,
                        textMeasurer = textMeasurer,
                        widthPx = widthPx,
                        heightPx = heightPx,
                        density = this,
                        layoutDirection = layoutDirection,
                        compact = compact,
                    )
                drawImage(bitmap)
            },
    )
}

@Composable
private fun ThumbnailSkeletonLines(
    palette: ThumbnailStylePalette,
    modifier: Modifier = Modifier,
) {
    val fractions = if (palette.compact) CompactSkeletonFractions else RegularSkeletonFractions

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(palette.skeletonSpacing),
    ) {
        for (fraction in fractions) {
            Box(
                modifier =
                    Modifier.fillMaxWidth(fraction)
                        .height(palette.skeletonBarHeight)
                        .clip(palette.skeletonShape)
                        .background(palette.skeletonBarColor),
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
