package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.ui.contracts.PeerKeyringScreen
import io.github.ptitjes.lava.ui.identity.qr.copyTextAsync
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ExportPublicPersonaDialog(
    dialog: PeerKeyringScreen.Dialog.ExportPublicPersona,
    onDismiss: () -> Unit,
    onSaveFile: (suggestedFileName: String, content: String) -> String? = ::savePublicPersonaFile,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var copiedText by remember(dialog.personaId) { mutableStateOf(false) }
    var copiedQr by remember(dialog.personaId) { mutableStateOf(false) }
    var savedFilePath by remember(dialog.personaId) { mutableStateOf<String?>(null) }

    val bundleState = rememberSyncedTextFieldState(value = dialog.bundleText, onValueChange = {})

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Export Contact's Public Persona",
        subtitle =
            "Export ${dialog.displayName}'s cached Inception and latest Persona statements " +
                "to help them recover on a replacement device.",
        width = 480.dp,
    ) {
        PersonaIdSection(personaId = dialog.personaId)

        val errorMessage = dialog.errorMessage
        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(spacing.md))
            LavaText(text = errorMessage, style = typography.bodySmall.copy(color = colors.error))
        } else {
            Spacer(modifier = Modifier.height(spacing.md))
            ExportPersonaBundleBody(
                qrPayload = dialog.qrPayload,
                bundleState = bundleState,
                savedFilePath = savedFilePath,
            )
        }

        Spacer(modifier = Modifier.height(spacing.lg))

        ExportPersonaDialogActions(
            hasBundle = errorMessage.isNullOrBlank() && dialog.bundleText.isNotBlank(),
            copiedText = copiedText,
            copiedQr = copiedQr,
            onCopyQr = {
                copyTextAsync(clipboard, coroutineScope, dialog.qrPayload)
                copiedQr = true
            },
            onCopyText = {
                copyTextAsync(clipboard, coroutineScope, dialog.bundleText)
                copiedText = true
            },
            onSaveFile = {
                savedFilePath =
                    onSaveFile(exportBundleFileName(dialog.personaId), dialog.bundleText)
            },
            onDismiss = onDismiss,
        )
    }
}

internal fun exportBundleFileName(personaId: String): String {
    val safeId =
        personaId
            .removePrefix("persona:")
            .filter { it.isLetterOrDigit() }
            .take(12)
            .ifBlank { "contact" }
    return "persona-$safeId.json"
}

@Composable
internal fun ExportPersonaBundleBody(
    qrPayload: String,
    bundleState: TextFieldState,
    savedFilePath: String?,
    label: String = "Public Persona Bundle (JSON)",
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Column {
        if (qrPayload.isNotBlank()) {
            ContactCardQrBox(payload = qrPayload)
            Spacer(modifier = Modifier.height(spacing.md))
        }

        LavaText(
            text = label,
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaTextArea(
            state = bundleState,
            readOnly = true,
            modifier = Modifier.fillMaxWidth().height(96.dp),
        )

        if (!savedFilePath.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(
                text = "Saved to $savedFilePath",
                style = typography.bodySmall.copy(color = colors.accentPrimary, fontSize = 11.sp),
            )
        }
    }
}

@Composable
private fun ExportPersonaDialogActions(
    hasBundle: Boolean,
    copiedText: Boolean,
    copiedQr: Boolean,
    onCopyQr: () -> Unit,
    onCopyText: () -> Unit,
    onSaveFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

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

        if (hasBundle) {
            Spacer(modifier = Modifier.width(spacing.xs))
            LavaOutlinedButton(onClick = onCopyQr) {
                LavaText(
                    text = if (copiedQr) "QR Copied!" else "Copy QR",
                    style = typography.bodySmall.copy(color = colors.textPrimary),
                )
            }

            Spacer(modifier = Modifier.width(spacing.xs))
            LavaOutlinedButton(onClick = onSaveFile) {
                LavaText(
                    text = "Save File",
                    style = typography.bodySmall.copy(color = colors.textPrimary),
                )
            }

            Spacer(modifier = Modifier.width(spacing.xs))
            LavaButton(onClick = onCopyText) {
                LavaText(
                    text = if (copiedText) "Copied!" else "Copy Bundle",
                    style = typography.bodySmall.copy(color = colors.textOnAccent),
                )
            }
        }
    }
}
