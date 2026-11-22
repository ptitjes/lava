package io.github.ptitjes.lava.ui.screens.workbench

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.repository.BacklinkGroupState
import io.github.ptitjes.lava.core.repository.OutgoingReferenceKind
import io.github.ptitjes.lava.core.repository.OutgoingReferenceState
import io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
public fun SecondaryInspectorPanel(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
    content: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    val hoverInteractionSource = remember { MutableInteractionSource() }
    val isHovered by hoverInteractionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }
    val showActions = isHovered || isFocused

    Row(
        modifier =
            modifier
                .fillMaxHeight()
                .width(state.inspectorWidthDp.dp)
                .background(colors.surfaceSidebar)
                .hoverable(hoverInteractionSource)
                .onFocusChanged { isFocused = it.hasFocus },
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            // Header with tabs and close button
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = spacing.sm),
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
                        onClick = {
                            state.eventSink(
                                WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.METADATA),
                            )
                        },
                    )
                    InspectorTabButton(
                        label = "Outline",
                        isSelected = state.activeInspectorTab == InspectorTab.OUTLINE,
                        onClick = {
                            state.eventSink(
                                WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.OUTLINE),
                            )
                        },
                    )
                    InspectorTabButton(
                        label = "Peers",
                        isSelected = state.activeInspectorTab == InspectorTab.ROSTER,
                        onClick = {
                            state.eventSink(
                                WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.ROSTER),
                            )
                        },
                    )
                    InspectorTabButton(
                        label = "Links",
                        isSelected = state.activeInspectorTab == InspectorTab.BACKLINKS,
                        onClick = {
                            state.eventSink(
                                WorkbenchScreen.Event.SelectInspectorTab(InspectorTab.BACKLINKS),
                            )
                        },
                    )
                }

                // Close Button
                if (showActions) {
                    ToolWindowActionButton(
                        onClick = { state.eventSink(WorkbenchScreen.Event.ToggleInspector) },
                    ) { tint ->
                        CloseIcon(tint = tint, size = 12.dp)
                    }
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.borderSubtle),
            )

            // Body
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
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
        modifier =
            modifier
                .clip(RoundedCornerShape(4.dp))
                .background(
                    if (isSelected) colors.surfaceElevated
                    else androidx.compose.ui.graphics.Color.Transparent,
                )
                .clickable(onClick = onClick)
                .padding(horizontal = spacing.xs, vertical = spacing.xxs),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = label,
            style =
                typography.labelSmall.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                ),
            color = if (isSelected) colors.textPrimary else colors.textMuted,
        )
    }
}

@Composable
private fun DefaultInspectorContent(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        when (state.activeInspectorTab) {
            InspectorTab.METADATA -> {
                LavaText(
                    text = "DOCUMENT METADATA",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                InspectorItem(label = "Title", value = state.activeDocumentTitle)
                InspectorItem(label = "Document ID", value = state.activeDocId ?: "None")
                InspectorItem(label = "Workspace Root", value = state.activeRootId ?: "None")
                InspectorItem(label = "Sync State", value = state.syncStatus.name)
                InspectorItem(label = "Lamport Epoch", value = "L: ${state.lamportEpoch}")
                InspectorItem(label = "Word Count", value = "${state.wordCount} words")
                state.cursorPosition?.let { cursor ->
                    InspectorItem(
                        label = "Cursor Offset",
                        value = "Ln ${cursor.line}, Col ${cursor.column} (${cursor.offset})",
                    )
                }
            }
            InspectorTab.OUTLINE -> {
                LavaText(
                    text = "DOCUMENT OUTLINE",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                if (state.activeHeading != null) {
                    LavaText(
                        text = state.activeHeading,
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
            InspectorTab.ROSTER -> {
                val totalCollaborators =
                    maxOf(state.collaboratorCount, state.collaborators.size + 1)
                LavaText(
                    text = "ACTIVE COLLABORATORS ($totalCollaborators)",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    CollaboratorItemRow(
                        displayName = "Local User (You)",
                        indicatorColor = colors.syncConnected,
                    )

                    for (collaborator in state.collaborators) {
                        CollaboratorItemRow(
                            displayName = collaborator.displayName,
                            detail = "Peer: ${collaborator.peerId.value.take(8)}",
                            indicatorColor = colors.accentPrimary,
                        )
                    }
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
            LavaText(
                text = if (isCollapsed) "▶" else "▼",
                style = typography.labelSmall,
                color = colors.textMuted,
            )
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
                LavaText(
                    text = if (isCollapsed) "▶" else "▼",
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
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
                    LavaText(
                        text = "→",
                        style = typography.labelSmall,
                        color = colors.textMuted,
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

@Composable
private fun InspectorItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xxs),
    ) {
        LavaText(
            text = label,
            style = typography.labelSmall,
            color = colors.textMuted,
        )
        LavaText(
            text = value,
            style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = colors.textPrimary,
        )
    }
}

@Composable
private fun CollaboratorItemRow(
    displayName: String,
    detail: String? = null,
    indicatorColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val avatarIndicatorSize = spacing.md + spacing.xxs

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(spacing.xs))
                .background(colors.surfaceContainer)
                .padding(spacing.sm),
    ) {
        Box(
            modifier =
                Modifier.size(avatarIndicatorSize).clip(CircleShape).background(indicatorColor),
        )
        Column(modifier = Modifier.weight(1f)) {
            LavaText(
                text = displayName,
                style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            if (!detail.isNullOrBlank()) {
                LavaText(
                    text = detail,
                    style = typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}
