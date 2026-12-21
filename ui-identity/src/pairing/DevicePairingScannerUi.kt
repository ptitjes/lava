package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.qr.LavaQrScanner
import io.github.ptitjes.lava.ui.kit.qr.LocalCameraQrScanningSupported
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.readClipEntryText
import kotlinx.coroutines.launch

@Composable
internal fun ScannerAuthorizationPanel(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    var pasteError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.scannedPayload == null) {
            if (LocalCameraQrScanningSupported.current) {
                LavaQrScanner(
                    filter = { it.trim().startsWith("lava:pair?") },
                    onScanSuccess = { uri ->
                        pasteError = null
                        state.eventSink(DevicePairingScreen.Event.ScanQrPayload(uri))
                    },
                    onFallbackToManual = {},
                    modifier = Modifier.padding(vertical = spacing.sm),
                )
                Spacer(modifier = Modifier.height(spacing.md))
            }

            PasteQrUriButton(
                onPasteValidUri = { uri ->
                    pasteError = null
                    state.eventSink(DevicePairingScreen.Event.ScanQrPayload(uri))
                },
                onPasteError = { pasteError = it },
            )
        } else {
            AuthorizationConfirmationSection(state = state)
        }

        if (state.isPairingSuccessful) {
            Spacer(modifier = Modifier.height(spacing.md))
            SuccessDelegationBanner()
        }
        val displayedError = state.errorMessage ?: pasteError
        displayedError?.let { err ->
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(
                text = err,
                style =
                    typography.bodySmall.copy(
                        color = Color(0xFFD32F2F),
                        textAlign = TextAlign.Center,
                    ),
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PasteQrUriButton(
    onPasteValidUri: (String) -> Unit,
    onPasteError: (String) -> Unit,
) {
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    LavaButton(
        onClick = {
            coroutineScope.launch {
                val clipText = runSuspendCatching {
                    clipboard.getClipEntry()?.let { readClipEntryText(it) }
                }
                    .getOrNull()
                    ?.trim()
                if (!clipText.isNullOrBlank() && clipText.startsWith("lava:pair?")) {
                    onPasteValidUri(clipText)
                } else {
                    onPasteError("Clipboard does not contain a pairing QR URI")
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        LavaText(
            text = "Paste QR URI",
            style = typography.bodySmall.copy(color = Color.White, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun AuthorizationConfirmationSection(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val advertisedName =
        state.targetDeviceName ?: state.deviceNameInput.ifBlank { "Secondary Device" }

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(10.dp))
                .padding(spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShieldCheckIcon(tint = Color(0xFF388E3C), size = 20.dp)
            Spacer(modifier = Modifier.width(8.dp))
            LavaText(
                text = "Verify Pairing Code",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )
        }
        Spacer(modifier = Modifier.height(spacing.xs))
        AuthorizationSasStatus(state = state)
        Spacer(modifier = Modifier.height(spacing.sm))
        state.targetDeviceFingerprint?.let { fingerprint ->
            LavaText(
                text = "Target Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
            Spacer(modifier = Modifier.height(spacing.xs))
        }
        EnrollingDeviceBanner(advertisedName = advertisedName)
        Spacer(modifier = Modifier.height(spacing.md))
        AuthorizationActionButtons(
            advertisedName = advertisedName,
            canAuthorize = state.isAwaitingConfirmation && !state.isAuthorizing,
            isAuthorizing = state.isAuthorizing,
            eventSink = state.eventSink,
        )
    }
}

@Composable
private fun AuthorizationSasStatus(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    if (state.isAwaitingConfirmation && state.sasCode.isNotBlank()) {
        LavaText(
            text = "Confirm that this code matches the enrolling device before authorizing.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.md))
        androidx.compose.foundation.layout.Box(
            modifier =
                Modifier.clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceElevated)
                    .border(2.dp, colors.accentPrimary, RoundedCornerShape(12.dp))
                    .padding(horizontal = 28.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            LavaText(
                text = state.sasCode,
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
    } else if (!state.isPairingSuccessful && state.errorMessage == null) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text =
                if (state.isAuthorizing) {
                    "Waiting for enrolling device to complete authorization..."
                } else {
                    "Connecting to enrolling device..."
                },
            style = typography.bodySmall.copy(color = colors.textSecondary),
        )
    }
}

@Composable
private fun AuthorizationActionButtons(
    advertisedName: String,
    canAuthorize: Boolean,
    isAuthorizing: Boolean,
    eventSink: (DevicePairingScreen.Event) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    LavaButton(
        onClick = { eventSink(DevicePairingScreen.Event.ConfirmAuthorization(advertisedName)) },
        enabled = canAuthorize,
        modifier = Modifier.fillMaxWidth(),
    ) {
        LavaText(
            text =
                if (isAuthorizing) "Authorizing & Endorsing..." else "Authorize & Endorse Device",
            style =
                typography.bodySmall.copy(
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                ),
        )
    }
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaOutlinedButton(
        onClick = { eventSink(DevicePairingScreen.Event.RejectSasMismatch) },
        enabled = !isAuthorizing,
        modifier = Modifier.fillMaxWidth(),
    ) {
        LavaText(
            text = "Codes Don't Match",
            style = typography.bodySmall.copy(color = colors.error),
        )
    }
}

@Composable
private fun EnrollingDeviceBanner(advertisedName: String) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceElevated)
                .padding(horizontal = spacing.md, vertical = spacing.sm),
    ) {
        DeviceLaptopIcon(tint = colors.accentPrimary, size = 16.dp)
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            LavaText(
                text = "Enrolling Device",
                style = typography.labelSmall.copy(color = colors.textSecondary),
            )
            LavaText(
                text = advertisedName,
                style =
                    typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )
        }
    }
}

@Composable
private fun SuccessDelegationBanner() {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF2E7D32).copy(alpha = 0.15f))
                .border(1.dp, Color(0xFF2E7D32), RoundedCornerShape(8.dp))
                .padding(spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShieldCheckIcon(tint = Color(0xFF2E7D32), size = 20.dp)
        Spacer(modifier = Modifier.width(8.dp))
        LavaText(
            text = "Device successfully endorsed and identity transferred.",
            style =
                typography.bodySmall.copy(
                    color = Color(0xFF2E7D32),
                    fontWeight = FontWeight.Medium,
                ),
        )
    }
}
