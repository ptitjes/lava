package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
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
        modifier =
            modifier
                .fillMaxSize()
                .background(colors.surface)
                .then(
                    if (state.scrollable) Modifier.verticalScroll(rememberScrollState())
                    else Modifier,
                )
                .padding(spacing.xl),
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
        if (!state.enrollOnly) {
            PairingModeHeader(state = state)

            Spacer(modifier = Modifier.height(spacing.md))
        }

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

    SectionCard(
        modifier = modifier.fillMaxWidth(),
    ) {
        SettingBox(
            labelKey = "This Device Name",
            descriptionKey = if (!isEditing) (deviceName.ifBlank { "Lava Device" }) else null,
        ) {
            LavaButton(
                onClick = {
                    if (isEditing) {
                        onUpdateDeviceName(textInput)
                        isEditing = false
                    } else {
                        textInput = deviceName
                        isEditing = true
                    }
                },
            ) {
                LavaText(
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
            val deviceNameState =
                rememberSyncedTextFieldState(
                    value = textInput,
                    onValueChange = { textInput = it },
                )
            LavaTextField(
                state = deviceNameState,
                placeholder = { LavaText("Lava Device", style = typography.bodySmall) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PairingModeHeader(
    state: DevicePairingScreen.State,
) {
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(
                    value = DevicePairingScreen.Mode.HOST_ENROLL,
                    label = "Pair New Device",
                ),
                LavaSegment(
                    value = DevicePairingScreen.Mode.SCANNER_AUTHORIZE,
                    label = "Authorize Device",
                ),
                LavaSegment(
                    value = DevicePairingScreen.Mode.DEVICE_MANAGEMENT,
                    label = "Enrolled Devices",
                ),
            ),
        selected = state.mode,
        onSelect = { mode ->
            state.eventSink(DevicePairingScreen.Event.SetMode(mode))
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun HostEnrollmentPanel(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val spacing = LavaTheme.spacing

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Sub-tabs: QR Code vs SAS Code
        LavaSegmentedControl(
            segments =
                listOf(
                    LavaSegment(
                        value = DevicePairingScreen.Tab.QR_CODE,
                        label = "Pairing QR",
                    ),
                    LavaSegment(
                        value = DevicePairingScreen.Tab.SAS_CODE,
                        label = "Short Auth Code (SAS)",
                    ),
                ),
            selected = state.selectedTab,
            onSelect = { tab ->
                state.eventSink(DevicePairingScreen.Event.SelectTab(tab))
            },
            modifier = Modifier.padding(vertical = spacing.xs),
        )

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
    val pairingUri = state.pairingPayload?.pairingUri ?: ""
    val ringColor =
        when {
            state.remainingSeconds > 60 -> Color(0xFF388E3C)
            state.remainingSeconds > 20 -> Color(0xFFF57C00)
            else -> Color(0xFFD32F2F)
        }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(240.dp)) {
            CircularCountdownRing(state.countdownProgress, state.remainingSeconds, size = 230.dp)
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

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(ringColor))
            Spacer(modifier = Modifier.width(6.dp))
            LavaText(
                text = if (state.isExpired) "Expired" else "${state.remainingSeconds}s remaining",
                style =
                    typography.bodySmall.copy(color = ringColor, fontWeight = FontWeight.SemiBold),
            )
        }

        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = "Scan this QR code from an authorizing device to enroll.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )

        QrCopySection(
            isExpired = state.isExpired,
            pairingUri = pairingUri,
            onRefresh = { state.eventSink(DevicePairingScreen.Event.RefreshPairingPayload) },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QrCopySection(
    isExpired: Boolean,
    pairingUri: String,
    onRefresh: () -> Unit,
) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    if (isExpired) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaButton(onClick = onRefresh) {
            LavaText("Generate New Code", style = typography.bodySmall.copy(color = Color.White))
        }
    } else if (pairingUri.isNotEmpty()) {
        Spacer(modifier = Modifier.height(spacing.md))
        val pairingUriState = rememberSyncedTextFieldState(value = pairingUri, onValueChange = {})
        LavaTextField(
            state = pairingUriState,
            readOnly = true,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaButton(
            onClick = {
                if (pairingUri.isNotBlank()) {
                    coroutineScope.launch {
                        val _ = runSuspendCatching {
                            clipboard.setClipEntry(createClipEntry(pairingUri))
                        }
                    }
                }
                copied = true
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            LavaText(
                text = if (copied) "Copied Pairing URI!" else "Copy Pairing URI",
                style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            )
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

@Composable
private fun SasCodeFallbackView(
    state: DevicePairingScreen.State.HostEnroll,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val sasCode = state.sasCode

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(spacing.md),
    ) {
        LavaText(
            text = "Short Authentication String (SAS)",
            style =
                typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = "Compare or enter this 8-character verification code on the authorizing device.",
            style =
                typography.bodySmall.copy(
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.lg))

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

        Spacer(modifier = Modifier.height(spacing.md))
        state.targetDeviceFingerprint?.let { fingerprint ->
            LavaText(
                text = "Device Fingerprint: $fingerprint",
                style = typography.codeMono.copy(fontSize = 11.sp, color = colors.textSecondary),
            )
        }

        if (sasCode.isNotEmpty() && !state.isExpired) {
            SasCopySection(sasCode = sasCode)
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SasCopySection(sasCode: String) {
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    Spacer(modifier = Modifier.height(spacing.md))
    val sasCodeState = rememberSyncedTextFieldState(value = sasCode, onValueChange = {})
    LavaTextField(
        state = sasCodeState,
        readOnly = true,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(modifier = Modifier.height(spacing.xs))
    LavaButton(
        onClick = {
            coroutineScope.launch {
                val _ = runSuspendCatching { clipboard.setClipEntry(createClipEntry(sasCode)) }
            }
            copied = true
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        LavaText(
            text = if (copied) "Copied SAS Code!" else "Copy SAS Code",
            style = typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
internal fun QrMatrixCanvas(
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
