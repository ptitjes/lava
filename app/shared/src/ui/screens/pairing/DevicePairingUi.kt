package io.github.ptitjes.lava.ui.screens.pairing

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.ui.screens.workbench.DeviceLaptopIcon
import io.github.ptitjes.lava.ui.screens.workbench.DevicePhoneIcon
import io.github.ptitjes.lava.ui.screens.workbench.ShieldCheckIcon
import io.github.ptitjes.lava.ui.screens.workbench.TorchIcon
import io.github.ptitjes.lava.ui.screens.workbench.TrashIcon
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import kotlinx.coroutines.launch

@CircuitInject(DevicePairingScreen::class, AppScope::class)
@Composable
public fun DevicePairingUi(
    state: DevicePairingScreen.State,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    Column(
        modifier = modifier.fillMaxSize().background(colors.surface).padding(spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CurrentDeviceNameHeaderCard(
            deviceName = state.currentDeviceName,
            onUpdateDeviceName = {
                state.eventSink(DevicePairingScreen.Event.UpdateCurrentDeviceName(it))
            },
        )

        Spacer(modifier = Modifier.height(spacing.md))

        // Mode Header Navigation
        PairingModeHeader(state = state)

        Spacer(modifier = Modifier.height(spacing.md))

        when (state) {
            is DevicePairingScreen.State.HostEnroll -> {
                HostEnrollmentPanel(state = state)
            }
            is DevicePairingScreen.State.ScannerAuthorize -> {
                ScannerAuthorizationPanel(state = state)
            }
            is DevicePairingScreen.State.DeviceManagement -> {
                DeviceManagementPanel(state = state)
            }
        }
    }
}

@Composable
public fun CurrentDeviceNameHeaderCard(
    deviceName: String,
    onUpdateDeviceName: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    var isEditing by remember { mutableStateOf(false) }
    var textInput by remember(deviceName) { mutableStateOf(deviceName) }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.borderDefault, RoundedCornerShape(10.dp))
                .padding(spacing.md),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceLaptopIcon(tint = colors.accentPrimary, size = 20.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "This Device Name",
                        style = typography.labelSmall.copy(color = colors.textSecondary),
                    )
                    if (!isEditing) {
                        Text(
                            text = deviceName.ifBlank { "Lava Device" },
                            style =
                                typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                ),
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (isEditing) {
                        onUpdateDeviceName(textInput)
                        isEditing = false
                    } else {
                        textInput = deviceName
                        isEditing = true
                    }
                },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor =
                            if (isEditing) colors.accentPrimary else colors.surfaceElevated,
                    ),
            ) {
                Text(
                    text = if (isEditing) "Save" else "Edit Name",
                    style =
                        typography.bodySmall.copy(
                            color = if (isEditing) Color.White else colors.textPrimary,
                            fontWeight = FontWeight.Medium,
                        ),
                )
            }
        }

        if (isEditing) {
            Spacer(modifier = Modifier.height(spacing.sm))
            OutlinedTextField(
                value = textInput,
                onValueChange = { textInput = it },
                placeholder = { Text("Lava Device", style = typography.bodySmall) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderDefault,
                    ),
            )
        }
    }
}

@Composable
private fun PairingModeHeader(
    state: DevicePairingScreen.State,
) {
    val colors = LavaTheme.colors

    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceContainer)
                .padding(4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        ModeTabButton(
            title = "Pair New Device",
            isSelected = state.mode == DevicePairingScreen.Mode.HOST_ENROLL,
            onClick = {
                state.eventSink(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.HOST_ENROLL),
                )
            },
            modifier = Modifier.weight(1f),
        )
        ModeTabButton(
            title = "Authorize Device",
            isSelected = state.mode == DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
            onClick = {
                state.eventSink(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.SCANNER_AUTHORIZE),
                )
            },
            modifier = Modifier.weight(1f),
        )
        ModeTabButton(
            title = "Enrolled Devices",
            isSelected = state.mode == DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
            onClick = {
                state.eventSink(
                    DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
                )
            },
            modifier = Modifier.weight(1f),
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
        modifier =
            modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (isSelected) colors.accentSelected else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style =
                typography.bodySmall.copy(
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) colors.textPrimary else colors.textSecondary,
                ),
        )
    }
}

@Composable
private fun HostEnrollmentPanel(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Sub-tabs: QR Code vs SAS Code
        Row(
            modifier = Modifier.padding(vertical = spacing.xs),
            horizontalArrangement = Arrangement.Center,
        ) {
            SubTabButton(
                title = "Pairing QR",
                isSelected = state.selectedTab == DevicePairingScreen.Tab.QR_CODE,
                onClick = {
                    state.eventSink(
                        DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.QR_CODE),
                    )
                },
            )
            Spacer(modifier = Modifier.width(spacing.md))
            SubTabButton(
                title = "Short Auth Code (SAS)",
                isSelected = state.selectedTab == DevicePairingScreen.Tab.SAS_CODE,
                onClick = {
                    state.eventSink(
                        DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.SAS_CODE),
                    )
                },
            )
        }

        Spacer(modifier = Modifier.height(spacing.md))

        if (state.selectedTab == DevicePairingScreen.Tab.QR_CODE) {
            // QR Code + Animated Circular Countdown Ring
            PairingQrWithCountdown(state = state)
        } else {
            // Monospace 8-character SAS Code Display
            SasCodeFallbackView(state = state)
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
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val pairingUri = state.pairingPayload?.pairingUri ?: ""

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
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
                modifier =
                    Modifier.size(170.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                QrMatrixCanvas(
                    payload = state.pairingPayload?.pairingUri ?: "lava:pair?k=ephemeral",
                    modifier = Modifier.size(154.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        // Timer badge
        val ringColor =
            when {
                state.remainingSeconds > 60 -> Color(0xFF388E3C)
                state.remainingSeconds > 20 -> Color(0xFFF57C00)
                else -> Color(0xFFD32F2F)
            }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier.size(8.dp).clip(CircleShape).background(ringColor),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (state.isExpired) "Expired" else "${state.remainingSeconds}s remaining",
                style =
                    typography.bodySmall.copy(color = ringColor, fontWeight = FontWeight.SemiBold),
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
                onClick = { state.eventSink(DevicePairingScreen.Event.RefreshPairingPayload) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
            ) {
                Text("Generate New Code", style = typography.bodySmall.copy(color = Color.White))
            }
        } else if (pairingUri.isNotEmpty()) {
            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = pairingUri,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.borderSubtle,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedTextColor = colors.textSecondary,
                        unfocusedTextColor = colors.textSecondary,
                    ),
                textStyle = typography.codeMono.copy(fontSize = 11.sp),
            )

            Spacer(modifier = Modifier.height(spacing.xs))

            Button(
                onClick = {
                    if (pairingUri.isNotBlank()) {
                        coroutineScope.launch {
                            clipboard.setClipEntry(createClipEntry(pairingUri))
                        }
                    }
                    copied = true
                },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = if (copied) Color(0xFF388E3C) else colors.surfaceContainer,
                        contentColor = if (copied) Color.White else colors.textPrimary,
                    ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (copied) "Copied Pairing URI!" else "Copy Pairing URI",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                )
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
    val ringColor =
        when {
            remainingSeconds > 60 -> Color(0xFF388E3C)
            remainingSeconds > 20 -> Color(0xFFF57C00)
            else -> Color(0xFFD32F2F)
        }

    Canvas(modifier = modifier.size(size)) {
        val strokeWidth = 5.dp.toPx()
        val radius = (this.size.minDimension - strokeWidth) / 2
        val center = Offset(this.size.width / 2, this.size.height / 2)

        // Background track
        drawCircle(
            color = Color.LightGray.copy(alpha = 0.25f),
            radius = radius,
            center = center,
            style = Stroke(width = strokeWidth),
        )

        // Active progress arc (sweep 360 * progress)
        val sweepAngle = 360f * progress
        drawArc(
            color = ringColor,
            startAngle = -90f,
            sweepAngle = sweepAngle,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SasCodeFallbackView(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    val sasCode = state.sasCode

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(spacing.md),
    ) {
        Text(
            text = "Short Authentication String (SAS)",
            style =
                typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        Text(
            text = "Compare or enter this 8-character verification code on the authorizing device.",
            style = typography.bodySmall.copy(color = colors.textSecondary),
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(spacing.lg))

        // Monospace large display box
        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceContainer)
                    .border(2.dp, colors.accentPrimary, RoundedCornerShape(12.dp))
                    .padding(horizontal = 28.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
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

        Spacer(modifier = Modifier.height(spacing.md))

        val fingerprint = state.targetDeviceFingerprint
        if (fingerprint != null) {
            Text(
                text = "Device Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
        }

        if (sasCode.isNotEmpty() && !state.isExpired) {
            Spacer(modifier = Modifier.height(spacing.md))

            OutlinedTextField(
                value = sasCode,
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.borderSubtle,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedTextColor = colors.textSecondary,
                        unfocusedTextColor = colors.textSecondary,
                    ),
                textStyle = typography.codeMono.copy(fontSize = 11.sp),
            )

            Spacer(modifier = Modifier.height(spacing.xs))

            Button(
                onClick = {
                    coroutineScope.launch {
                        clipboard.setClipEntry(createClipEntry(sasCode))
                    }
                    copied = true
                },
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = if (copied) Color(0xFF388E3C) else colors.surfaceContainer,
                        contentColor = if (copied) Color.White else colors.textPrimary,
                    ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (copied) "Copied SAS Code!" else "Copy SAS Code",
                    style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}

@Composable
private fun ScannerAuthorizationPanel(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    var qrUriInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Sub-tabs: Camera Viewfinder vs Manual SAS Entry
        Row(
            modifier = Modifier.padding(vertical = spacing.xs),
            horizontalArrangement = Arrangement.Center,
        ) {
            SubTabButton(
                title = "Camera Scanner",
                isSelected = state.selectedTab == DevicePairingScreen.Tab.CAMERA_SCANNER,
                onClick = {
                    state.eventSink(
                        DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.CAMERA_SCANNER),
                    )
                },
            )
            Spacer(modifier = Modifier.width(spacing.md))
            SubTabButton(
                title = "Manual SAS Code",
                isSelected = state.selectedTab == DevicePairingScreen.Tab.MANUAL_ENTRY,
                onClick = {
                    state.eventSink(
                        DevicePairingScreen.Event.SelectTab(DevicePairingScreen.Tab.MANUAL_ENTRY),
                    )
                },
            )
        }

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

        // Simulated QR scan payload input field
        OutlinedTextField(
            value = qrUriInput,
            onValueChange = { qrUriInput = it },
            placeholder = {
                Text(
                    "Paste 'lava:pair?...' QR URI to simulate camera scan",
                    style = typography.bodySmall,
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accentPrimary,
                    unfocusedBorderColor = colors.borderDefault,
                ),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        Button(
            onClick = {
                if (qrUriInput.isNotBlank()) {
                    state.eventSink(DevicePairingScreen.Event.ScanQrPayload(qrUriInput))
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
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
            drawLine(
                guideColor,
                Offset(16.dp.toPx(), 16.dp.toPx()),
                Offset(16.dp.toPx() + cornerLen, 16.dp.toPx()),
                stroke,
            )
            drawLine(
                guideColor,
                Offset(16.dp.toPx(), 16.dp.toPx()),
                Offset(16.dp.toPx(), 16.dp.toPx() + cornerLen),
                stroke,
            )

            // Top-right
            drawLine(
                guideColor,
                Offset(w - 16.dp.toPx(), 16.dp.toPx()),
                Offset(w - 16.dp.toPx() - cornerLen, 16.dp.toPx()),
                stroke,
            )
            drawLine(
                guideColor,
                Offset(w - 16.dp.toPx(), 16.dp.toPx()),
                Offset(w - 16.dp.toPx(), 16.dp.toPx() + cornerLen),
                stroke,
            )

            // Bottom-left
            drawLine(
                guideColor,
                Offset(16.dp.toPx(), h - 16.dp.toPx()),
                Offset(16.dp.toPx() + cornerLen, h - 16.dp.toPx()),
                stroke,
            )
            drawLine(
                guideColor,
                Offset(16.dp.toPx(), h - 16.dp.toPx()),
                Offset(16.dp.toPx(), h - 16.dp.toPx() - cornerLen),
                stroke,
            )

            // Bottom-right
            drawLine(
                guideColor,
                Offset(w - 16.dp.toPx(), h - 16.dp.toPx()),
                Offset(w - 16.dp.toPx() - cornerLen, h - 16.dp.toPx()),
                stroke,
            )
            drawLine(
                guideColor,
                Offset(w - 16.dp.toPx(), h - 16.dp.toPx()),
                Offset(w - 16.dp.toPx(), h - 16.dp.toPx() - cornerLen),
                stroke,
            )
        }

        // Torch toggle button with accessible semantics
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

@Composable
private fun ManualSasEntryView(
    state: DevicePairingScreen.State.ScannerAuthorize,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "Enter 8-Character Short Auth Code",
            style = typography.bodySmall.copy(color = colors.textSecondary),
        )

        Spacer(modifier = Modifier.height(spacing.xs))

        OutlinedTextField(
            value = state.sasInput,
            onValueChange = { state.eventSink(DevicePairingScreen.Event.UpdateSasInput(it)) },
            placeholder = { Text("e.g. 8A3F-2C9B", style = typography.codeMono) },
            singleLine = true,
            modifier = Modifier.width(220.dp),
            textStyle =
                typography.titleLarge.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedBorderColor =
                        if (state.isSasValid) Color(0xFF388E3C) else colors.accentPrimary,
                    unfocusedBorderColor =
                        if (state.isSasValid) Color(0xFF388E3C) else colors.borderDefault,
                ),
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
            Text(
                text = "Authorize Device Delegation",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        val fingerprint = state.targetDeviceFingerprint
        if (fingerprint != null) {
            Text(
                text = "Target Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))

        val advertisedName =
            state.targetDeviceName ?: state.deviceNameInput.ifBlank { "Secondary Device" }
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
                Text(
                    text = "Enrolling Device",
                    style = typography.labelSmall.copy(color = colors.textSecondary),
                )
                Text(
                    text = advertisedName,
                    style =
                        typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        ),
                )
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        Button(
            onClick = {
                state.eventSink(DevicePairingScreen.Event.ConfirmAuthorization(advertisedName))
            },
            enabled = !state.isAuthorizing,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF388E3C)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text =
                    if (state.isAuthorizing) "Authorizing & Signing..."
                    else "Authorize & Issue Certificate",
                style =
                    typography.bodySmall.copy(
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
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
        Text(
            text = "Device successfully authorized! Certificate signed and transmitted.",
            style =
                typography.bodySmall.copy(
                    color = Color(0xFF2E7D32),
                    fontWeight = FontWeight.Medium,
                ),
        )
    }
}

@Composable
private fun DeviceManagementPanel(
    state: DevicePairingScreen.State.DeviceManagement,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Enrolled Devices (${state.enrolledDevices.size})",
                style =
                    typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    ),
            )

            Button(
                onClick = {
                    state.eventSink(
                        DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.HOST_ENROLL),
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary),
            ) {
                Text("Pair Another Device", style = typography.bodySmall.copy(color = Color.White))
            }
        }

        Spacer(modifier = Modifier.height(spacing.md))

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.enrolledDevices, key = { it.deviceId }) { device ->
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
                    Text(
                        text = device.deviceName,
                        style =
                            typography.bodySmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            ),
                    )
                    if (device.isCurrentDevice) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier =
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(colors.accentPrimary.copy(alpha = 0.2f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "This Device",
                                style =
                                    typography.codeMono.copy(
                                        fontSize = 10.sp,
                                        color = colors.accentPrimary,
                                    ),
                            )
                        }
                    }
                    if (device.isRevoked) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier =
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFFD32F2F).copy(alpha = 0.2f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = "Revoked",
                                style =
                                    typography.codeMono.copy(
                                        fontSize = 10.sp,
                                        color = Color(0xFFD32F2F),
                                    ),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "ID: ${device.deviceId}",
                    style =
                        typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
                )
            }
        }

        if (!device.isCurrentDevice && !device.isRevoked) {
            Box(
                modifier =
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFFD32F2F).copy(alpha = 0.1f))
                        .clickable(onClick = onRevoke)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrashIcon(tint = Color(0xFFD32F2F), size = 14.dp)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Revoke",
                        style =
                            typography.bodySmall.copy(
                                color = Color(0xFFD32F2F),
                                fontWeight = FontWeight.Medium,
                            ),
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
        modifier =
            modifier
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
            style =
                typography.bodySmall.copy(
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
                // Skip finder pattern zones
                val inTopLeft = row < 8 && col < 8
                val inTopRight = row < 8 && col >= matrixSize - 8
                val inBottomLeft = row >= matrixSize - 8 && col < 8
                if (!inTopLeft && !inTopRight && !inBottomLeft) {
                    val bit = ((hash xor (row * 31 + col * 17)) and (1 shl ((row + col) % 31))) != 0
                    if (bit) {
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
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFinderPattern(
    startX: Float,
    startY: Float,
    cellSize: Float,
) {
    // Outer 7x7 black box
    drawRect(
        color = Color.Black,
        topLeft = Offset(startX, startY),
        size = Size(7 * cellSize, 7 * cellSize),
    )
    // Middle 5x5 white box
    drawRect(
        color = Color.White,
        topLeft = Offset(startX + cellSize, startY + cellSize),
        size = Size(5 * cellSize, 5 * cellSize),
    )
    // Inner 3x3 black box
    drawRect(
        color = Color.Black,
        topLeft = Offset(startX + 2 * cellSize, startY + 2 * cellSize),
        size = Size(3 * cellSize, 3 * cellSize),
    )
}
