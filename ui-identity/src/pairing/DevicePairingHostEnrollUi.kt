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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.identity.qr.QrCodeDisplay
import io.github.ptitjes.lava.ui.identity.qr.QrDialogActionRow
import io.github.ptitjes.lava.ui.identity.qr.copyTextAsync
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun HostEnrollmentPanel(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.isAwaitingConfirmation) {
            HostSasVerificationView(state = state)
        } else {
            PairingQrWithCountdown(state = state)
        }

        state.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(spacing.sm))
            LavaText(
                text = err,
                style =
                    typography.bodySmall.copy(
                        color = colors.error,
                        textAlign = TextAlign.Center,
                    ),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PairingQrWithCountdown(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val onDismiss = LocalPairingDialogDismiss.current
    val pairingUri = state.pairingPayload?.pairingUri ?: ""
    val statusColor =
        when {
            state.remainingSeconds > 60 -> Color(0xFF388E3C)
            state.remainingSeconds > 20 -> Color(0xFFF57C00)
            else -> colors.error
        }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        QrCodeDisplay(
            data = state.pairingPayload?.pairingUri ?: "lava:pair?k=ephemeral",
            contentDescription = "Device pairing QR code",
        )

        Spacer(modifier = Modifier.height(spacing.lg))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(statusColor))
            Spacer(modifier = Modifier.width(spacing.xs))
            LavaText(
                text = if (state.isExpired) "Expired" else "${state.remainingSeconds}s remaining",
                style =
                    typography.bodySmall.copy(
                        color = statusColor,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xxl))

        PairingQrActions(
            isExpired = state.isExpired,
            pairingUri = pairingUri,
            onRefresh = { state.eventSink(DevicePairingScreen.Event.RefreshPairingPayload) },
            onDismiss = onDismiss,
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PairingQrActions(
    isExpired: Boolean,
    pairingUri: String,
    onRefresh: () -> Unit,
    onDismiss: (() -> Unit)?,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    QrDialogActionRow(
        dismissLabel = "Close",
        onDismiss = onDismiss,
        primaryAction =
            when {
                isExpired -> {
                    {
                        LavaButton(onClick = onRefresh) {
                            LavaText(
                                text = "Generate New Code",
                                style = typography.bodyMedium.copy(color = colors.textOnAccent),
                            )
                        }
                    }
                }
                pairingUri.isNotEmpty() -> {
                    {
                        LavaButton(
                            onClick = {
                                copyTextAsync(clipboard, coroutineScope, pairingUri)
                                copied = true
                            },
                        ) {
                            LavaText(
                                text = if (copied) "Copied Pairing URI!" else "Copy Pairing URI",
                                style = typography.bodyMedium.copy(color = colors.textOnAccent),
                            )
                        }
                    }
                }
                else -> null
            },
    )
}

@Composable
private fun HostSasVerificationView(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(spacing.md),
    ) {
        LavaText(
            text = "Verify Pairing Code",
            style =
                typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = "Compare this 8-character code with the authorizing device before approving.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.lg))
        HostSasCodeBadge(sasCode = state.sasCode)
        Spacer(modifier = Modifier.height(spacing.md))
        state.targetDeviceFingerprint?.let { fingerprint ->
            LavaText(
                text = "Device Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
        }
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text =
                if (state.isPairingSuccessful) {
                    "Device paired successfully."
                } else {
                    "Waiting for approval on the authorizing device..."
                },
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )

        HostSasActions(
            isPairingSuccessful = state.isPairingSuccessful,
            onCancel = { state.eventSink(DevicePairingScreen.Event.CancelPairing) },
        )
    }
}

@Composable
private fun HostSasActions(
    isPairingSuccessful: Boolean,
    onCancel: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    if (!isPairingSuccessful) {
        Spacer(modifier = Modifier.height(spacing.lg))
        HostCancelPairingButton(onCancel = onCancel)
    }
    LocalPairingDialogDismiss.current?.let { onDismiss ->
        Spacer(modifier = Modifier.height(spacing.md))
        QrDialogActionRow(
            dismissLabel = "Close",
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun HostCancelPairingButton(onCancel: () -> Unit) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    LavaOutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
        LavaText(
            text = "Cancel / Start Over",
            style = typography.bodySmall.copy(color = colors.textPrimary),
        )
    }
}

@Composable
private fun HostSasCodeBadge(sasCode: String) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    Box(
        modifier =
            Modifier.clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceContainer)
                .border(2.dp, colors.accentPrimary, RoundedCornerShape(12.dp))
                .padding(horizontal = 28.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        LavaText(
            text = sasCode.ifBlank { "---- ----" },
            style =
                typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = colors.textPrimary,
                    letterSpacing = 2.sp,
                ),
        )
    }
}
