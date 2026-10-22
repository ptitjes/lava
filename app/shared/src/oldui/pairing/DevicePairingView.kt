package io.github.ptitjes.lava.oldui.pairing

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
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.circuit.DevicePairingUiEvent
import io.github.ptitjes.lava.core.circuit.DevicePairingUiState
import io.github.ptitjes.lava.core.circuit.PairingMode
import io.github.ptitjes.lava.core.circuit.PairingTab
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.oldui.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.oldui.workbench.DevicePhoneIcon
import io.github.ptitjes.lava.oldui.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.oldui.workbench.TorchIcon
import io.github.ptitjes.lava.oldui.workbench.TrashIcon

@Composable
public fun DevicePairingView(
    state: DevicePairingUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .padding(spacing.xl)
            .testTag("device_pairing_view"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Mode Header Navigation
        PairingModeHeader(state = state)

        Spacer(modifier = Modifier.height(spacing.md))

        when (state.mode) {
            PairingMode.HOST_ENROLL -> {
                HostEnrollmentPanel(state = state)
            }
            PairingMode.SCANNER_AUTHORIZE -> {
                ScannerAuthorizationPanel(state = state)
            }
            PairingMode.DEVICE_MANAGEMENT -> {
                DeviceManagementPanel(state = state)
            }
        }
    }
}

@Composable
private fun PairingModeHeader(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainer)
            .padding(4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ModeTabButton(
            title = "Pair New Device",
            isSelected = state.mode == PairingMode.HOST_ENROLL,
            onClick = { state.eventSink(DevicePairingUiEvent.SetMode(PairingMode.HOST_ENROLL)) },
            modifier = Modifier.weight(1f).testTag("tab_mode_host"),
        )
        ModeTabButton(
            title = "Authorize Device",
            isSelected = state.mode == PairingMode.SCANNER_AUTHORIZE,
            onClick = { state.eventSink(DevicePairingUiEvent.SetMode(PairingMode.SCANNER_AUTHORIZE)) },
            modifier = Modifier.weight(1f).testTag("tab_mode_scanner"),
        )
        ModeTabButton(
            title = "Enrolled Devices",
            isSelected = state.mode == PairingMode.DEVICE_MANAGEMENT,
            onClick = { state.eventSink(DevicePairingUiEvent.SetMode(PairingMode.DEVICE_MANAGEMENT)) },
            modifier = Modifier.weight(1f).testTag("tab_mode_management"),
        )
    }
}

@Composable
private fun ModeTabButton(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) colors.accentSelected else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = typography.bodySmall.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) colors.textPrimary else colors.textSecondary,
            ),
        )
    }
}

@Composable
private fun HostEnrollmentPanel(
    state: DevicePairingUiState,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Sub-tabs: QR Code vs SAS Code
        Row(
            modifier = Modifier.padding(vertical = spacing.xs),
            horizontalArrangement = Arrangement.Center,
        ) {
            SubTabButton(
                title = "Pairing QR",
                isSelected = state.selectedTab == PairingTab.QR_CODE,
                onClick = { state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.QR_CODE)) },
                modifier = Modifier.testTag("tab_sub_qr"),
            )
            Spacer(modifier = Modifier.width(spacing.md))
            SubTabButton(
                title = "Short Auth Code (SAS)",
                isSelected = state.selectedTab == PairingTab.SAS_CODE,
                onClick = { state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.SAS_CODE)) },
                modifier = Modifier.testTag("tab_sub_sas"),
            )
        }

        Spacer(modifier = Modifier.height(spacing.md))

        if (state.selectedTab == PairingTab.QR_CODE) {
            // QR Code + Animated Circular Countdown Ring
            PairingQrWithCountdown(state = state)
        } else {
            // Monospace 8-character SAS Code Display
            SasCodeFallbackView(state = state)
        }
    }
}

@Composable
private fun PairingQrWithCountdown(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.testTag("pairing_qr_container"),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(240.dp),
        ) {
            // Circular countdown ring
            CircularCountdownRing(
                progress = state.countdownProgress,
                remainingSeconds = state.remainingSeconds,
                size = 230.dp,
            )

            // Inner QR Code Matrix
            Box(
                modifier = Modifier
                    .size(170.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                QrMatrixCanvas(
                    payload = state.pairingPayload?.pairingUri ?: "lava:pair?k=ephemeral",
                    modifier = Modifier.size(154.dp).testTag("qr_code_matrix"),
                )
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Timer badge
        val ringColor = when {
            state.remainingSeconds > 60 -> Color(0xFF388E3C)
            state.remainingSeconds > 20 -> Color(0xFFF57C00)
            else -> Color(0xFFD32F2F)
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(ringColor),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (state.isExpired) "Expired" else "${state.remainingSeconds}s remaining",
                style = typography.bodySmall.copy(color = ringColor, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.testTag("timer_remaining_text"),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        Text(
            text = "Scan this QR code from an authorizing device to enroll.",
            style = typography.bodySmall.copy(color = colors.textSecondary),
            textAlign = TextAlign.Center,
        )

        if (state.isExpired) {
            Spacer(modifier = Modifier.height(spacing.xs))
            Button(
                onClick = { state.eventSink(DevicePairingUiEvent.RefreshPairingPayload) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                modifier = Modifier.testTag("button_refresh_qr"),
            ) {
                Text("Generate New Code", style = typography.bodySmall.copy(color = Color.White))
            }
        }
    }
}

@Composable
private fun CircularCountdownRing(
    progress: Float,
    remainingSeconds: Int,
    size: Dp = 230.dp,
    modifier: Modifier = Modifier,
) {
    val ringColor = when {
        remainingSeconds > 60 -> Color(0xFF388E3C)
        remainingSeconds > 20 -> Color(0xFFF57C00)
        else -> Color(0xFFD32F2F)
    }

    Canvas(modifier = modifier.size(size).testTag("circular_countdown_ring")) {
        val strokeWidth = 5.dp.toPx()
        val radius = (this.size.minDimension - strokeWidth) / 2
        val center = Offset(this.size.width / 2, this.size.height / 2)

        // Background track
        drawCircle(
            color = ringColor.copy(alpha = 0.2f),
            radius = radius,
            center = center,
            style = Stroke(width = strokeWidth),
        )

        // Animated countdown arc
        drawArc(
            color = ringColor,
            startAngle = -90f,
            sweepAngle = 360f * progress,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun SasCodeFallbackView(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sas_fallback_view"),
    ) {
        Text(
            text = "Human-Verifiable SAS Code",
            style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        Text(
            text = "Use this 8-character authentication code for camera-less pairing:",
            style = typography.bodySmall.copy(color = colors.textSecondary),
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(spacing.xl))

        // Monospace 8-character display
        val sasCode = state.sasCode.ifBlank { "XXXX-XXXX" }
        val parts = sasCode.split("-")
        val part1 = parts.getOrNull(0) ?: "XXXX"
        val part2 = parts.getOrNull(1) ?: "XXXX"

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.testTag("sas_code_display_row"),
        ) {
            SasCodeBlock(text = part1)
            Spacer(modifier = Modifier.width(spacing.md))
            Text(
                text = "-",
                style = typography.titleLarge.copy(color = colors.textSecondary, fontWeight = FontWeight.Bold),
            )
            Spacer(modifier = Modifier.width(spacing.md))
            SasCodeBlock(text = part2)
        }

        Spacer(modifier = Modifier.height(spacing.xl))

        // Fingerprint summary
        val fingerprint = state.pairingPayload?.deviceFingerprint
        if (!fingerprint.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceContainer)
                    .padding(horizontal = spacing.md, vertical = spacing.xs),
            ) {
                Text(
                    text = "Fingerprint: $fingerprint",
                    style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                    modifier = Modifier.testTag("device_fingerprint_badge"),
                )
            }
        }
    }
}

@Composable
private fun SasCodeBlock(
    text: String,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainer)
            .border(1.5.dp, colors.accentPrimary.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp,
                color = colors.accentPrimary,
            ),
        )
    }
}

@Composable
private fun ScannerAuthorizationPanel(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    var qrUriInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scanner_authorization_panel"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Sub-tabs: Camera Viewfinder vs Manual SAS Entry
        Row(
            modifier = Modifier.padding(vertical = spacing.xs),
            horizontalArrangement = Arrangement.Center,
        ) {
            SubTabButton(
                title = "Camera Scanner",
                isSelected = state.selectedTab == PairingTab.CAMERA_SCANNER,
                onClick = { state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.CAMERA_SCANNER)) },
                modifier = Modifier.testTag("tab_sub_camera"),
            )
            Spacer(modifier = Modifier.width(spacing.md))
            SubTabButton(
                title = "Manual Code Entry",
                isSelected = state.selectedTab == PairingTab.MANUAL_ENTRY,
                onClick = { state.eventSink(DevicePairingUiEvent.SelectTab(PairingTab.MANUAL_ENTRY)) },
                modifier = Modifier.testTag("tab_sub_manual"),
            )
        }

        Spacer(modifier = Modifier.height(spacing.md))

        if (state.selectedTab == PairingTab.CAMERA_SCANNER) {
            // Camera scanner viewfinder
            CameraScannerViewfinder(
                isTorchEnabled = state.isTorchEnabled,
                onToggleTorch = { state.eventSink(DevicePairingUiEvent.ToggleTorch) },
            )
        } else {
            // Manual SAS code entry
            ManualSasEntryView(state = state)
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Simulated QR scanner URI input for multiplatform testing & desktop camera simulation
        OutlinedTextField(
            value = qrUriInput,
            onValueChange = { qrUriInput = it },
            placeholder = { Text("Paste pairing QR URI (lava:pair?...)", style = typography.bodySmall) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("input_qr_uri"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accentPrimary,
                unfocusedBorderColor = colors.borderDefault,
            ),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        Button(
            onClick = {
                if (qrUriInput.isNotBlank()) {
                    state.eventSink(DevicePairingUiEvent.ScanQrPayload(qrUriInput))
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
            modifier = Modifier.testTag("button_submit_qr_scan"),
        ) {
            Text("Process QR Code", style = typography.bodySmall.copy(color = Color.White))
        }

        Spacer(modifier = Modifier.height(spacing.xl))

        // Device Confirmation & Delegation Section
        if (state.isSasValid || state.scannedPayload != null) {
            AuthorizationConfirmationSection(state = state)
        }

        if (state.isPairingSuccessful) {
            Spacer(modifier = Modifier.height(spacing.md))
            SuccessDelegationBanner()
        }

        val err = state.errorMessage
        if (err != null) {
            Spacer(modifier = Modifier.height(spacing.xs))
            Text(
                text = err,
                style = typography.bodySmall.copy(color = Color(0xFFD32F2F)),
                modifier = Modifier.testTag("pairing_error_text"),
            )
        }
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
    val scanLineProgress by transition.animateFloat(
        initialValue = 0.1f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
    )

    Box(
        modifier = modifier
            .size(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1E1E1E))
            .border(2.dp, colors.accentPrimary.copy(alpha = 0.8f), RoundedCornerShape(16.dp))
            .testTag("camera_viewfinder_box"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height

            // Animated scanning laser line
            val lineY = h * scanLineProgress
            drawLine(
                color = Color(0xFF00E676),
                start = Offset(w * 0.1f, lineY),
                end = Offset(w * 0.9f, lineY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Corner guide brackets
            val cornerLen = 20.dp.toPx()
            val stroke = 3.dp.toPx()
            val guideColor = Color.White.copy(alpha = 0.85f)

            // Top-left
            drawLine(guideColor, Offset(16.dp.toPx(), 16.dp.toPx()), Offset(16.dp.toPx() + cornerLen, 16.dp.toPx()), stroke)
            drawLine(guideColor, Offset(16.dp.toPx(), 16.dp.toPx()), Offset(16.dp.toPx(), 16.dp.toPx() + cornerLen), stroke)

            // Top-right
            drawLine(guideColor, Offset(w - 16.dp.toPx(), 16.dp.toPx()), Offset(w - 16.dp.toPx() - cornerLen, 16.dp.toPx()), stroke)
            drawLine(guideColor, Offset(w - 16.dp.toPx(), 16.dp.toPx()), Offset(w - 16.dp.toPx(), 16.dp.toPx() + cornerLen), stroke)

            // Bottom-left
            drawLine(guideColor, Offset(16.dp.toPx(), h - 16.dp.toPx()), Offset(16.dp.toPx() + cornerLen, h - 16.dp.toPx()), stroke)
            drawLine(guideColor, Offset(16.dp.toPx(), h - 16.dp.toPx()), Offset(16.dp.toPx(), h - 16.dp.toPx() - cornerLen), stroke)

            // Bottom-right
            drawLine(guideColor, Offset(w - 16.dp.toPx(), h - 16.dp.toPx()), Offset(w - 16.dp.toPx() - cornerLen, h - 16.dp.toPx()), stroke)
            drawLine(guideColor, Offset(w - 16.dp.toPx(), h - 16.dp.toPx()), Offset(w - 16.dp.toPx(), h - 16.dp.toPx() - cornerLen), stroke)
        }

        // Torch toggle button
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
                .clip(CircleShape)
                .background(if (isTorchEnabled) colors.accentPrimary else Color.Black.copy(alpha = 0.6f))
                .clickable(onClick = onToggleTorch)
                .padding(8.dp)
                .testTag("button_toggle_torch"),
        ) {
            TorchIcon(tint = Color.White, size = 18.dp)
        }
    }
}

@Composable
private fun ManualSasEntryView(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().testTag("manual_sas_entry_view"),
    ) {
        Text(
            text = "Enter 8-Character Short Auth Code",
            style = typography.bodySmall.copy(color = colors.textSecondary),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        OutlinedTextField(
            value = state.sasInput,
            onValueChange = { state.eventSink(DevicePairingUiEvent.UpdateSasInput(it)) },
            placeholder = { Text("e.g. 8A3F-2C9B", style = typography.codeMono) },
            singleLine = true,
            modifier = Modifier.width(220.dp).testTag("input_sas_code"),
            textStyle = typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = if (state.isSasValid) Color(0xFF388E3C) else colors.accentPrimary,
                unfocusedBorderColor = if (state.isSasValid) Color(0xFF388E3C) else colors.borderDefault,
            ),
        )
    }
}

@Composable
private fun AuthorizationConfirmationSection(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(10.dp))
            .padding(spacing.md)
            .testTag("authorization_confirmation_section"),
        horizontalAlignment = Alignment.Start,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShieldCheckIcon(tint = Color(0xFF388E3C), size = 20.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Authorize Device Delegation",
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        val fingerprint = state.targetDeviceFingerprint
        if (fingerprint != null) {
            Text(
                text = "Target Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                modifier = Modifier.testTag("target_device_fingerprint"),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        OutlinedTextField(
            value = state.deviceNameInput,
            onValueChange = { state.eventSink(DevicePairingUiEvent.SetDeviceNameInput(it)) },
            label = { Text("Device Friendly Name", style = typography.bodySmall) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("input_device_friendly_name"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.accentPrimary,
                unfocusedBorderColor = colors.borderDefault,
            ),
        )

        Spacer(modifier = Modifier.height(spacing.md))

        Button(
            onClick = { state.eventSink(DevicePairingUiEvent.ConfirmAuthorization(state.deviceNameInput)) },
            enabled = !state.isAuthorizing && state.deviceNameInput.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF388E3C)),
            modifier = Modifier.fillMaxWidth().testTag("button_authorize_device"),
        ) {
            Text(
                text = if (state.isAuthorizing) "Authorizing & Signing..." else "Authorize & Issue Certificate",
                style = typography.bodySmall.copy(color = Color.White, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

@Composable
private fun SuccessDelegationBanner() {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF2E7D32).copy(alpha = 0.15f))
            .border(1.dp, Color(0xFF2E7D32), RoundedCornerShape(8.dp))
            .padding(spacing.md)
            .testTag("success_delegation_banner"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShieldCheckIcon(tint = Color(0xFF2E7D32), size = 20.dp)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Device successfully authorized! Certificate signed and transmitted.",
            style = typography.bodySmall.copy(color = Color(0xFF2E7D32), fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun DeviceManagementPanel(
    state: DevicePairingUiState,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_management_panel"),
        horizontalAlignment = Alignment.Start,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Enrolled Devices (${state.enrolledDevices.size})",
                style = typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
            )

            Button(
                onClick = { state.eventSink(DevicePairingUiEvent.SetMode(PairingMode.HOST_ENROLL)) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
                modifier = Modifier.testTag("button_pair_another_device"),
            ) {
                Text("Pair Another Device", style = typography.bodySmall.copy(color = Color.White))
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        LazyColumn(
            modifier = Modifier.fillMaxWidth().testTag("enrolled_devices_list"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.enrolledDevices, key = { it.deviceId }) { device ->
                EnrolledDeviceRow(
                    device = device,
                    onRevoke = { state.eventSink(DevicePairingUiEvent.RevokeDevice(device.deviceId)) },
                )
            }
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
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainer)
            .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
            .padding(spacing.md)
            .testTag("enrolled_device_row_${device.deviceId}"),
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
                    Text(
                        text = device.deviceName,
                        style = typography.bodySmall.copy(fontWeight = FontWeight.SemiBold, color = colors.textPrimary),
                    )
                    if (device.isCurrentDevice) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accentPrimary.copy(alpha = 0.2f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "This Device",
                                style = typography.codeMono.copy(fontSize = 10.sp, color = colors.accentPrimary),
                            )
                        }
                    }
                    if (device.isRevoked) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0xFFD32F2F).copy(alpha = 0.2f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Revoked",
                                style = typography.codeMono.copy(fontSize = 10.sp, color = Color(0xFFD32F2F)),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "ID: ${device.deviceId}",
                    style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                )
            }
        }

        if (!device.isCurrentDevice && !device.isRevoked) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFD32F2F).copy(alpha = 0.1f))
                    .clickable(onClick = onRevoke)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("button_revoke_${device.deviceId}"),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrashIcon(tint = Color(0xFFD32F2F), size = 14.dp)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Revoke",
                        style = typography.bodySmall.copy(color = Color(0xFFD32F2F), fontWeight = FontWeight.Medium),
                    )
                }
            }
        }
    }
}

@Composable
private fun SubTabButton(
    title: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) colors.surfaceContainer else Color.Transparent)
            .border(
                1.dp,
                if (isSelected) colors.accentPrimary else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = typography.bodySmall.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) colors.accentPrimary else colors.textSecondary,
            ),
        )
    }
}

@Composable
private fun QrMatrixCanvas(
    payload: String,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = this.size.width
        val matrixSize = 21
        val cellSize = w / matrixSize

        // Background white
        drawRect(Color.White)

        // Draw 3 position finder patterns
        drawFinderPattern(0f, 0f, cellSize)
        drawFinderPattern((matrixSize - 7) * cellSize, 0f, cellSize)
        drawFinderPattern(0f, (matrixSize - 7) * cellSize, cellSize)

        // Draw deterministic pseudorandom data cells from payload hash
        val hash = payload.hashCode()
        for (row in 0 until matrixSize) {
            for (col in 0 until matrixSize) {
                val inFinder1 = row < 7 && col < 7
                val inFinder2 = row < 7 && col >= matrixSize - 7
                val inFinder3 = row >= matrixSize - 7 && col < 7
                if (inFinder1 || inFinder2 || inFinder3) continue

                val bit = ((hash xor (row * 31 + col * 17)) and (1 shl ((row + col) % 31))) != 0
                if (bit || (row % 2 == 0 && col % 3 == 0)) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(col * cellSize, row * cellSize),
                        size = Size(cellSize, cellSize),
                    )
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFinderPattern(
    x: Float,
    y: Float,
    cellSize: Float,
) {
    // 7x7 outer square
    drawRect(
        color = Color.Black,
        topLeft = Offset(x, y),
        size = Size(7 * cellSize, 7 * cellSize),
    )
    // 5x5 inner white
    drawRect(
        color = Color.White,
        topLeft = Offset(x + cellSize, y + cellSize),
        size = Size(5 * cellSize, 5 * cellSize),
    )
    // 3x3 center black
    drawRect(
        color = Color.Black,
        topLeft = Offset(x + 2 * cellSize, y + 2 * cellSize),
        size = Size(3 * cellSize, 3 * cellSize),
    )
}
