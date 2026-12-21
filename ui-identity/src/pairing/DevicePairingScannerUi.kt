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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.qr.LavaQrScanner
import io.github.ptitjes.lava.ui.kit.qr.isCameraQrScanningSupported
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun ScannerAuthorizationPanel(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isCameraQrScanningSupported) {
            ScannerTabSelector(
                selectedTab = state.selectedTab,
                onSelectTab = { tab -> state.eventSink(DevicePairingScreen.Event.SelectTab(tab)) },
            )
            Spacer(modifier = Modifier.height(spacing.md))
        }

        ScannerInputContent(state = state)

        Spacer(modifier = Modifier.height(spacing.md))
        QrUriSimulationInput(
            onProcessQr = { uri -> state.eventSink(DevicePairingScreen.Event.ScanQrPayload(uri)) },
        )
        Spacer(modifier = Modifier.height(spacing.xl))

        if (
            state.scannedPayload != null &&
                (state.selectedTab != DevicePairingScreen.Tab.MANUAL_ENTRY || state.isSasValid)
        ) {
            AuthorizationConfirmationSection(state = state)
        }
        if (state.isPairingSuccessful) {
            Spacer(modifier = Modifier.height(spacing.md))
            SuccessDelegationBanner()
        }
        state.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(text = err, style = typography.bodySmall.copy(color = Color(0xFFD32F2F)))
        }
    }
}

@Composable
private fun ScannerTabSelector(
    selectedTab: DevicePairingScreen.Tab,
    onSelectTab: (DevicePairingScreen.Tab) -> Unit,
) {
    val spacing = LavaTheme.spacing
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(
                    value = DevicePairingScreen.Tab.CAMERA_SCANNER,
                    label = "Camera Scanner",
                ),
                LavaSegment(
                    value = DevicePairingScreen.Tab.MANUAL_ENTRY,
                    label = "Manual SAS Code",
                ),
            ),
        selected = selectedTab,
        onSelect = onSelectTab,
        modifier = Modifier.padding(vertical = spacing.xs).fillMaxWidth(),
    )
}

@Composable
private fun ScannerInputContent(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val spacing = LavaTheme.spacing
    if (
        isCameraQrScanningSupported && state.selectedTab == DevicePairingScreen.Tab.CAMERA_SCANNER
    ) {
        LavaQrScanner(
            filter = { it.trim().startsWith("lava:pair?") },
            onScanSuccess = { uri ->
                state.eventSink(DevicePairingScreen.Event.ScanQrPayload(uri))
            },
            onFallbackToManual = {
                state.eventSink(
                    DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.MANUAL_ENTRY),
                )
            },
            modifier = Modifier.padding(vertical = spacing.sm),
        )
    } else {
        ManualSasEntryView(state = state)
    }
}

@Composable
private fun QrUriSimulationInput(
    onProcessQr: (String) -> Unit,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    var qrUriInput by remember { mutableStateOf("") }
    val qrUriState =
        rememberSyncedTextFieldState(value = qrUriInput, onValueChange = { qrUriInput = it })

    LavaTextField(
        state = qrUriState,
        placeholder = {
            LavaText(
                "Paste 'lava:pair?...' QR URI to simulate camera scan",
                style = typography.bodySmall,
            )
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaButton(
        onClick = { if (qrUriInput.isNotBlank()) onProcessQr(qrUriInput) },
    ) {
        LavaText("Process QR Code", style = typography.bodySmall.copy(color = Color.White))
    }
}

@Composable
private fun ManualSasEntryView(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LavaText(
            text = "Enter the 8-character SAS code displayed on the new device:",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.md))

        val sasInputState =
            rememberSyncedTextFieldState(
                value = state.sasInput,
                onValueChange = {
                    state.eventSink(DevicePairingScreen.Event.UpdateSasInput(it))
                },
            )
        LavaTextField(
            state = sasInputState,
            placeholder = { LavaText("e.g. 8A3F-2C9B", style = typography.codeMono) },
            singleLine = true,
            modifier = Modifier.width(220.dp),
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
        horizontalAlignment = Alignment.Start,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShieldCheckIcon(tint = Color(0xFF388E3C), size = 20.dp)
            Spacer(modifier = Modifier.width(8.dp))
            LavaText(
                text = "Authorize Device Delegation",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )
        }
        Spacer(modifier = Modifier.height(spacing.xs))
        state.targetDeviceFingerprint?.let { fingerprint ->
            LavaText(
                text = "Target Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
        }
        AuthorizationSasStatus(state = state)
        Spacer(modifier = Modifier.height(spacing.xs))
        EnrollingDeviceBanner(advertisedName = advertisedName)
        Spacer(modifier = Modifier.height(spacing.md))
        AuthorizationActionButtons(
            advertisedName = advertisedName,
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

    if (state.sasCode.isNotBlank()) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = "Verification Code (SAS): ${state.sasCode}",
            style =
                typography.codeMono.copy(
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                ),
        )
    } else if (!state.isPairingSuccessful && state.errorMessage == null) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text =
                if (state.isAuthorizing) {
                    "Waiting for enrolling device to complete authorization..."
                } else {
                    "Waiting for enrolling device handshake..."
                },
            style = typography.bodySmall.copy(color = colors.textSecondary),
        )
    }
}

@Composable
private fun AuthorizationActionButtons(
    advertisedName: String,
    isAuthorizing: Boolean,
    eventSink: (DevicePairingScreen.Event) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    LavaButton(
        onClick = { eventSink(DevicePairingScreen.Event.ConfirmAuthorization(advertisedName)) },
        enabled = !isAuthorizing,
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
