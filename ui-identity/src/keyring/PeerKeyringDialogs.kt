package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.identity.pairing.QrMatrixCanvas
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaInputOutline
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.LavaTextField
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ShareContactCardDialog(
    uri: String,
    fingerprint: String,
    personaId: String = "",
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }

    val uriState = rememberSyncedTextFieldState(value = uri, onValueChange = {})

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Your Contact Card",
        subtitle = "Share this self-contained Persona card or QR code with collaborators.",
    ) {
        if (personaId.isNotBlank()) {
            PersonaIdSection(personaId = personaId)
            Spacer(modifier = Modifier.height(spacing.sm))
        }

        FingerprintSection(fingerprint = fingerprint)

        if (uri.isNotBlank()) {
            Spacer(modifier = Modifier.height(spacing.md))
            ContactCardQrBox(payload = uri, size = 136.dp)
        }

        Spacer(modifier = Modifier.height(spacing.md))
        LavaText(
            text = "Contact Card Link",
            style =
                typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                ),
        )
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaTextField(state = uriState, readOnly = true, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(spacing.lg))

        ShareDialogActions(
            isCopied = isCopied,
            onDismiss = onDismiss,
            onCopy = {
                if (uri.isNotBlank()) copyTextAsync(clipboard, coroutineScope, uri)
                isCopied = true
            },
        )
    }
}

@Composable
internal fun ContactCardQrBox(payload: String, size: Dp) {
    val colors = LavaTheme.colors
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier =
                Modifier.clip(RoundedCornerShape(8.dp))
                    .background(Color.White)
                    .border(1.dp, colors.borderDefault, RoundedCornerShape(8.dp))
                    .padding(8.dp),
        ) {
            QrMatrixCanvas(payload = payload, modifier = Modifier.size(size))
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun copyTextAsync(
    clipboard: androidx.compose.ui.platform.Clipboard,
    scope: CoroutineScope,
    text: String,
) {
    scope.launch {
        val _ = runSuspendCatching { clipboard.setClipEntry(createClipEntry(text)) }
    }
}

@Composable
internal fun PersonaIdSection(personaId: String) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    LavaText(
        text = "Persona ID",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(2.dp))
    LavaText(
        text = personaId,
        style =
            typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                color = colors.textPrimary,
                fontSize = 11.sp,
            ),
    )
}

@Composable
private fun FingerprintSection(fingerprint: String) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    LavaText(
        text = "Fingerprint",
        style =
            typography.bodySmall.copy(
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
            ),
    )
    Spacer(modifier = Modifier.height(2.dp))
    LavaText(
        text = fingerprint,
        style =
            typography.bodyMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = colors.accentPrimary,
            ),
    )
}

@Composable
private fun ShareDialogActions(
    isCopied: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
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

        Spacer(modifier = Modifier.width(spacing.sm))

        LavaButton(onClick = onCopy) {
            LavaText(
                text = if (isCopied) "Copied!" else "Copy Link",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}

@Composable
internal fun ImportContactCardDialog(
    inputText: String,
    errorMessage: String?,
    onInputChange: (String) -> Unit,
    onImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val importState =
        rememberSyncedTextFieldState(
            value = inputText,
            onValueChange = onInputChange,
        )

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Import Contact Card",
        subtitle =
            "Paste a 'lava:user?...' contact link or JSON payload to verify its Inception and device keys.",
    ) {
        LavaTextArea(
            state = importState,
            placeholder = {
                LavaText(
                    "lava:user?p=persona:...&i=...&n=...",
                    style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            outline =
                if (!errorMessage.isNullOrBlank()) LavaInputOutline.Error
                else LavaInputOutline.Normal,
            modifier = Modifier.fillMaxWidth().height(96.dp),
        )

        if (!errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(spacing.xs))
            LavaText(
                text = errorMessage,
                style = typography.bodySmall.copy(color = colors.error, fontSize = 11.sp),
            )
        }

        Spacer(modifier = Modifier.height(spacing.lg))

        ImportDialogActions(
            canImport = inputText.isNotBlank(),
            onDismiss = onDismiss,
            onImport = { onImport(inputText) },
        )
    }
}

@Composable
private fun ImportDialogActions(
    canImport: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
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
                text = "Cancel",
                style = typography.bodyMedium.copy(color = colors.textPrimary),
            )
        }

        Spacer(modifier = Modifier.width(spacing.sm))

        LavaButton(
            onClick = onImport,
            enabled = canImport,
        ) {
            LavaText(
                text = "Import & Verify",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}
