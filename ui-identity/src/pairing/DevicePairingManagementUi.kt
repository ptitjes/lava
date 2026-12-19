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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.DevicePhoneIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun DeviceManagementPanel(
    state: DevicePairingScreen.State.DeviceManagement,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        LavaText(
            text = "Active Persona Devices (${state.enrolledDevices.size})",
            style =
                typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))

        state.revocationFeedback?.let { feedback ->
            RevocationFeedbackBanner(feedback = feedback)
            Spacer(modifier = Modifier.height(spacing.xs))
        }

        state.errorMessage?.let { err ->
            LavaText(
                text = err,
                style = typography.bodySmall.copy(color = colors.error),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
        }

        if (state.enrolledDevices.isEmpty()) {
            LavaText(
                text = "No devices enrolled yet.",
                style = typography.bodySmall.copy(color = colors.textSecondary),
            )
        } else {
            state.enrolledDevices.forEach { device ->
                key(device.deviceId) {
                    EnrolledDeviceRow(
                        device = device,
                        onRevoke = {
                            state.eventSink(DevicePairingScreen.Event.RevokeDevice(device.deviceId))
                        },
                    )
                }
            }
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
private fun EnrolledDeviceRow(
    device: EnrolledDeviceState,
    onRevoke: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                .padding(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (device.isCurrentDevice) {
                DeviceLaptopIcon(tint = colors.accentPrimary, size = 22.dp)
            } else {
                DevicePhoneIcon(tint = colors.textSecondary, size = 22.dp)
            }
            Spacer(modifier = Modifier.width(spacing.md))
            Column {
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
                }
                Spacer(modifier = Modifier.height(2.dp))
                LavaText(
                    text = "ID: ${device.deviceId}",
                    style =
                        typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                )
            }
        }

        if (!device.isCurrentDevice && !device.isRevoked) {
            RevokeDeviceButton(onRevoke = onRevoke)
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
