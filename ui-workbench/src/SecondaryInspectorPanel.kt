package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.format.markdown.TocNode
import io.github.ptitjes.lava.core.format.markdown.buildTocTree
import io.github.ptitjes.lava.core.tree.BacklinkGroupState
import io.github.ptitjes.lava.core.tree.OutgoingReferenceKind
import io.github.ptitjes.lava.core.tree.OutgoingReferenceState
import io.github.ptitjes.lava.core.tree.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.tree.UnlinkedMentionItemState
import io.github.ptitjes.lava.ui.contracts.InspectorSection
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.ArrowForwardIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronDownIcon
import io.github.ptitjes.lava.ui.screens.workbench.ChevronRightIcon
import io.github.ptitjes.lava.ui.screens.workbench.ToolWindow
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun SecondaryInspectorPanel(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    val title =
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> "INFO"
            InspectorTab.OUTLINE -> "OUTLINE"
            InspectorTab.ROSTER -> "PEERS"
            InspectorTab.BACKLINKS -> "LINKS"
        }

    ToolWindow(
        width = state.inspectorWidthDp.dp,
        onClose = { state.eventSink(WorkbenchScreen.Event.ToggleInspector) },
        headerContent = {
            LavaText(
                text = title,
                style = typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = colors.textSecondary,
            )
        },
        modifier = modifier,
    ) {
        if (content != null) {
            content()
        } else {
            DefaultInspectorContent(state = state)
        }
    }
}

@Composable
private fun DefaultInspectorContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> MetadataInspectorContent(state = state)
            InspectorTab.OUTLINE -> OutlineInspectorContent(state = state)
            InspectorTab.ROSTER -> RosterInspectorContent(state = state)
            InspectorTab.BACKLINKS -> {
                BacklinksAndLinkedDataContent(state = state)
            }
        }
    }
}

@Composable
internal fun OutlineInspectorContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    onHeadingSelected: () -> Unit = {},
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaText(
            text = "DOCUMENT OUTLINE",
            style = typography.labelSmall,
            color = colors.textMuted,
            modifier = Modifier.padding(bottom = spacing.xs),
        )

        val nodes =
            if (state.tocTree.isNotEmpty()) {
                state.tocTree
            } else {
                buildTocTree(state.toc)
            }

        if (nodes.isNotEmpty()) {
            val activeBlockId = state.activeTocEntry?.blockId
            OutlineTocBranch(
                nodes = nodes,
                depth = 0,
                activeBlockId = activeBlockId,
                onSelectHeading = { blockId ->
                    state.eventSink(WorkbenchScreen.Event.RevealHeading(blockId))
                    onHeadingSelected()
                },
            )
        } else {
            val activeHeading = state.activeHeading
            if (activeHeading != null) {
                LavaText(
                    text = activeHeading,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                )
            } else {
                LavaText(
                    text = "No headings detected in current document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun OutlineTocBranch(
    nodes: List<TocNode>,
    depth: Int,
    activeBlockId: io.github.ptitjes.lava.core.text.base.BlockId?,
    onSelectHeading: (io.github.ptitjes.lava.core.text.base.BlockId) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val rowShape = RoundedCornerShape(4.dp)

    for (node in nodes) {
        val entry = node.entry
        val isActive = entry.blockId == activeBlockId
        val label = entry.title.ifBlank { "(Untitled heading)" }
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .clip(rowShape)
                    .background(if (isActive) colors.accentMuted else Color.Transparent)
                    .clickable { onSelectHeading(entry.blockId) }
                    .padding(
                        start = (8 + depth * 12).dp,
                        end = 8.dp,
                        top = 4.dp,
                        bottom = 4.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LavaText(
                text = "H${entry.level}",
                style = typography.labelSmall,
                color = if (isActive) colors.accentPrimary else colors.textMuted,
            )
            LavaText(
                text = label,
                style =
                    if (isActive) {
                        typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                    } else {
                        typography.bodySmall
                    },
                color = if (isActive) colors.accentPrimary else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (node.children.isNotEmpty()) {
            OutlineTocBranch(
                nodes = node.children,
                depth = depth + 1,
                activeBlockId = activeBlockId,
                onSelectHeading = onSelectHeading,
            )
        }
    }
}

@Composable
internal fun BacklinksAndLinkedDataContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        // Section 1: Incoming References (Backlinks)
        val totalBacklinks = state.incomingBacklinks.sumOf { it.items.size }
        val isBacklinksExpanded =
            state.expandedInspectorSections.contains(InspectorSection.INCOMING_BACKLINKS)

        InspectorSectionHeader(
            title = "INCOMING BACKLINKS",
            count = totalBacklinks,
            isCollapsed = !isBacklinksExpanded,
            onToggle = {
                state.eventSink(
                    WorkbenchScreen.Event.ToggleInspectorSection(
                        InspectorSection.INCOMING_BACKLINKS,
                    ),
                )
            },
        )

        if (isBacklinksExpanded) {
            if (state.incomingBacklinks.isEmpty()) {
                LavaText(
                    text = "No incoming backlinks discovered.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    for (group in state.incomingBacklinks) {
                        BacklinkGroupView(
                            group = group,
                            isCollapsed = false,
                            onToggle = {},
                            onSelectDoc = {
                                state.eventSink(
                                    WorkbenchScreen.Event.SelectDocument(
                                        rootId = state.activeRootId ?: "",
                                        docId = group.sourceDocId.value,
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }

        // Section 2: Outgoing References
        val isOutgoingExpanded =
            state.expandedInspectorSections.contains(InspectorSection.OUTGOING_REFERENCES)
        InspectorSectionHeader(
            title = "OUTGOING REFERENCES",
            count = state.outgoingReferences.size,
            isCollapsed = !isOutgoingExpanded,
            onToggle = {
                state.eventSink(
                    WorkbenchScreen.Event.ToggleInspectorSection(
                        InspectorSection.OUTGOING_REFERENCES,
                    ),
                )
            },
        )

        if (isOutgoingExpanded) {
            if (state.outgoingReferences.isEmpty()) {
                LavaText(
                    text = "No outgoing references detected.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    for (ref in state.outgoingReferences) {
                        OutgoingReferenceItemView(
                            ref = ref,
                            onSelect = {
                                if (
                                    ref.kind == OutgoingReferenceKind.DOCUMENT ||
                                        ref.kind == OutgoingReferenceKind.CANONICAL_URL
                                ) {
                                    state.eventSink(
                                        WorkbenchScreen.Event.SelectDocument(
                                            rootId = state.activeRootId ?: "",
                                            docId = ref.target.removePrefix("lava:doc:"),
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        // Section 3: Semantic Assertions (Linked Data Quads)
        val totalQuads = state.semanticAssertions.sumOf { it.assertions.size }
        val isQuadsExpanded =
            state.expandedInspectorSections.contains(InspectorSection.SEMANTIC_ASSERTIONS)
        InspectorSectionHeader(
            title = "LINKED DATA QUADS",
            count = totalQuads,
            isCollapsed = !isQuadsExpanded,
            onToggle = {
                state.eventSink(
                    WorkbenchScreen.Event.ToggleInspectorSection(
                        InspectorSection.SEMANTIC_ASSERTIONS,
                    ),
                )
            },
        )

        if (isQuadsExpanded) {
            if (state.semanticAssertions.isEmpty()) {
                LavaText(
                    text = "No semantic quad assertions in document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    for (group in state.semanticAssertions) {
                        SemanticAssertionGroupView(group = group)
                    }
                }
            }
        }

        // Section 4: Unlinked Mentions
        val isMentionsExpanded =
            state.expandedInspectorSections.contains(InspectorSection.UNLINKED_MENTIONS)
        InspectorSectionHeader(
            title = "UNLINKED MENTIONS",
            count = state.unlinkedMentions.size,
            isCollapsed = !isMentionsExpanded,
            onToggle = {
                state.eventSink(
                    WorkbenchScreen.Event.ToggleInspectorSection(
                        InspectorSection.UNLINKED_MENTIONS,
                    ),
                )
            },
        )

        if (isMentionsExpanded) {
            if (state.unlinkedMentions.isEmpty()) {
                LavaText(
                    text = "No unlinked mentions found.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    for (mention in state.unlinkedMentions) {
                        UnlinkedMentionItemView(
                            mention = mention,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorSectionHeader(
    title: String,
    count: Int,
    isCollapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            if (isCollapsed) {
                ChevronRightIcon(tint = colors.textMuted, size = 14.dp)
            } else {
                ChevronDownIcon(tint = colors.textMuted, size = 14.dp)
            }
            LavaText(
                text = title,
                style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.textMuted,
            )
        }
        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.xs, vertical = 2.dp),
        ) {
            LavaText(
                text = count.toString(),
                style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun BacklinkGroupView(
    group: BacklinkGroupState,
    isCollapsed: Boolean,
    onToggle: () -> Unit,
    onSelectDoc: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
                .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                if (isCollapsed) {
                    ChevronRightIcon(tint = colors.textMuted, size = 14.dp)
                } else {
                    ChevronDownIcon(tint = colors.textMuted, size = 14.dp)
                }
                LavaText(
                    text = group.sourceTitle,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            LavaText(
                text = "${group.items.size} match${if (group.items.size > 1) "es" else ""}",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }

        if (!isCollapsed) {
            Column(
                modifier = Modifier.padding(start = spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
            ) {
                for (item in group.items) {
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.surfaceElevated)
                                .clickable(onClick = onSelectDoc)
                                .padding(horizontal = spacing.sm, vertical = spacing.xs),
                    ) {
                        LavaText(
                            text = item.snippet,
                            style = typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OutgoingReferenceItemView(
    ref: OutgoingReferenceState,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceContainer)
                .clickable(onClick = onSelect)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            val badgeColor =
                when (ref.kind) {
                    OutgoingReferenceKind.DOCUMENT -> colors.accentPrimary
                    OutgoingReferenceKind.CANONICAL_URL -> colors.accentPrimary
                    OutgoingReferenceKind.ENTITY -> colors.pillSubjectBackground
                    OutgoingReferenceKind.WEB_LINK -> colors.accentMuted
                }
            Box(
                modifier = Modifier.size(6.dp).clip(CircleShape).background(badgeColor),
            )
            LavaText(
                text = ref.label,
                style = typography.bodySmall,
                color = colors.textPrimary,
            )
        }
        LavaText(
            text = ref.kind.name.lowercase().replace('_', ' '),
            style = typography.labelSmall,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun SemanticAssertionGroupView(
    group: SemanticAssertionGroupState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
                .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .background(colors.pillPredicateBackground)
                        .border(1.dp, colors.pillPredicateBorder, RoundedCornerShape(4.dp))
                        .padding(horizontal = spacing.xs, vertical = 2.dp),
            ) {
                LavaText(
                    text = group.predicateLabel,
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.pillPredicateForeground,
                )
            }
            LavaText(
                text = "(${group.assertions.size})",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }

        Column(
            modifier = Modifier.padding(start = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            for (assertion in group.assertions) {
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceElevated)
                            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Box(
                        modifier =
                            Modifier.clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (assertion.isSubject) colors.pillSubjectBackground
                                    else colors.surfaceContainer,
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        LavaText(
                            text = assertion.subjectLabel ?: assertion.subject,
                            style = typography.labelSmall,
                            color =
                                if (assertion.isSubject) colors.pillSubjectForeground
                                else colors.textPrimary,
                        )
                    }
                    ArrowForwardIcon(
                        tint = colors.textMuted,
                        size = 12.dp,
                    )
                    Box(
                        modifier =
                            Modifier.clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (!assertion.isSubject) colors.pillSubjectBackground
                                    else colors.surfaceContainer,
                                )
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        LavaText(
                            text = assertion.objectLabel ?: assertion.obj,
                            style = typography.labelSmall,
                            color =
                                if (!assertion.isSubject) colors.pillSubjectForeground
                                else colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UnlinkedMentionItemView(
    mention: UnlinkedMentionItemState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
                .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LavaText(
                text = mention.sourceTitle,
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            LavaText(
                text = "mention: \"${mention.matchedText}\"",
                style = typography.labelSmall,
                color = colors.accentPrimary,
            )
        }
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.surfaceElevated)
                    .padding(horizontal = spacing.sm, vertical = spacing.xs),
        ) {
            LavaText(
                text = mention.snippet,
                style = typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}
