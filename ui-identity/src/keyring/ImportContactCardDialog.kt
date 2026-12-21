package io.github.ptitjes.lava.ui.identity.keyring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.identity.ContactCard
import io.github.ptitjes.lava.ui.kit.LavaButton
import io.github.ptitjes.lava.ui.kit.LavaDialog
import io.github.ptitjes.lava.ui.kit.LavaInputOutline
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.qr.LavaQrScanner
import io.github.ptitjes.lava.ui.kit.qr.LocalCameraQrScanningSupported
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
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
                if (isCameraQrScanningSupported) ImportContactCardTab.SCAN_QR
                else ImportContactCardTab.PASTE_LINK,
            )
        }

    LavaDialog(
        onDismissRequest = onDismiss,
        title = "Import Contact Card",
        subtitle =
            if (selectedTab == ImportContactCardTab.SCAN_QR) {
                "Scan a collaborator's Contact Card QR code with your camera."
            } else {
                "Paste a 'lava:user?...' contact link or JSON payload to verify its Inception and device keys."
            },
    ) {
        if (isCameraQrScanningSupported) {
            ImportContactCardTabSelector(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
            Spacer(modifier = Modifier.height(spacing.md))
        }

        if (isCameraQrScanningSupported && selectedTab == ImportContactCardTab.SCAN_QR) {
            ImportContactCardScannerContent(
                errorMessage = errorMessage,
                onImport = onImport,
                onFallbackToManual = { selectedTab = ImportContactCardTab.PASTE_LINK },
                onDismiss = onDismiss,
            )
        } else {
            ImportContactCardPasteContent(
                inputText = inputText,
                errorMessage = errorMessage,
                onInputChange = onInputChange,
                onImport = onImport,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun ImportContactCardScannerContent(
    errorMessage: String?,
    onImport: (String) -> Unit,
    onFallbackToManual: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaQrScanner(
        filter = { isContactCardPayload(it) },
        onScanSuccess = { payload -> onImport(payload) },
        onFallbackToManual = onFallbackToManual,
        modifier = Modifier.padding(vertical = spacing.sm),
    )

    if (!errorMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = errorMessage,
            style = typography.bodySmall.copy(color = colors.error, fontSize = 11.sp),
        )
    }

    Spacer(modifier = Modifier.height(spacing.lg))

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
    }
}

@Composable
private fun ImportContactCardPasteContent(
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

    LavaTextArea(
        state = importState,
        placeholder = {
            LavaText(
                "lava:user?p=persona:...&i=...&n=...",
                style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        },
        outline =
            if (!errorMessage.isNullOrBlank()) LavaInputOutline.Error else LavaInputOutline.Normal,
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

internal enum class ImportContactCardTab {
    SCAN_QR,
    PASTE_LINK,
}

@Composable
private fun ImportContactCardTabSelector(
    selectedTab: ImportContactCardTab,
    onSelectTab: (ImportContactCardTab) -> Unit,
) {
    val spacing = LavaTheme.spacing
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(
                    value = ImportContactCardTab.SCAN_QR,
                    label = "Scan QR",
                ),
                LavaSegment(
                    value = ImportContactCardTab.PASTE_LINK,
                    label = "Paste Link",
                ),
            ),
        selected = selectedTab,
        onSelect = onSelectTab,
        modifier = Modifier.padding(vertical = spacing.xs),
    )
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
