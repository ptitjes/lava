package io.github.ptitjes.lava.ui.identity.qr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.ui.kit.LavaInputOutline
import io.github.ptitjes.lava.ui.kit.LavaOutlinedButton
import io.github.ptitjes.lava.ui.kit.LavaSegment
import io.github.ptitjes.lava.ui.kit.LavaSegmentedControl
import io.github.ptitjes.lava.ui.kit.LavaText
import io.github.ptitjes.lava.ui.kit.LavaTextArea
import io.github.ptitjes.lava.ui.kit.qr.LavaQrCode
import io.github.ptitjes.lava.ui.kit.qr.LavaQrScanner
import io.github.ptitjes.lava.ui.kit.rememberSyncedTextFieldState
import io.github.ptitjes.lava.ui.theme.LavaTheme
import io.github.ptitjes.lava.ui.util.createClipEntry
import io.github.ptitjes.lava.ui.util.readClipEntryText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val QrDialogWidth: Dp = 400.dp
internal val QrCodeMaxSize: Dp = 300.dp

internal enum class QrImportTab {
    SCAN_QR,
    PASTE_LINK,
}

@Composable
internal fun QrCodeDisplay(
    data: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxSize: Dp = QrCodeMaxSize,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        LavaQrCode(
            data = data,
            modifier = Modifier.widthIn(max = maxSize).fillMaxWidth().aspectRatio(1f),
            contentDescription = contentDescription,
        )
    }
}

@Composable
internal fun QrDialogActionRow(
    dismissLabel: String?,
    onDismiss: (() -> Unit)?,
    modifier: Modifier = Modifier,
    primaryAction: (@Composable () -> Unit)? = null,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        if (dismissLabel != null && onDismiss != null) {
            LavaOutlinedButton(onClick = onDismiss) {
                LavaText(
                    text = dismissLabel,
                    style = typography.bodyMedium.copy(color = colors.textPrimary),
                )
            }
            if (primaryAction != null) {
                Spacer(modifier = Modifier.width(spacing.sm))
            }
        }
        primaryAction?.invoke()
    }
}

@Composable
internal fun QrImportTabSelector(
    selectedTab: QrImportTab,
    onSelectTab: (QrImportTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LavaTheme.spacing
    LavaSegmentedControl(
        segments =
            listOf(
                LavaSegment(
                    value = QrImportTab.SCAN_QR,
                    label = "Scan QR",
                ),
                LavaSegment(
                    value = QrImportTab.PASTE_LINK,
                    label = "Paste Link",
                ),
            ),
        selected = selectedTab,
        onSelect = onSelectTab,
        modifier = modifier.fillMaxWidth().padding(vertical = spacing.xs),
    )
}

@Composable
internal fun QrScannerContent(
    filter: (String) -> Boolean,
    onScanSuccess: (String) -> Unit,
    onFallbackToManual: () -> Unit,
    errorMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    LavaQrScanner(
        filter = filter,
        onScanSuccess = onScanSuccess,
        onFallbackToManual = onFallbackToManual,
        modifier = modifier.fillMaxWidth(),
    )

    if (!errorMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = errorMessage,
            style = typography.bodySmall.copy(color = colors.error, fontSize = 11.sp),
        )
    }
}

@Composable
internal fun QrPasteContent(
    inputText: String,
    onInputChange: (String) -> Unit,
    placeholderText: String,
    errorMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing
    val typography = LavaTheme.typography

    val textState =
        rememberSyncedTextFieldState(
            value = inputText,
            onValueChange = onInputChange,
        )

    LavaTextArea(
        state = textState,
        placeholder = {
            LavaText(
                placeholderText,
                style = typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        },
        outline =
            if (!errorMessage.isNullOrBlank()) LavaInputOutline.Error else LavaInputOutline.Normal,
        modifier = modifier.fillMaxWidth().height(96.dp),
    )

    if (!errorMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(spacing.xs))
        LavaText(
            text = errorMessage,
            style = typography.bodySmall.copy(color = colors.error, fontSize = 11.sp),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun copyTextAsync(
    clipboard: Clipboard,
    scope: CoroutineScope,
    text: String,
) {
    scope.launch {
        val _ = runSuspendCatching { clipboard.setClipEntry(createClipEntry(text)) }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun readClipboardText(clipboard: Clipboard): String? = runSuspendCatching {
    clipboard.getClipEntry()?.let { readClipEntryText(it) }
}
    .getOrNull()
    ?.trim()
