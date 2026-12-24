package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.qr.LavaQrCode
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ShareContactCardDialog(
    uri: String,
    fingerprint: String,
    onDismiss: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Your Contact Card",
        subtitle = "Scan the QR code or copy your contact link to share with collaborators.",
        width = 400.dp,
    ) {
        if (uri.isNotBlank()) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LavaQrCode(
                    data = uri,
                    modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f),
                    contentDescription = "Contact card QR code",
                )
            }
            Spacer(modifier = Modifier.height(spacing.lg))
        }

        FingerprintSection(
            fingerprint = fingerprint,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(spacing.xxl))

        ShareDialogActions(
            isCopied = isCopied,
            onDismiss = onDismiss,
            onCopy = {
                if (uri.isNotBlank()) {
                    copyTextAsync(clipboard, coroutineScope, uri)
                    isCopied = true
                }
            },
        )
    }
}

@Composable
internal fun ContactCardQrBox(payload: String, size: Dp) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        LavaQrCode(
            data = payload,
            modifier = Modifier.size(size),
            contentDescription = "Contact card QR code",
        )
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
private fun FingerprintSection(
    fingerprint: String,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
                text = if (isCopied) "Copied!" else "Copy Contact Link",
                style = typography.bodyMedium.copy(color = colors.textOnAccent),
            )
        }
    }
}
