package io.github.ptitjes.lava.ui.screens.workbench.islands

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.InspectorTab
import io.github.ptitjes.lava.ui.theme.CollaboratorThemeColors
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun IslandsRightPanel(
    state: IslandsMockupState,
    onSelectTab: (InspectorTab) -> Unit,
    onSelectHeading: (Int, Int) -> Unit,
    onHidePanel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    val title = inspectorTabTitle(state.activeInspectorTab)

    IslandContainer(
        modifier = modifier.fillMaxHeight().width(IslandsTokens.RightIslandWidth),
    ) {
        IslandsPanelHeader(
            title = title,
            onClose = onHidePanel,
        )

        IslandsInspectorTabStrip(
            activeTab = state.activeInspectorTab,
            onSelectTab = onSelectTab,
        )

        Column(
            modifier =
                Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = spacing.md, vertical = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            when (state.activeInspectorTab) {
                InspectorTab.OUTLINE ->
                    IslandsOutlineContent(
                        docId = state.activePrimaryDocId,
                        selectedIndex = state.selectedOutlineIndex,
                        onSelectHeading = onSelectHeading,
                    )
                InspectorTab.METADATA -> IslandsMetadataContent(docId = state.activePrimaryDocId)
                InspectorTab.ROSTER -> IslandsRosterContent()
                InspectorTab.BACKLINKS -> IslandsLinksContent()
            }
        }
    }
}

private fun inspectorTabTitle(tab: InspectorTab): String =
    when (tab) {
        InspectorTab.METADATA -> "Info"
        InspectorTab.OUTLINE -> "Outline"
        InspectorTab.ROSTER -> "Peers"
        InspectorTab.BACKLINKS -> "Links"
    }

@Composable
private fun IslandsInspectorTabStrip(
    activeTab: InspectorTab,
    onSelectTab: (InspectorTab) -> Unit,
) {
    val spacing = LavaTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.md, vertical = spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        InspectorTab.entries.forEach { tab ->
            val isSelected = tab == activeTab
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                        .background(
                            if (isSelected) IslandsTokens.ToolbarPillSurface else Color.Transparent,
                        )
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = spacing.sm, vertical = 3.dp),
            ) {
                LavaText(
                    text = inspectorTabTitle(tab),
                    style =
                        LavaTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                    color = if (isSelected) IslandsTokens.TextPrimary else IslandsTokens.TextMuted,
                )
            }
        }
    }
}

@Composable
internal fun IslandsInspectorCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LavaTheme.spacing
    val shape = RoundedCornerShape(IslandsTokens.CardCornerRadius)
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(IslandsTokens.InnerCardSurface)
                .border(1.dp, IslandsTokens.InnerCardBorder, shape)
                .then(clickMod)
                .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
        content = content,
    )
}

@Composable
private fun IslandsOutlineContent(
    docId: String,
    selectedIndex: Int,
    onSelectHeading: (Int, Int) -> Unit,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val headings = IslandsSampleData.outlineForDoc(docId)

    IslandsInspectorCard {
        LavaText(
            text = "DOCUMENT OUTLINE",
            style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
            color = IslandsTokens.TextMuted,
        )
        Spacer(modifier = Modifier.height(spacing.xxs))
        headings.forEachIndexed { index, heading ->
            val isSelected = index == selectedIndex
            val indentDp = ((heading.level - 1) * 10 + 6).dp
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(IslandsTokens.SmallCornerRadius))
                        .background(
                            if (isSelected) IslandsTokens.TreeSelectedPill else Color.Transparent,
                        )
                        .clickable { onSelectHeading(index, heading.blockIndex) }
                        .padding(start = indentDp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                LavaText(
                    text = "H${heading.level}",
                    style =
                        typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                    color =
                        if (isSelected) IslandsTokens.TextSelected else IslandsTokens.AccentBlue,
                )
                LavaText(
                    text = heading.title,
                    style =
                        typography.bodySmall.copy(
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        ),
                    color =
                        if (isSelected) IslandsTokens.TextSelected else IslandsTokens.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun IslandsMetadataContent(docId: String) {
    val typography = LavaTheme.typography
    val rows =
        listOf(
            "Document ID" to docId,
            "Workspace Root" to "MainWorkspace",
            "Format" to "MD-LD CRDT",
            "Sync Topology" to "DirectP2P",
            "Lamport Epoch" to "L: 1587",
            "Word Count" to "237 words",
        )
    IslandsInspectorCard {
        LavaText(
            text = "DOCUMENT PROPERTIES",
            style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
            color = IslandsTokens.TextMuted,
        )
        rows.forEach { (label, value) ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LavaText(
                    text = label,
                    style = typography.labelSmall,
                    color = IslandsTokens.TextSecondary,
                )
                LavaText(
                    text = value,
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = IslandsTokens.TextPrimary,
                )
            }
        }
    }
}

@Composable
private fun IslandsRosterContent() {
    IslandsSampleData.collaborators.forEach { peer ->
        IslandsPeerCard(peer = peer)
    }
}

@Composable
private fun IslandsPeerCard(peer: MockCollaborator) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val colors = LavaTheme.colors
    val peerColor = CollaboratorThemeColors.colorForSlot(peer.colorSlot, isDark = true)
    val dotColor = if (peer.status == "Idle") colors.warning else colors.syncConnected

    IslandsInspectorCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Box(
                    modifier = Modifier.size(24.dp).clip(CircleShape).background(peerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    LavaText(
                        text = peer.initials,
                        style =
                            typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                            ),
                        color = Color.White,
                    )
                }
                Column {
                    LavaText(
                        text = peer.name,
                        style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = IslandsTokens.TextPrimary,
                    )
                    LavaText(
                        text = peer.device,
                        style = typography.labelSmall,
                        color = IslandsTokens.TextMuted,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                LavaText(
                    text = if (peer.isLocal) "Local" else "${peer.status} · ${peer.pingMs}ms",
                    style = typography.labelSmall,
                    color = IslandsTokens.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun IslandsLinksContent() {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    IslandsInspectorCard {
        LavaText(
            text = "LINKED DATA ASSERTIONS",
            style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
            color = IslandsTokens.TextMuted,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            SemanticPill(
                "lava:HQBD-9000",
                colors.pillSubjectBackground,
                colors.pillSubjectForeground,
                colors.pillSubjectBorder,
            )
            SemanticPill(
                "rdf:type",
                colors.pillPredicateBackground,
                colors.pillPredicateForeground,
                colors.pillPredicateBorder,
            )
            SemanticPill(
                "Appliance",
                colors.pillClassBackground,
                colors.pillClassForeground,
                colors.pillClassBorder,
            )
        }
    }

    IslandsInspectorCard {
        LavaText(
            text = "INCOMING BACKLINKS (1)",
            style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp),
            color = IslandsTokens.TextMuted,
        )
        LavaText(
            text = "services-architecture.md",
            style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = IslandsTokens.AccentBlue,
        )
        LavaText(
            text = "References HQBD 9000 XT as Stage 2 rich-text test fixture.",
            style = typography.labelSmall,
            color = IslandsTokens.TextSecondary,
        )
    }
}

@Composable
private fun SemanticPill(
    label: String,
    bg: Color,
    fg: Color,
    border: Color,
) {
    val shape = RoundedCornerShape(4.dp)
    Box(
        modifier =
            Modifier.clip(shape)
                .background(bg)
                .border(1.dp, border, shape)
                .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        LavaText(
            text = label,
            style =
                LavaTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                ),
            color = fg,
        )
    }
}
