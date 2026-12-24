package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.core.identity.PersonaAnomalyKind
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SectionCardItem
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.PersonaAnomalyBannerItem
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.DevicePhoneIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun DeviceManagementPanel(
    state: DevicePairingScreen.State.DeviceManagement,
    onPairNewDevice: () -> Unit = {},
    onAuthorizeDevice: () -> Unit = {},
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    SectionCard(
        title = "Active Persona Devices (${state.enrolledDevices.size})",
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            state.revocationFeedback?.let { feedback ->
                RevocationFeedbackBanner(feedback = feedback)
            }

            if (state.personaAnomalies.isNotEmpty()) {
                PersonaAnomaliesSection(
                    anomalies = state.personaAnomalies,
                    currentDeviceDidKeys =
                        state.enrolledDevices
                            .filter { it.isCurrentDevice }
                            .flatMap { listOf(it.deviceId, it.deviceDidKey) }
                            .toSet(),
                    onRevokeKey = { didKey ->
                        state.eventSink(DevicePairingScreen.Event.RevokeDevice(didKey))
                    },
                    onAcknowledge = { anomalyId ->
                        state.eventSink(DevicePairingScreen.Event.AcknowledgeAnomaly(anomalyId))
                    },
                )
            }

            state.errorMessage?.let { err ->
                LavaText(text = err, style = typography.bodySmall.copy(color = colors.error))
            }

            EnrolledDevicesList(state = state)

            SettingBox(
                labelKey = "Enroll or Authorize",
                descriptionKey = "Pair a new device or authorize a pairing request.",
                modifier = Modifier.padding(top = spacing.xs),
            ) {
                DeviceManagementActions(
                    onPairNewDevice = onPairNewDevice,
                    onAuthorizeDevice = onAuthorizeDevice,
                )
            }
        }
    }
}

@Composable
private fun DeviceManagementActions(
    onPairNewDevice: () -> Unit,
    onAuthorizeDevice: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        LavaButton(onClick = onPairNewDevice) {
            LavaText(
                text = "Pair New Device",
                style =
                    typography.bodySmall.copy(
                        color = colors.textOnAccent,
                        fontWeight = FontWeight.Medium,
                    ),
            )
        }
        LavaOutlinedButton(onClick = onAuthorizeDevice) {
            LavaText(
                text = "Authorize Device",
                style =
                    typography.bodySmall.copy(
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Medium,
                    ),
            )
        }
    }
}

@Composable
private fun EnrolledDevicesList(
    state: DevicePairingScreen.State.DeviceManagement,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    if (state.enrolledDevices.isEmpty()) {
        LavaText(
            text = "No devices enrolled yet.",
            style = typography.bodySmall.copy(color = colors.textSecondary),
        )
        return
    }
    state.enrolledDevices.forEach { device ->
        val matchingAnomalies =
            state.personaAnomalies.filter {
                it.deviceDidKey == device.deviceDidKey ||
                    it.deviceDidKey == device.deviceId ||
                    it.proposerDidKey == device.deviceDidKey
            }
        key(device.deviceId) {
            EnrolledDeviceRow(
                device = device,
                matchingAnomalies = matchingAnomalies,
                onRevoke = {
                    state.eventSink(DevicePairingScreen.Event.RevokeDevice(device.deviceId))
                },
            )
        }
    }
}

@Composable
private fun RevocationFeedbackBanner(
    feedback: DevicePairingScreen.RevocationFeedback,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(spacing.sm))
                .background(colors.surfaceContainer)
                .border(
                    BannerBorderWidth,
                    colors.error.copy(alpha = 0.4f),
                    RoundedCornerShape(spacing.sm),
                )
                .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaText(
            text = "Revoked ${feedback.revokedDeviceName}",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )
        if (feedback.hostsToTell.isNotEmpty()) {
            LavaText(
                text = "Hosts to notify (${feedback.hostsToTell.size}):",
                style = typography.labelSmall.copy(color = colors.textSecondary),
            )
            feedback.hostsToTell.forEach { host ->
                LavaText(
                    text = host,
                    style = typography.codeMono.copy(color = colors.textSecondary),
                )
            }
        } else {
            LavaText(
                text = "Persona revocation recorded. No external hosts to notify.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )
        }
    }
}

@Composable
private fun PersonaAnomaliesSection(
    anomalies: List<PersonaAnomalyBannerItem>,
    currentDeviceDidKeys: Set<String>,
    onRevokeKey: (String) -> Unit,
    onAcknowledge: (String) -> Unit,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        anomalies.forEach { anomaly ->
            key(anomaly.id) {
                PersonaAnomalyCard(
                    anomaly = anomaly,
                    canRevokeTarget = anomaly.deviceDidKey !in currentDeviceDidKeys,
                    onRevokeKey = { onRevokeKey(anomaly.deviceDidKey) },
                    onAcknowledge = { onAcknowledge(anomaly.id) },
                )
            }
        }
    }
}

@Composable
private fun PersonaAnomalyCard(
    anomaly: PersonaAnomalyBannerItem,
    canRevokeTarget: Boolean,
    onRevokeKey: () -> Unit,
    onAcknowledge: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val isFork = anomaly.kind == PersonaAnomalyKind.FORK
    val accent = if (isFork) colors.error else colors.warning
    val title = if (isFork) "Conflicting Chain Fork" else "Unexpected Device Endorsement"

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(spacing.sm))
                .background(accent.copy(alpha = ANOMALY_BANNER_BACKGROUND_ALPHA))
                .border(
                    BannerBorderWidth,
                    accent.copy(alpha = ANOMALY_BANNER_BORDER_ALPHA),
                    RoundedCornerShape(spacing.sm),
                )
                .padding(spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        LavaText(
            text = title,
            style = typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = accent,
        )
        LavaText(
            text = "Affected key: ${anomaly.deviceDidKey}",
            style = typography.codeMono.copy(color = colors.textPrimary),
        )
        anomaly.proposerDidKey
            ?.takeIf { it != anomaly.deviceDidKey }
            ?.let { proposer ->
                LavaText(
                    text = "Proposer key: $proposer",
                    style = typography.codeMono.copy(color = colors.textSecondary),
                )
            }
        LavaText(
            text = "Statement: ${anomaly.statementHashHex.take(HASH_PREVIEW_LENGTH)}",
            style = typography.codeMono.copy(color = colors.textSecondary),
        )
        anomaly.secondStatementHashHex?.let { secondHash ->
            LavaText(
                text = "Conflicting: ${secondHash.take(HASH_PREVIEW_LENGTH)}",
                style = typography.codeMono.copy(color = colors.textSecondary),
            )
        }
        PersonaAnomalyCardActions(
            canRevokeTarget = canRevokeTarget,
            onAcknowledge = onAcknowledge,
            onRevokeKey = onRevokeKey,
        )
    }
}

@Composable
private fun PersonaAnomalyCardActions(
    canRevokeTarget: Boolean,
    onAcknowledge: () -> Unit,
    onRevokeKey: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(onClick = onAcknowledge, compact = true) {
            LavaText(
                text = "Acknowledge",
                style = typography.labelSmall,
                color = colors.textPrimary,
            )
        }
        if (canRevokeTarget) {
            LavaButton(onClick = onRevokeKey) {
                LavaText(
                    text = "Revoke Key",
                    style = typography.labelSmall,
                    color = colors.textOnAccent,
                )
            }
        }
    }
}

@Composable
private fun EnrolledDeviceRow(
    device: EnrolledDeviceState,
    matchingAnomalies: List<PersonaAnomalyBannerItem>,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val hasAnomaly = !device.isCurrentDevice && matchingAnomalies.isNotEmpty()
    val hasFork = matchingAnomalies.any { it.kind == PersonaAnomalyKind.FORK }
    val borderColor =
        when {
            hasAnomaly && hasFork -> colors.error
            hasAnomaly -> colors.warning
            else -> colors.borderDefault
        }

    SectionCardItem(
        modifier = Modifier.border(1.dp, borderColor, RoundedCornerShape(8.dp)),
        verticalPadding = spacing.md,
        trailing =
            if (!device.isCurrentDevice && !device.isRevoked) {
                { RevokeDeviceButton(onRevoke = onRevoke) }
            } else {
                null
            },
    ) {
        if (device.isCurrentDevice) {
            DeviceLaptopIcon(tint = colors.accentPrimary, size = 22.dp)
        } else {
            DevicePhoneIcon(tint = colors.textSecondary, size = 22.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            EnrolledDeviceHeader(device = device, hasAnomaly = hasAnomaly, hasFork = hasFork)
            Spacer(modifier = Modifier.height(2.dp))
            LavaText(
                text = device.deviceId,
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EnrolledDeviceHeader(
    device: EnrolledDeviceState,
    hasAnomaly: Boolean,
    hasFork: Boolean,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    Row(verticalAlignment = Alignment.CenterVertically) {
        LavaText(
            text = device.deviceName,
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )
        if (device.isCurrentDevice) {
            DeviceStatusBadge(label = "This Device", color = colors.accentPrimary)
        }
        if (device.isRevoked) {
            DeviceStatusBadge(label = "Revoked", color = colors.error)
        }
        if (hasAnomaly) {
            DeviceStatusBadge(
                label = if (hasFork) "Forked" else "Unverified",
                color = if (hasFork) colors.error else colors.warning,
            )
        }
    }
}

@Composable
private fun DeviceStatusBadge(label: String, color: Color) {
    val typography = LavaTheme.typography
    Spacer(modifier = Modifier.width(6.dp))
    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(4.dp))
                .background(color.copy(alpha = 0.2f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        LavaText(
            text = label,
            style = typography.codeMono.copy(fontSize = 10.sp, color = color),
        )
    }
}

@Composable
private fun RevokeDeviceButton(onRevoke: () -> Unit) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    LavaOutlinedButton(onClick = onRevoke, compact = true) {
        TrashIcon(tint = colors.error, size = 14.dp)
        Spacer(modifier = Modifier.width(4.dp))
        LavaText(
            text = "Revoke",
            style =
                typography.bodySmall.copy(
                    color = colors.error,
                    fontWeight = FontWeight.Medium,
                ),
        )
    }
}

private val BannerBorderWidth = 1.dp
private const val ANOMALY_BANNER_BACKGROUND_ALPHA = 0.12f
private const val ANOMALY_BANNER_BORDER_ALPHA = 0.5f
private const val HASH_PREVIEW_LENGTH = 16
