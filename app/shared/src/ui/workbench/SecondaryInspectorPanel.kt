package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.circuit.InspectorSection
import io.github.ptitjes.lava.core.circuit.InspectorTab
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.core.repository.BacklinkGroupState
import io.github.ptitjes.lava.core.repository.BacklinkItemState
import io.github.ptitjes.lava.core.repository.OutgoingReferenceKind
import io.github.ptitjes.lava.core.repository.OutgoingReferenceState
import io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState
import io.github.ptitjes.lava.theme.LavaTheme

@Composable
public fun SecondaryInspectorPanel(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = modifier
            .fillMaxHeight()
            .width(state.inspectorWidthDp.dp)
            .background(colors.surfaceSidebar)
    ) {
        // Draggable Splitter Handle on left edge
        DraggableSplitter(
            onDelta = { delta ->
                // Dragging left increases width, dragging right decreases width
                val newWidth = state.inspectorWidthDp - delta
                state.eventSink(WorkbenchUiEvent.SetInspectorWidth(newWidth))
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            // Header with tabs and close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .padding(horizontal = spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Tab selectors
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
                ) {
                    InspectorTabButton(
                        label = "Info",
                        isSelected = state.activeInspectorTab == InspectorTab.METADATA,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.METADATA)) }
                    )
                    InspectorTabButton(
                        label = "Outline",
                        isSelected = state.activeInspectorTab == InspectorTab.OUTLINE,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.OUTLINE)) }
                    )
                    InspectorTabButton(
                        label = "Peers",
                        isSelected = state.activeInspectorTab == InspectorTab.ROSTER,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.ROSTER)) }
                    )
                    InspectorTabButton(
                        label = "Links",
                        isSelected = state.activeInspectorTab == InspectorTab.BACKLINKS,
                        onClick = { state.eventSink(WorkbenchUiEvent.SelectInspectorTab(InspectorTab.BACKLINKS)) }
                    )
                }

                // Close Button
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { state.eventSink(WorkbenchUiEvent.ToggleInspector) }
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CloseIcon(tint = colors.textMuted, size = 12.dp)
                }
            }

            // Body
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (content != null) {
                    content()
                } else {
                    DefaultInspectorContent(state = state)
                }
            }
        }
    }
}

@Composable
private fun InspectorTabButton(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSelected) colors.surfaceElevated else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = spacing.sm, vertical = spacing.xxs),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = typography.labelSmall.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (isSelected) colors.textPrimary else colors.textMuted,
        )
    }
}

@Composable
private fun DefaultInspectorContent(
    state: WorkbenchUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> {
                Text(
                    text = "DOCUMENT METADATA",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                InspectorItem(label = "Root ID", value = state.activeRootId ?: "None")
                InspectorItem(label = "Document ID", value = state.activeDocId ?: "None")
                InspectorItem(label = "Lamport Epoch", value = "L: ${state.lamportEpoch}")
                InspectorItem(label = "Word Count", value = "${state.wordCount} words")
                state.cursorPosition?.let { cursor ->
                    InspectorItem(
                        label = "Cursor Offset",
                        value = "Ln ${cursor.line}, Col ${cursor.column} (${cursor.offset})"
                    )
                }
            }
            InspectorTab.OUTLINE -> {
                Text(
                    text = "DOCUMENT OUTLINE",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = "No headings detected in current document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            InspectorTab.ROSTER -> {
                Text(
                    text = "ACTIVE COLLABORATORS (${state.collaboratorCount})",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceContainer)
                        .padding(spacing.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(colors.syncConnected)
                    )
                    Text(
                        text = "Local User (You)",
                        style = typography.bodySmall,
                        color = colors.textPrimary,
                    )
                }
            }
            InspectorTab.BACKLINKS -> {
                BacklinksAndLinkedDataContent(state = state)
            }
        }
    }
}

@Composable
public fun BacklinksAndLinkedDataContent(
    state: WorkbenchUiState,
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
        val totalBacklinks = state.backlinkGroups.sumOf { it.items.size }
        val isBacklinksCollapsed = state.collapsedInspectorSections.contains(InspectorSection.INCOMING_BACKLINKS)

        InspectorSectionHeader(
            title = "INCOMING BACKLINKS",
            count = totalBacklinks,
            isCollapsed = isBacklinksCollapsed,
            onToggle = { state.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.INCOMING_BACKLINKS)) },
        )

        if (!isBacklinksCollapsed) {
            if (state.backlinkGroups.isEmpty()) {
                Text(
                    text = "No incoming backlinks discovered.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    for (group in state.backlinkGroups) {
                        val isGroupCollapsed = state.collapsedBacklinkDocIds.contains(group.sourceDocId)
                        BacklinkGroupView(
                            group = group,
                            isCollapsed = isGroupCollapsed,
                            onToggle = { state.eventSink(WorkbenchUiEvent.ToggleBacklinkGroup(group.sourceDocId)) },
                            onSelectDoc = {
                                state.eventSink(
                                    WorkbenchUiEvent.SelectDocument(
                                        rootId = state.activeRootId ?: "",
                                        docId = group.sourceDocId
                                    )
                                )
                            },
                        )
                    }
                }
            }
        }

        // Section 2: Outgoing References
        val isOutgoingCollapsed = state.collapsedInspectorSections.contains(InspectorSection.OUTGOING_REFERENCES)
        InspectorSectionHeader(
            title = "OUTGOING REFERENCES",
            count = state.outgoingReferences.size,
            isCollapsed = isOutgoingCollapsed,
            onToggle = { state.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.OUTGOING_REFERENCES)) },
        )

        if (!isOutgoingCollapsed) {
            if (state.outgoingReferences.isEmpty()) {
                Text(
                    text = "No outgoing references in current document.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                    for (ref in state.outgoingReferences) {
                        OutgoingReferenceItemView(
                            ref = ref,
                            onSelect = {
                                if (ref.kind == OutgoingReferenceKind.DOCUMENT || ref.kind == OutgoingReferenceKind.CANONICAL_URL) {
                                    val cleanDocId = ref.target.removePrefix("lava:doc:")
                                    state.eventSink(
                                        WorkbenchUiEvent.SelectDocument(
                                            rootId = state.activeRootId ?: "",
                                            docId = cleanDocId
                                        )
                                    )
                                } else {
                                    state.eventSink(WorkbenchUiEvent.SetStatus("Reference: ${ref.target}"))
                                }
                            }
                        )
                    }
                }
            }
        }

        // Section 3: Semantic Assertions by Predicate
        val totalQuads = state.semanticAssertions.sumOf { it.assertions.size }
        val isSemanticCollapsed = state.collapsedInspectorSections.contains(InspectorSection.SEMANTIC_ASSERTIONS)
        InspectorSectionHeader(
            title = "SEMANTIC ASSERTIONS",
            count = totalQuads,
            isCollapsed = isSemanticCollapsed,
            onToggle = { state.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.SEMANTIC_ASSERTIONS)) },
        )

        if (!isSemanticCollapsed) {
            if (state.semanticAssertions.isEmpty()) {
                Text(
                    text = "No RDF semantic assertions found.",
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

        // Section 4: Unlinked Mentions (Fuzzy Mentions)
        val isUnlinkedCollapsed = state.collapsedInspectorSections.contains(InspectorSection.UNLINKED_MENTIONS)
        InspectorSectionHeader(
            title = "UNLINKED MENTIONS",
            count = state.unlinkedMentions.size,
            isCollapsed = isUnlinkedCollapsed,
            onToggle = { state.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.UNLINKED_MENTIONS)) },
        )

        if (!isUnlinkedCollapsed) {
            if (state.unlinkedMentions.isEmpty()) {
                Text(
                    text = "No unlinked mentions found across workspace.",
                    style = typography.bodySmall,
                    color = colors.textSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    for (mention in state.unlinkedMentions) {
                        UnlinkedMentionItemView(
                            mention = mention,
                            targetDocId = state.activeDocId ?: "",
                            onLink = { targetId ->
                                state.eventSink(WorkbenchUiEvent.ConvertUnlinkedMentionToLink(mention, targetId))
                            },
                            onConvertEntity = { entityIri ->
                                state.eventSink(WorkbenchUiEvent.ConvertUnlinkedMentionToEntity(mention, entityIri))
                            },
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
        modifier = modifier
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
            Text(
                text = if (isCollapsed) "▶" else "▼",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
            Text(
                text = title,
                style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.textMuted,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainer)
                .padding(horizontal = spacing.xs, vertical = 2.dp)
        ) {
            Text(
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
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(6.dp))
            .padding(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                Text(
                    text = if (isCollapsed) "▶" else "▼",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Text(
                    text = group.sourceTitle,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                )
            }
            Text(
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceElevated)
                            .clickable(onClick = onSelectDoc)
                            .padding(spacing.xs)
                    ) {
                        Column {
                            if (item.line > 1) {
                                Text(
                                    text = "Line ${item.line}:",
                                    style = typography.labelSmall,
                                    color = colors.textMuted,
                                )
                            }
                            Text(
                                text = item.snippet,
                                style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = colors.textPrimary,
                            )
                        }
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

    val (badgeText, badgeBg, badgeFg) = when (ref.kind) {
        OutgoingReferenceKind.DOCUMENT -> Triple("Doc", colors.accentMuted, colors.accentPrimary)
        OutgoingReferenceKind.CANONICAL_URL -> Triple("URL", colors.pillSubjectBackground, colors.pillSubjectForeground)
        OutgoingReferenceKind.WEB_LINK -> Triple("Web", colors.pillPredicateBackground, colors.pillPredicateForeground)
        OutgoingReferenceKind.ENTITY -> Triple("Entity", colors.pillClassBackground, colors.pillClassForeground)
    }

    Row(
        modifier = modifier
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
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(badgeBg)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    text = badgeText,
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = badgeFg,
                )
            }
            Text(
                text = ref.label,
                style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
        }
        if (ref.line > 1) {
            Text(
                text = "L${ref.line}",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }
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
        modifier = modifier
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
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.pillPredicateBackground)
                    .border(1.dp, colors.pillPredicateBorder, RoundedCornerShape(4.dp))
                    .padding(horizontal = spacing.xs, vertical = 2.dp)
            ) {
                Text(
                    text = group.predicateLabel,
                    style = typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.pillPredicateForeground,
                )
            }
            Text(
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.surfaceElevated)
                        .padding(horizontal = spacing.xs, vertical = spacing.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (assertion.isSubject) colors.pillSubjectBackground else colors.surfaceContainer)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = assertion.subjectLabel ?: assertion.subject,
                            style = typography.labelSmall,
                            color = if (assertion.isSubject) colors.pillSubjectForeground else colors.textPrimary,
                        )
                    }
                    Text(
                        text = "→",
                        style = typography.labelSmall,
                        color = colors.textMuted,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (!assertion.isSubject) colors.pillSubjectBackground else colors.surfaceContainer)
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = assertion.objectLabel ?: assertion.obj,
                            style = typography.labelSmall,
                            color = if (!assertion.isSubject) colors.pillSubjectForeground else colors.textPrimary,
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
    targetDocId: String,
    onLink: (String) -> Unit,
    onConvertEntity: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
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
            Text(
                text = mention.sourceTitle,
                style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
            Text(
                text = "Line ${mention.line}",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(colors.surfaceElevated)
                .padding(spacing.xs)
        ) {
            Text(
                text = mention.snippet,
                style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.textPrimary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Action: Convert to Link
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.accentMuted)
                    .clickable { onLink(targetDocId) }
                    .padding(horizontal = spacing.sm, vertical = spacing.xxs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Link Document",
                    style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.accentPrimary,
                )
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            // Action: Convert to Entity
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.pillSubjectBackground)
                    .border(1.dp, colors.pillSubjectBorder, RoundedCornerShape(4.dp))
                    .clickable { onConvertEntity("lava:doc:$targetDocId") }
                    .padding(horizontal = spacing.sm, vertical = spacing.xxs),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Convert to Entity",
                    style = typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.pillSubjectForeground,
                )
            }
        }
    }
}

@Composable
private fun InspectorItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = typography.bodySmall,
            color = colors.textSecondary,
        )
        Text(
            text = value,
            style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
    }
}
