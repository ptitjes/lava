package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.sync.CommitAttribution
import io.github.ptitjes.lava.ui.components.StatusBadge
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun MetadataInspectorContent(state: WorkbenchScreen.State) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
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
    state.latestCommitAttribution?.let { attribution ->
        LatestCommitAttributionSection(attribution = attribution)
    }
}

@Composable
private fun LatestCommitAttributionSection(attribution: CommitAttribution) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    LavaText(
        text = "LATEST COMMIT ATTRIBUTION",
        style = typography.labelSmall,
        color = colors.textMuted,
    )
    InspectorItem(
        label = "Author",
        value = "${attribution.authorDisplayName} (${attribution.authorPersonaId})",
    )
    val actingForName =
        attribution.actingForDisplayName?.takeIf { it.isNotBlank() }
            ?: attribution.actingForPersonaId?.takeIf { it.isNotBlank() }
    if (actingForName != null) {
        StatusBadge(
            text = "acting for $actingForName",
            textColor = colors.accentPrimary,
            backgroundColor = colors.accentSelected,
            style = typography.labelSmall,
            cornerRadius = 4.dp,
            horizontalPadding = spacing.xs,
            verticalPadding = 2.dp,
        )
    }
    InspectorItem(
        label = "Signature",
        value =
            if (attribution.isSigned) {
                "Verified · ${attribution.signerDeviceDidKey.take(16)}..."
            } else {
                "Unsigned"
            },
    )
}

@Composable
internal fun RosterInspectorContent(state: WorkbenchScreen.State) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val totalCollaborators = maxOf(state.collaboratorCount, state.collaborators.size + 1)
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
            val actingForName =
                collaborator.actingForDisplayName?.takeIf { it.isNotBlank() }
                    ?: collaborator.actingForPersonaId?.takeIf { it.isNotBlank() }
            CollaboratorItemRow(
                displayName = collaborator.displayName,
                actingForLabel = actingForName?.let { "acting for $it" },
                detail = "Peer: ${collaborator.peerId.value.take(8)}",
                indicatorColor = colors.accentPrimary,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollaboratorItemRow(
    displayName: String,
    actingForLabel: String? = null,
    detail: String? = null,
    indicatorColor: Color,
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
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xxs),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                LavaText(
                    text = displayName,
                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.textPrimary,
                )
                if (!actingForLabel.isNullOrBlank()) {
                    StatusBadge(
                        text = actingForLabel,
                        textColor = colors.accentPrimary,
                        backgroundColor = colors.accentSelected,
                        style = typography.labelSmall,
                        cornerRadius = 4.dp,
                        horizontalPadding = spacing.xs,
                        verticalPadding = 1.dp,
                    )
                }
            }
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
