package io.github.ptitjes.lava.ui.identity.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import io.github.ptitjes.lava.ui.identity.keyring.ExportPersonaBundleBody
import io.github.ptitjes.lava.ui.identity.keyring.PersonaIdSection
import io.github.ptitjes.lava.ui.identity.keyring.copyTextAsync
import io.github.ptitjes.lava.ui.identity.keyring.exportBundleFileName
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun WizardBottomBar(state: CreateLocalVaultScreen.State) {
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
        CreateLocalVaultScreen.Step.INCEPTION_BUNDLE ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LavaButton(
                    onClick = { state.eventSink(CreateLocalVaultScreen.Event.FinishOnboarding) },
                ) {
                    LavaText("Open Workbench")
                }
            }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun InceptionBundleStep(
    state: CreateLocalVaultScreen.State,
    onSaveFile: (suggestedFileName: String, content: String) -> String?,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    LavaText(
        text =
            "Your vault is ready. Save this non-secret public Inception bundle alongside your " +
                "24-word recovery phrase so you can restore on a replacement device even offline.",
        style = typography.bodySmall.copy(color = colors.textSecondary),
    )

    val personaId = state.personaId.orEmpty()
    if (personaId.isNotBlank()) {
        PersonaIdSection(personaId = personaId)
    }

    val bundleText = state.inceptionBundleText.orEmpty()
    val qrPayload = state.inceptionBundleQrPayload.orEmpty()
    val bundleState = rememberSyncedTextFieldState(value = bundleText, onValueChange = {})

    ExportPersonaBundleBody(
        qrPayload = qrPayload,
        bundleState = bundleState,
        savedFilePath = state.savedBundleFilePath,
        label = "Public Inception Bundle (JSON)",
    )

    InceptionBundleActionRow(
        state = state,
        qrPayload = qrPayload,
        bundleText = bundleText,
        personaId = personaId,
        onCopy = { payload -> copyTextAsync(clipboard, coroutineScope, payload) },
        onSaveFile = onSaveFile,
    )
}

@Composable
private fun InceptionBundleActionRow(
    state: CreateLocalVaultScreen.State,
    qrPayload: String,
    bundleText: String,
    personaId: String,
    onCopy: (String) -> Unit,
    onSaveFile: (suggestedFileName: String, content: String) -> String?,
) {
    val spacing = LavaTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LavaOutlinedButton(
            onClick = {
                if (qrPayload.isNotBlank()) onCopy(qrPayload)
                state.eventSink(CreateLocalVaultScreen.Event.CopyInceptionBundleQr)
            },
            enabled = qrPayload.isNotBlank(),
        ) {
            LavaText(if (state.isBundleQrCopied) "QR Copied!" else "Copy QR")
        }

        LavaOutlinedButton(
            onClick = {
                val path = onSaveFile(exportBundleFileName(personaId), bundleText)
                state.eventSink(CreateLocalVaultScreen.Event.SavedInceptionBundleFile(path))
            },
            enabled = bundleText.isNotBlank(),
        ) {
            LavaText("Save File")
        }

        LavaOutlinedButton(
            onClick = {
                if (bundleText.isNotBlank()) onCopy(bundleText)
                state.eventSink(CreateLocalVaultScreen.Event.CopyInceptionBundle)
            },
            enabled = bundleText.isNotBlank(),
        ) {
            LavaText(if (state.isBundleCopied) "Copied!" else "Copy Bundle")
        }
    }
}
