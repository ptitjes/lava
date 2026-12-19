package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.screens.workbench.TorchIcon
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
            selected = state.selectedTab,
            onSelect = { tab -> state.eventSink(DevicePairingScreen.Event.SelectTab(tab)) },
            modifier = Modifier.padding(vertical = spacing.xs),
        )

        Spacer(modifier = Modifier.height(spacing.md))

        if (state.selectedTab == DevicePairingScreen.Tab.CAMERA_SCANNER) {
            CameraScannerViewfinder(
                isTorchEnabled = state.isTorchEnabled,
                onToggleTorch = { state.eventSink(DevicePairingScreen.Event.ToggleTorch) },
            )
        } else {
            ManualSasEntryView(state = state)
        }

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
private fun CameraScannerViewfinder(
    isTorchEnabled: Boolean,
    onToggleTorch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val transition = rememberInfiniteTransition()
    val scanLineProgress by
        transition.animateFloat(
            initialValue = 0.1f,
            targetValue = 0.9f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(1800, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
        )

    Box(
        modifier =
            modifier
                .size(220.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1E1E1E))
                .border(2.dp, colors.accentPrimary.copy(alpha = 0.8f), RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val lineY = size.height * scanLineProgress
            drawLine(
                color = Color(0xFF00E676),
                start = Offset(size.width * 0.1f, lineY),
                end = Offset(size.width * 0.9f, lineY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawScannerCornerGuides()
        }

        Box(
            modifier =
                Modifier.align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clip(CircleShape)
                    .background(
                        if (isTorchEnabled) colors.accentPrimary
                        else Color.Black.copy(alpha = 0.6f),
                    )
                    .semantics { contentDescription = "Toggle Torch" }
                    .clickable(onClick = onToggleTorch)
                    .padding(8.dp),
        ) {
            TorchIcon(tint = Color.White, size = 18.dp)
        }
    }
}

private fun DrawScope.drawScannerCornerGuides() {
    val w = size.width
    val h = size.height
    val inset = 16.dp.toPx()
    val cornerLen = 20.dp.toPx()
    val stroke = 3.dp.toPx()
    val guideColor = Color.White.copy(alpha = 0.85f)

    drawLine(guideColor, Offset(inset, inset), Offset(inset + cornerLen, inset), stroke)
    drawLine(guideColor, Offset(inset, inset), Offset(inset, inset + cornerLen), stroke)
    drawLine(guideColor, Offset(w - inset, inset), Offset(w - inset - cornerLen, inset), stroke)
    drawLine(guideColor, Offset(w - inset, inset), Offset(w - inset, inset + cornerLen), stroke)
    drawLine(guideColor, Offset(inset, h - inset), Offset(inset + cornerLen, h - inset), stroke)
    drawLine(guideColor, Offset(inset, h - inset), Offset(inset, h - inset - cornerLen), stroke)
    drawLine(
        guideColor,
        Offset(w - inset, h - inset),
        Offset(w - inset - cornerLen, h - inset),
        stroke,
    )
    drawLine(
        guideColor,
        Offset(w - inset, h - inset),
        Offset(w - inset, h - inset - cornerLen),
        stroke,
    )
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
        }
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
