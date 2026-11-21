package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.editor.controller.MdEditorController
import io.github.ptitjes.lava.core.format.markdown.MarkdownCodec
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.editor.MdEditorView
import io.github.ptitjes.lava.ui.screens.tree.TreeDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownDocumentIcon
import io.github.ptitjes.lava.ui.screens.tree.TreeMarkdownLdDocumentIcon
import io.github.ptitjes.lava.ui.screens.workbench.CloseIcon
import io.github.ptitjes.lava.ui.screens.workbench.PinIcon
import io.github.ptitjes.lava.ui.screens.workbench.TearOffIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun IslandsEditorIsland(
    state: IslandsMockupState,
    scrollRequest: Pair<Int, Int>?,
    onSelectPrimaryTab: (String) -> Unit,
    onClosePrimaryTab: (String) -> Unit,
    onSelectSecondaryTab: (String) -> Unit,
    onCloseSecondaryTab: (String) -> Unit,
    onToggleSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controllers = rememberEditorControllers()

    IslandContainer(
        modifier = modifier.fillMaxSize(),
        backgroundColor = IslandsTokens.IslandSurface,
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            IslandsEditorPane(
                tabs = state.primaryTabs,
                activeTabId = state.activePrimaryTabId,
                controller = controllers.getValue(state.activePrimaryDocId),
                scrollRequest = scrollRequest,
                isSplitActive = state.isSplitView,
                showSplitAction = true,
                onSelectTab = onSelectPrimaryTab,
                onCloseTab = onClosePrimaryTab,
                onToggleSplit = onToggleSplit,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )

            if (state.isSplitView) {
                Box(
                    modifier =
                        Modifier.fillMaxHeight()
                            .width(IslandsTokens.SplitSeamWidth)
                            .background(IslandsTokens.SplitSeamColor),
                )
                IslandsEditorPane(
                    tabs = state.secondaryTabs,
                    activeTabId = state.activeSecondaryTabId,
                    controller = controllers.getValue(state.activeSecondaryDocId),
                    scrollRequest = null,
                    isSplitActive = true,
                    showSplitAction = false,
                    onSelectTab = onSelectSecondaryTab,
                    onCloseTab = onCloseSecondaryTab,
                    onToggleSplit = onToggleSplit,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun rememberEditorControllers(): Map<String, MdEditorController> = remember {
    listOf(
            IslandsSampleData.DOC_HQBD,
            IslandsSampleData.DOC_ARCH,
            IslandsSampleData.DOC_CRDT,
            IslandsSampleData.DOC_UNTITLED,
        )
        .associateWith { docId ->
            MdEditorController(
                MarkdownCodec.parse("preview-peer", IslandsSampleData.markdownForDoc(docId)),
            )
        }
}

@Composable
private fun IslandsEditorPane(
    tabs: List<MockTab>,
    activeTabId: String,
    controller: MdEditorController,
    scrollRequest: Pair<Int, Int>?,
    isSplitActive: Boolean,
    showSplitAction: Boolean,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onToggleSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(scrollRequest) {
        val target = scrollRequest ?: return@LaunchedEffect
        listState.animateScrollToItem(target.second)
    }

    Column(
        modifier = modifier.background(IslandsTokens.IslandSurface),
    ) {
        IslandsEditorTabBar(
            tabs = tabs,
            activeTabId = activeTabId,
            isSplitActive = isSplitActive,
            showSplitAction = showSplitAction,
            onSelectTab = onSelectTab,
            onCloseTab = onCloseTab,
            onToggleSplit = onToggleSplit,
        )

        Box(
            modifier =
                Modifier.fillMaxWidth().height(1.dp).background(IslandsTokens.HairlineDivider),
        )

        Column(
            modifier =
                Modifier.weight(1f).fillMaxWidth().background(IslandsTokens.EditorViewportSurface),
        ) {
            IslandsEditorFormattingBar(controller = controller)

            MdEditorView(
                controller = controller,
                listState = listState,
                showTopToolbar = false,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun IslandsEditorTabBar(
    tabs: List<MockTab>,
    activeTabId: String,
    isSplitActive: Boolean,
    showSplitAction: Boolean,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onToggleSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(IslandsTokens.TabStripHeight)
                .background(IslandsTokens.IslandSurface)
                .padding(horizontal = spacing.md, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier =
                Modifier.weight(1f)
                    .padding(end = spacing.xs)
                    .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            for (tab in tabs) {
                IslandsEditorTabPill(
                    tab = tab,
                    isActive = tab.id == activeTabId,
                    onSelect = { onSelectTab(tab.id) },
                    onClose = { onCloseTab(tab.id) },
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (showSplitAction) {
                IslandsIconAction(isActive = isSplitActive, onClick = onToggleSplit) { tint ->
                    IslandsPaneSplitIcon(tint = tint)
                }
            } else {
                IslandsIconAction(isActive = false, onClick = onToggleSplit) { tint ->
                    CloseIcon(tint = tint, size = 11.dp)
                }
            }
            IslandsIconAction(isActive = false, onClick = {}) { tint ->
                TearOffIcon(tint = tint, size = 13.dp)
            }
        }
    }
}

@Composable
private fun IslandsEditorTabPill(
    tab: MockTab,
    isActive: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(IslandsTokens.PillCornerRadius)
    val bg = tabPillBackground(isActive = isActive, isHovered = isHovered)
    val borderMod =
        if (isActive) Modifier.border(1.dp, IslandsTokens.TabActiveBorder, shape) else Modifier
    val titleColor = tabTitleColor(isActive = isActive, isModified = tab.isModified)

    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .clip(shape)
                .background(bg)
                .then(borderMod)
                .hoverable(interactionSource)
                .clickable(onClick = onSelect)
                .padding(horizontal = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        IslandsTabKindIcon(kind = tab.kind, isActive = isActive)
        LavaText(
            text = tab.title,
            style =
                typography.bodySmall.copy(
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                ),
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (tab.isPinned) {
            PinIcon(tint = IslandsTokens.AccentBlue, size = 11.dp)
        }
        if (isActive || isHovered) {
            Box(
                modifier =
                    Modifier.size(16.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                CloseIcon(tint = IslandsTokens.TextSecondary, size = 10.dp)
            }
        }
    }
}

private fun tabPillBackground(
    isActive: Boolean,
    isHovered: Boolean,
): Color =
    when {
        isActive -> IslandsTokens.TabActivePill
        isHovered -> IslandsTokens.TabHoverPill
        else -> Color.Transparent
    }

private fun tabTitleColor(
    isActive: Boolean,
    isModified: Boolean,
): Color =
    when {
        isActive -> IslandsTokens.TextPrimary
        isModified -> IslandsTokens.TextModified
        else -> IslandsTokens.TextSecondary
    }

@Composable
private fun IslandsTabKindIcon(
    kind: MockDocKind,
    isActive: Boolean,
) {
    when (kind) {
        MockDocKind.MARKDOWN_LD ->
            TreeMarkdownLdDocumentIcon(
                tint = if (isActive) IslandsTokens.AccentBlue else IslandsTokens.TextSecondary,
                size = 13.dp,
            )
        MockDocKind.MARKDOWN ->
            TreeMarkdownDocumentIcon(tint = IslandsTokens.TextSecondary, size = 13.dp)
        MockDocKind.PLAIN_TEXT -> TreeDocumentIcon(tint = IslandsTokens.TextSecondary, size = 13.dp)
    }
}

@Composable
private fun IslandsPaneSplitIcon(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(13.dp)) {
        val stroke = 1.3.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width / 2f, stroke),
            end = Offset(size.width / 2f, size.height - stroke),
            strokeWidth = stroke,
        )
    }
}
