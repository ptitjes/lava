package io.github.ptitjes.lava.ui.identity.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.slack.circuit.codegen.annotations.CircuitInject
import com.slack.circuit.foundation.CircuitContent
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.components.SectionCard
import io.github.ptitjes.lava.ui.components.SettingBox
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.identity.onboarding.OnboardingWizardShell
import io.github.ptitjes.lava.ui.identity.onboarding.WizardNavigationRow
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(DevicePairingScreen::class, AppScope::class)
@Composable
public fun DevicePairingUi(
    state: DevicePairingScreen.State,
    modifier: Modifier = Modifier,
) {
    DevicePairingUi(
        state = state,
        modifier = modifier,
        workflowDialogContent = { mode, onDismiss ->
            DevicePairingWorkflowDialog(
                mode = mode,
                onDismiss = onDismiss,
            )
        },
    )
}

@Composable
public fun DevicePairingUi(
    state: DevicePairingScreen.State,
    modifier: Modifier = Modifier,
    workflowDialogContent:
        @Composable
        (mode: DevicePairingScreen.Mode, onDismiss: () -> Unit) -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    var activeDialogMode by remember { mutableStateOf<DevicePairingScreen.Mode?>(null) }
    val showDeviceNameCard = state.showModeHeader || state.enrollOnly
    val showModeHeader =
        state !is DevicePairingScreen.State.DeviceManagement &&
            state.showModeHeader &&
            !state.enrollOnly

    if (state.enrollOnly) {
        EnrollOnlyPairingWizard(
            state = state,
            modifier = modifier,
            onOpenDialog = { activeDialogMode = it },
        )
    } else {
        Column(
            modifier =
                modifier
                    .devicePairingContainer(state)
                    .then(if (state.scrollable) Modifier.background(colors.surface) else Modifier)
                    .padding(if (state.scrollable && state.showModeHeader) spacing.xl else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (showDeviceNameCard) {
                CurrentDeviceNameHeaderCard(
                    deviceName = state.currentDeviceName,
                    onUpdateDeviceName = {
                        state.eventSink(DevicePairingScreen.Event.UpdateCurrentDeviceName(it))
                    },
                )
                Spacer(modifier = Modifier.height(spacing.md))
            }

            if (showModeHeader) {
                PairingModeHeader(state = state)
                Spacer(modifier = Modifier.height(spacing.md))
            }

            DevicePairingModeContent(
                state = state,
                onOpenDialog = { activeDialogMode = it },
            )
        }
    }

    activeDialogMode?.let { mode ->
        workflowDialogContent(mode) {
            activeDialogMode = null
            state.eventSink(
                DevicePairingScreen.Event.SetMode(DevicePairingScreen.Mode.DEVICE_MANAGEMENT),
            )
        }
    }
}

@Composable
private fun EnrollOnlyPairingWizard(
    state: DevicePairingScreen.State,
    modifier: Modifier = Modifier,
    onOpenDialog: (DevicePairingScreen.Mode) -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val isScanner = state is DevicePairingScreen.State.ScannerAuthorize
    val title =
        when {
            state.isAwaitingConfirmation -> "Verify pairing code"
            isScanner -> "Scan pairing QR code"
            else -> "Pair this device"
        }
    val canConfirmScanner =
        state is DevicePairingScreen.State.ScannerAuthorize &&
            state.isAwaitingConfirmation &&
            !state.isPairingSuccessful

    OnboardingWizardShell(
        onBack = { state.eventSink(DevicePairingScreen.Event.Back) },
        modifier = modifier,
        bottomBar = {
            EnrollOnlyPairingBottomBar(
                state = state,
                canConfirmScanner = canConfirmScanner,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LavaText(
                text = "Pair existing device",
                style =
                    typography.labelSmall.copy(
                        color = colors.accentPrimary,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
            LavaText(
                text = title,
                style =
                    typography.titleLarge.copy(
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold,
                    ),
            )
        }

        CurrentDeviceNameHeaderCard(
            deviceName = state.currentDeviceName,
            onUpdateDeviceName = {
                state.eventSink(DevicePairingScreen.Event.UpdateCurrentDeviceName(it))
            },
        )

        DevicePairingModeContent(
            state = state,
            onOpenDialog = onOpenDialog,
        )
    }
}

@Composable
private fun EnrollOnlyPairingBottomBar(
    state: DevicePairingScreen.State,
    canConfirmScanner: Boolean,
) {
    if (state is DevicePairingScreen.State.ScannerAuthorize) {
        val advertisedName =
            state.targetDeviceName ?: state.deviceNameInput.ifBlank { "Secondary Device" }
        WizardNavigationRow(
            backLabel = "Back",
            onBack = { state.eventSink(DevicePairingScreen.Event.Back) },
            nextLabel =
                when {
                    state.isAuthorizing -> "Authorizing..."
                    canConfirmScanner -> "Authorize"
                    else -> "Continue"
                },
            nextEnabled = canConfirmScanner && !state.isAuthorizing,
            onNext = {
                state.eventSink(DevicePairingScreen.Event.ConfirmAuthorization(advertisedName))
            },
        )
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LavaOutlinedButton(
                onClick = { state.eventSink(DevicePairingScreen.Event.Back) },
            ) {
                LavaText("Back")
            }
        }
    }
}

@Composable
private fun Modifier.devicePairingContainer(state: DevicePairingScreen.State): Modifier =
    if (state.scrollable) {
        fillMaxSize().verticalScroll(rememberScrollState())
    } else {
        fillMaxWidth()
    }

@Composable
private fun DevicePairingModeContent(
    state: DevicePairingScreen.State,
    onOpenDialog: (DevicePairingScreen.Mode) -> Unit,
) {
    when (state) {
        is DevicePairingScreen.State.HostEnroll -> HostEnrollmentPanel(state = state)
        is DevicePairingScreen.State.ScannerAuthorize -> ScannerAuthorizationPanel(state = state)
        is DevicePairingScreen.State.DeviceManagement ->
            DeviceManagementPanel(
                state = state,
                onPairNewDevice = { onOpenDialog(DevicePairingScreen.Mode.HOST_ENROLL) },
                onAuthorizeDevice = { onOpenDialog(DevicePairingScreen.Mode.SCANNER_AUTHORIZE) },
            )
    }
}

@Composable
private fun DevicePairingWorkflowDialog(
    mode: DevicePairingScreen.Mode,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val spacing = LavaTheme.spacing
    val isHostEnroll = mode == DevicePairingScreen.Mode.HOST_ENROLL

    LavaDialog(
        onDismissRequest = onDismiss,
        title = if (isHostEnroll) "Pair New Device" else "Authorize Device",
        subtitle =
            if (isHostEnroll) {
                "Scan the QR code or copy the pairing link from an existing device, then verify the code."
            } else {
                "Scan a pairing QR code or paste a pairing link, then verify the code before authorizing."
            },
        width = 520.dp,
    ) {
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
        ) {
            CircuitContent(
                screen =
                    DevicePairingScreen(
                        initialMode = mode,
                        showModeHeader = false,
                        scrollable = false,
                    ),
                key = mode.name,
            )
        }

        Spacer(modifier = Modifier.height(spacing.md))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            LavaOutlinedButton(onClick = onDismiss) {
                LavaText(
                    text = "Close",
                    style = typography.bodyMedium.copy(color = colors.textPrimary),
                )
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
