package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import io.github.ptitjes.lava.ui.identity.qr.QrCodeDisplay
import io.github.ptitjes.lava.ui.identity.qr.QrDialogActionRow
import io.github.ptitjes.lava.ui.identity.qr.QrDialogWidth
import io.github.ptitjes.lava.ui.identity.qr.copyTextAsync
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.theme.LavaTheme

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
        width = QrDialogWidth,
    ) {
        if (uri.isNotBlank()) {
            QrCodeDisplay(
                data = uri,
                contentDescription = "Contact card QR code",
            )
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

internal val StandardQrCodeMaxSize: Dp = 300.dp

@Composable
internal fun ContactCardQrBox(payload: String, maxSize: Dp = StandardQrCodeMaxSize) {
    QrCodeDisplay(
        data = payload,
        contentDescription = "Contact card QR code",
        maxSize = maxSize,
    )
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
    val typography = LavaTheme.typography

    QrDialogActionRow(
        dismissLabel = "Close",
        onDismiss = onDismiss,
        primaryAction = {
            LavaButton(onClick = onCopy) {
                LavaText(
                    text = if (isCopied) "Copied!" else "Copy Contact Link",
                    style = typography.bodyMedium.copy(color = colors.textOnAccent),
                )
            }
        },
    )
}
