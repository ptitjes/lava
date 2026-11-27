package io.github.ptitjes.lava.ui.screens.onboarding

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(CreateLocalVaultScreen::class, AppScope::class)
@Composable
public fun CreateLocalVaultUi(
    state: CreateLocalVaultScreen.State,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().background(LavaTheme.colors.surface).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                StepHeader(step = state.step)

                when (state.step) {
                    CreateLocalVaultScreen.Step.RECOVERY_PHRASE -> RecoveryPhraseStep(state)
                    CreateLocalVaultScreen.Step.NAMES -> NamesStep(state)
                    CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE -> BiometricStep(state)
                }

                if (state.errorMessage != null) {
                    BasicText(
                        text = state.errorMessage,
                        style = TextStyle(color = LavaTheme.colors.error, fontSize = 13.sp),
                    )
                }
            }

            when (state.step) {
                CreateLocalVaultScreen.Step.RECOVERY_PHRASE ->
                    WizardNavigationRow(
                        backLabel = "Back",
                        onBack = { state.eventSink(CreateLocalVaultScreen.Event.Back) },
                        nextLabel = "Continue",
                        nextEnabled = state.canAdvanceFromPhrase,
                        onNext = { state.eventSink(CreateLocalVaultScreen.Event.NextFromPhrase) },
                    )
                CreateLocalVaultScreen.Step.NAMES ->
                    WizardNavigationRow(
                        backLabel = "Back",
                        onBack = { state.eventSink(CreateLocalVaultScreen.Event.Back) },
                        nextLabel = "Continue",
                        nextEnabled = state.canAdvanceFromNames,
                        onNext = { state.eventSink(CreateLocalVaultScreen.Event.NextFromNames) },
                    )
                CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE ->
                    WizardNavigationRow(
                        backLabel = "Back",
                        onBack = { state.eventSink(CreateLocalVaultScreen.Event.Back) },
                        nextLabel = if (state.isSubmitting) "Creating..." else "Create Vault",
                        nextEnabled = !state.isSubmitting,
                        onNext = { state.eventSink(CreateLocalVaultScreen.Event.Complete) },
                    )
            }
        }
    }
}

@Composable
private fun StepHeader(step: CreateLocalVaultScreen.Step) {
    val stepNumber =
        when (step) {
            CreateLocalVaultScreen.Step.RECOVERY_PHRASE -> 1
            CreateLocalVaultScreen.Step.NAMES -> 2
            CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE -> 3
        }
    val title =
        when (step) {
            CreateLocalVaultScreen.Step.RECOVERY_PHRASE -> "Save your recovery phrase"
            CreateLocalVaultScreen.Step.NAMES -> "Name your profile and device"
            CreateLocalVaultScreen.Step.BIOMETRIC_PREFERENCE -> "Biometric lock"
        }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText(
            text = "Step $stepNumber of 3",
            style =
                TextStyle(
                    color = LavaTheme.colors.accentPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
        )
        BasicText(
            text = title,
            style =
                TextStyle(
                    color = LavaTheme.colors.textPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun RecoveryPhraseStep(state: CreateLocalVaultScreen.State) {
    val clipboardManager = LocalClipboardManager.current

    BasicText(
        text =
            "Write down or save these 24 words in a password manager. You will need them to restore your vault.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    val gridShape = RoundedCornerShape(10.dp)
    RecoveryPhraseGrid(words = state.recoveryWords, shape = gridShape)

    WizardButton(
        text = if (state.isPhraseCopied) "Copied!" else "Copy recovery phrase",
        primary = false,
        enabled = state.recoveryWords.isNotEmpty(),
        onClick = {
            clipboardManager.setText(AnnotatedString(state.recoveryWords.joinToString(" ")))
            state.eventSink(CreateLocalVaultScreen.Event.CopyPhrase)
        },
    )

    SavedPhraseCheckbox(
        checked = state.hasSavedPhrase,
        onToggle = {
            state.eventSink(CreateLocalVaultScreen.Event.ToggleSavedPhrase(!state.hasSavedPhrase))
        },
    )
}

@Composable
private fun RecoveryPhraseGrid(
    words: List<String>,
    shape: RoundedCornerShape,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .background(LavaTheme.colors.surfaceElevated, shape)
                .border(1.dp, LavaTheme.colors.borderSubtle, shape)
                .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        words.chunked(4).forEachIndexed { rowIndex, rowWords ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowWords.forEachIndexed { colIndex, word ->
                    val wordNumber = rowIndex * 4 + colIndex + 1
                    Box(
                        modifier =
                            Modifier.weight(1f)
                                .background(LavaTheme.colors.surface, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        BasicText(
                            text = "$wordNumber. $word",
                            style =
                                TextStyle(
                                    color = LavaTheme.colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedPhraseCheckbox(
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Checkbox, onClick = onToggle)
                .semantics {
                    toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                }
                .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier.size(18.dp)
                    .background(
                        if (checked) LavaTheme.colors.accentPrimary
                        else LavaTheme.colors.surfaceElevated,
                        RoundedCornerShape(4.dp),
                    )
                    .border(
                        1.dp,
                        if (checked) LavaTheme.colors.accentPrimary
                        else LavaTheme.colors.borderSubtle,
                        RoundedCornerShape(4.dp),
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                BasicText(
                    text = "✓",
                    style =
                        TextStyle(
                            color = LavaTheme.colors.surface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                )
            }
        }
        BasicText(
            text = "I have saved my recovery phrase",
            style = TextStyle(color = LavaTheme.colors.textPrimary, fontSize = 14.sp),
        )
    }
}

@Composable
private fun NamesStep(state: CreateLocalVaultScreen.State) {
    BasicText(
        text = "Choose a display name for your profile and confirm the name for this device.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    WizardTextField(
        label = "Display Name",
        value = state.displayName,
        placeholder = "e.g. Alice",
        onValueChange = { state.eventSink(CreateLocalVaultScreen.Event.UpdateDisplayName(it)) },
    )

    WizardTextField(
        label = "Device Name",
        value = state.deviceName,
        placeholder = "e.g. MacBook Pro",
        error = state.deviceNameError,
        onValueChange = { state.eventSink(CreateLocalVaultScreen.Event.UpdateDeviceName(it)) },
    )
}

@Composable
private fun BiometricStep(state: CreateLocalVaultScreen.State) {
    BasicText(
        text =
            "Protect your local vault with fingerprint or biometric authentication when supported on this device.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    BiometricToggleCard(
        enabled = state.biometricLockEnabled,
        onToggle = {
            state.eventSink(
                CreateLocalVaultScreen.Event.ToggleBiometricLock(!state.biometricLockEnabled),
            )
        },
    )
}

@Composable
internal fun BiometricToggleCard(
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val cardShape = RoundedCornerShape(10.dp)
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .clip(cardShape)
                .background(LavaTheme.colors.surfaceElevated, cardShape)
                .border(1.dp, LavaTheme.colors.borderSubtle, cardShape)
                .clickable(role = Role.Switch, onClick = onToggle)
                .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicText(
                text = "Enable biometric lock",
                style =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    ),
            )
            BasicText(
                text =
                    if (enabled) "Enabled for this device"
                    else "Disabled (you can change this later in Settings)",
                style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 12.sp),
            )
        }
        BasicText(
            text = if (enabled) "ON" else "OFF",
            style =
                TextStyle(
                    color =
                        if (enabled) LavaTheme.colors.accentPrimary
                        else LavaTheme.colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
        )
    }
}

@Composable
internal fun WizardTextField(
    label: String,
    value: String,
    placeholder: String,
    error: String? = null,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(
            text = label,
            style =
                TextStyle(
                    color = LavaTheme.colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                ),
        )
        val shape = RoundedCornerShape(8.dp)
        Box(
            modifier =
                Modifier.fillMaxWidth()
                    .background(LavaTheme.colors.surfaceElevated, shape)
                    .border(
                        1.dp,
                        if (error != null) LavaTheme.colors.error
                        else LavaTheme.colors.borderSubtle,
                        shape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty()) {
                BasicText(
                    text = placeholder,
                    style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 14.sp),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = LavaTheme.colors.textPrimary, fontSize = 14.sp),
                cursorBrush = SolidColor(LavaTheme.colors.accentPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (error != null) {
            BasicText(
                text = error,
                style = TextStyle(color = LavaTheme.colors.error, fontSize = 12.sp),
            )
        }
    }
}

@Composable
internal fun WizardNavigationRow(
    backLabel: String,
    onBack: () -> Unit,
    nextLabel: String,
    nextEnabled: Boolean,
    onNext: () -> Unit,
) {
    Spacer(modifier = Modifier.height(4.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WizardButton(text = backLabel, primary = false, enabled = true, onClick = onBack)
        WizardButton(text = nextLabel, primary = true, enabled = nextEnabled, onClick = onNext)
    }
}

@Composable
private fun WizardButton(
    text: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val bgColor =
        if (primary && enabled) LavaTheme.colors.accentPrimary else LavaTheme.colors.surfaceElevated
    val textColor =
        when {
            primary && enabled -> LavaTheme.colors.surface
            enabled -> LavaTheme.colors.textPrimary
            else -> LavaTheme.colors.textSecondary
        }
    Box(
        modifier =
            Modifier.clip(shape)
                .background(bgColor, shape)
                .then(
                    if (!primary) Modifier.border(1.dp, LavaTheme.colors.borderSubtle, shape)
                    else Modifier,
                )
                .then(
                    if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick)
                    else Modifier,
                )
                .padding(horizontal = if (primary) 18.dp else 14.dp, vertical = 10.dp),
    ) {
        BasicText(
            text = text,
            style =
                TextStyle(
                    color = textColor,
                    fontSize = if (primary) 14.sp else 13.sp,
                    fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium,
                ),
        )
    }
}
