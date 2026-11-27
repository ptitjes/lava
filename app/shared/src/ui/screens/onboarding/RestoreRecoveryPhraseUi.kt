package io.github.ptitjes.lava.ui.screens.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slack.circuit.codegen.annotations.CircuitInject
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.ui.theme.LavaTheme

@CircuitInject(RestoreRecoveryPhraseScreen::class, AppScope::class)
@Composable
public fun RestoreRecoveryPhraseUi(
    state: RestoreRecoveryPhraseScreen.State,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(LavaTheme.colors.surface)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RestoreStepHeader(state.step)

            if (state.errorMessage != null) {
                BasicText(
                    text = state.errorMessage,
                    style = TextStyle(color = LavaTheme.colors.error, fontSize = 13.sp),
                )
            }

            when (state.step) {
                RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE -> RestorePhraseStep(state)
                RestoreRecoveryPhraseScreen.Step.NAMES -> RestoreNamesStep(state)
                RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE -> RestoreBiometricStep(state)
            }
        }
    }
}

@Composable
private fun RestoreStepHeader(step: RestoreRecoveryPhraseScreen.Step) {
    val stepNumber = step.ordinal + 1
    val title =
        when (step) {
            RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE -> "Enter your recovery phrase"
            RestoreRecoveryPhraseScreen.Step.NAMES -> "Name your profile and device"
            RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE -> "Biometric lock"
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

@Composable
private fun RestorePhraseStep(state: RestoreRecoveryPhraseScreen.State) {
    BasicText(
        text =
            "Enter or paste your 24-word recovery phrase separated by spaces to restore your identity on this device.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    PhraseInputField(
        phraseInput = state.phraseInput,
        phraseError = state.phraseError,
        onValueChange = {
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(it))
        },
    )

    WizardNavigationRow(
        backLabel = "Back",
        onBack = { state.eventSink(RestoreRecoveryPhraseScreen.Event.Back) },
        nextLabel = if (state.isValidatingPhrase) "Validating..." else "Continue",
        nextEnabled = state.canAdvanceFromPhrase,
        onNext = { state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase) },
    )
}

@Composable
private fun PhraseInputField(
    phraseInput: String,
    phraseError: String?,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(
            text = "24-Word Recovery Phrase",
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
                    .heightIn(min = 120.dp)
                    .background(LavaTheme.colors.surfaceElevated, shape)
                    .border(
                        1.dp,
                        if (phraseError != null) LavaTheme.colors.error
                        else LavaTheme.colors.borderSubtle,
                        shape,
                    )
                    .padding(12.dp),
        ) {
            if (phraseInput.isEmpty()) {
                BasicText(
                    text = "word1 word2 word3 ... word24",
                    style =
                        TextStyle(
                            color = LavaTheme.colors.textSecondary,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                )
            }
            BasicTextField(
                value = phraseInput,
                onValueChange = onValueChange,
                textStyle =
                    TextStyle(
                        color = LavaTheme.colors.textPrimary,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                cursorBrush = SolidColor(LavaTheme.colors.accentPrimary),
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
            )
        }
        if (phraseError != null) {
            BasicText(
                text = phraseError,
                style = TextStyle(color = LavaTheme.colors.error, fontSize = 12.sp),
            )
        }
    }
}

@Composable
private fun RestoreNamesStep(state: RestoreRecoveryPhraseScreen.State) {
    BasicText(
        text = "Choose a display name for your profile and confirm the name for this device.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    WizardTextField(
        label = "Display Name",
        value = state.displayName,
        placeholder = "e.g. Alice",
        onValueChange = {
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDisplayName(it))
        },
    )

    WizardTextField(
        label = "Device Name",
        value = state.deviceName,
        placeholder = "e.g. MacBook Pro",
        error = state.deviceNameError,
        onValueChange = {
            state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDeviceName(it))
        },
    )

    WizardNavigationRow(
        backLabel = "Back",
        onBack = { state.eventSink(RestoreRecoveryPhraseScreen.Event.Back) },
        nextLabel = "Continue",
        nextEnabled = state.canAdvanceFromNames,
        onNext = { state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromNames) },
    )
}

@Composable
private fun RestoreBiometricStep(state: RestoreRecoveryPhraseScreen.State) {
    BasicText(
        text =
            "Protect your local vault with fingerprint or biometric authentication when supported on this device.",
        style = TextStyle(color = LavaTheme.colors.textSecondary, fontSize = 13.sp),
    )

    BiometricToggleCard(
        enabled = state.biometricLockEnabled,
        onToggle = {
            state.eventSink(
                RestoreRecoveryPhraseScreen.Event.ToggleBiometricLock(
                    !state.biometricLockEnabled,
                ),
            )
        },
    )

    Spacer(modifier = Modifier.height(4.dp))

    WizardNavigationRow(
        backLabel = "Back",
        onBack = { state.eventSink(RestoreRecoveryPhraseScreen.Event.Back) },
        nextLabel = if (state.isSubmitting) "Restoring..." else "Restore Vault",
        nextEnabled = !state.isSubmitting,
        onNext = { state.eventSink(RestoreRecoveryPhraseScreen.Event.Complete) },
    )
}
