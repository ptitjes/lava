package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.ui.identity.qr.QrDialogActionRow
import io.github.ptitjes.lava.ui.identity.qr.QrDialogWidth
import io.github.ptitjes.lava.ui.identity.qr.QrImportTab
import io.github.ptitjes.lava.ui.identity.qr.QrImportTabSelector
import io.github.ptitjes.lava.ui.identity.qr.QrPasteContent
import io.github.ptitjes.lava.ui.identity.qr.QrScannerContent
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.qr.LocalCameraQrScanningSupported
import io.github.ptitjes.lava.ui.theme.LavaTheme

@Composable
internal fun ImportContactCardDialog(
    inputText: String,
    errorMessage: String?,
    onInputChange: (String) -> Unit,
    onImport: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val spacing = LavaTheme.spacing
    val isCameraQrScanningSupported = LocalCameraQrScanningSupported.current

    var selectedTab by
        remember(isCameraQrScanningSupported) {
            mutableStateOf(
                if (isCameraQrScanningSupported) QrImportTab.SCAN_QR else QrImportTab.PASTE_LINK,
            )
        }

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Import Contact Card",
        subtitle =
            if (selectedTab == QrImportTab.SCAN_QR) {
                "Scan a collaborator's Contact Card QR code."
            } else {
                "Paste a 'lava:user?...' contact link or JSON payload."
            },
        width = QrDialogWidth,
    ) {
        if (isCameraQrScanningSupported) {
            QrImportTabSelector(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
            Spacer(modifier = Modifier.height(spacing.md))
        }

        if (isCameraQrScanningSupported && selectedTab == QrImportTab.SCAN_QR) {
            QrScannerContent(
                filter = { isContactCardPayload(it) },
                onScanSuccess = { payload -> onImport(payload) },
                onFallbackToManual = { selectedTab = QrImportTab.PASTE_LINK },
                errorMessage = errorMessage,
            )
            Spacer(modifier = Modifier.height(spacing.lg))
            QrDialogActionRow(
                dismissLabel = "Cancel",
                onDismiss = onDismiss,
            )
        } else {
            QrPasteContent(
                inputText = inputText,
                onInputChange = onInputChange,
                placeholderText = "lava:user?...",
                errorMessage = errorMessage,
            )
            Spacer(modifier = Modifier.height(spacing.lg))
            ImportDialogActions(
                canImport = inputText.isNotBlank(),
                onDismiss = onDismiss,
                onImport = { onImport(inputText) },
            )
        }
    }
}

internal fun isContactCardPayload(payload: String): Boolean {
    val trimmed = payload.trim()
    return trimmed.startsWith("lava:user?") ||
        (trimmed.startsWith("{") &&
            trimmed.endsWith("}") &&
            runCatching { ContactCard.parse(trimmed) }.isSuccess)
}

@Composable
private fun ImportDialogActions(
    canImport: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = LavaTheme.colors
    val typography = LavaTheme.typography

    QrDialogActionRow(
        dismissLabel = "Cancel",
        onDismiss = onDismiss,
        primaryAction = {
            LavaButton(
                onClick = onImport,
                enabled = canImport,
            ) {
                LavaText(
                    text = "Import & Verify",
                    style = typography.bodyMedium.copy(color = colors.textOnAccent),
                )
            }
        },
    )
}
