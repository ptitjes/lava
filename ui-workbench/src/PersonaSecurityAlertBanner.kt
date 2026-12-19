package io.github.ptitjes.lava.ui.workbench

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun PersonaSecurityAlertBanner(
    state: WorkbenchScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val anomalies = state.personaAnomalies
    val primary = anomalies.firstOrNull { it.kind == PersonaAnomalyKind.FORK } ?: anomalies.first()
    val hasFork = anomalies.any { it.kind == PersonaAnomalyKind.FORK }
    val accent = if (hasFork) colors.error else colors.warning
    val shape = RoundedCornerShape(spacing.sm)
    val (title, description) = formatAnomalyBannerCopy(anomalies, primary, hasFork)

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(accent.copy(alpha = ALERT_BACKGROUND_ALPHA), shape)
                .border(
                    BorderStroke(AlertBorderWidth, accent.copy(alpha = ALERT_BORDER_ALPHA)),
                    shape,
                )
                .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            LavaText(
                text = title,
                style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = accent,
            )
            LavaText(text = description, style = typography.bodySmall, color = colors.textPrimary)
        }
        PersonaSecurityAlertActions(primaryId = primary.id, eventSink = state.eventSink)
    }
}

@Composable
private fun PersonaSecurityAlertActions(
    primaryId: String,
    eventSink: (WorkbenchScreen.Event) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(
            onClick = { eventSink(WorkbenchScreen.Event.AcknowledgePersonaAnomaly(primaryId)) },
            compact = true,
        ) {
            LavaText(
                text = "Acknowledge",
                style = typography.labelSmall,
                color = colors.textPrimary,
            )
        }
        LavaButton(onClick = { eventSink(WorkbenchScreen.Event.OpenDeviceManagement) }) {
            LavaText(
                text = "Inspect & Revoke",
                style = typography.labelSmall,
                color = colors.textOnAccent,
            )
        }
    }
}

private fun formatAnomalyBannerCopy(
    anomalies: List<PersonaAnomalyBannerItem>,
    primary: PersonaAnomalyBannerItem,
    hasFork: Boolean,
): Pair<String, String> {
    val title =
        when {
            hasFork && anomalies.size == 1 ->
                "Security Alert: Conflicting Persona Chain Fork Detected"
            hasFork -> "Security Alert: ${anomalies.size} Persona Anomalies Detected (Fork)"
            anomalies.size == 1 -> "Security Alert: Unexpected Device Endorsement Detected"
            else -> "Security Alert: ${anomalies.size} Unexpected Device Endorsements Detected"
        }
    val description =
        when (primary.kind) {
            PersonaAnomalyKind.FORK ->
                "Conflicting statements signed by key ${primary.deviceDidKey} were detected on your Persona chain. Inspect devices and revoke any compromised key."
            PersonaAnomalyKind.UNEXPECTED_ENDORSEMENT -> {
                val proposer = primary.proposerDidKey ?: "another device key"
                "Device ${primary.deviceDidKey} was endorsed by $proposer. Confirm this was expected or inspect and revoke the key."
            }
        }
    return title to description
}

private val AlertBorderWidth = 1.dp
private const val ALERT_BACKGROUND_ALPHA = 0.14f
private const val ALERT_BORDER_ALPHA = 0.5f
