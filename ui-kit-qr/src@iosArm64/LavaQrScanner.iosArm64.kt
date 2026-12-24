package io.github.ptitjes.lava.ui.kit.qr

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.ptitjes.lava.ui.theme.LavaTheme
import org.ncgroup.kscan.BarcodeFormat
import org.ncgroup.kscan.BarcodeResult
import org.ncgroup.kscan.ScannerController
import org.ncgroup.kscan.ScannerView
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusDenied
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVAuthorizationStatusRestricted
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

public actual val isCameraQrScanningSupported: Boolean = true

@Composable
public actual fun LavaQrScanner(
    modifier: Modifier,
    filter: (String) -> Boolean,
    onScanSuccess: (String) -> Unit,
    onScanError: ((Throwable) -> Unit)?,
    onFallbackToManual: (() -> Unit)?,
) {
    val colors = LavaTheme.colors
    val spacing = LavaTheme.spacing

    var permissionStatus by remember {
        mutableStateOf(AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo))
    }

    LaunchedEffect(Unit) {
        if (permissionStatus == AVAuthorizationStatusNotDetermined) {
            AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { _ ->
                permissionStatus = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)
            }
        }
    }

    if (permissionStatus == AVAuthorizationStatusDenied || permissionStatus == AVAuthorizationStatusRestricted) {
        QrScannerPermissionDeniedCard(
            onOpenSettings = {
                val settingsUrl = NSURL.URLWithString(UIApplicationOpenSettingsURLString)
                if (settingsUrl != null && UIApplication.sharedApplication.canOpenURL(settingsUrl)) {
                    UIApplication.sharedApplication.openURL(settingsUrl)
                }
            },
            onFallbackToManual = onFallbackToManual,
            modifier = modifier,
        )
        return
    }

    val scannerController = remember { ScannerController() }
    var scanSessionKey by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Align QR code within frame") }
    var hasScanned by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val shape = RoundedCornerShape(16.dp)
        Box(
            modifier =
                Modifier
                    .widthIn(max = 300.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(shape)
                    .background(colors.surface)
                    .border(2.dp, colors.accentPrimary.copy(alpha = 0.8f), shape),
            contentAlignment = Alignment.Center,
        ) {
            key(scanSessionKey) {
                ScannerView(
                    codeTypes = listOf(BarcodeFormat.FORMAT_QR_CODE),
                    scannerController = scannerController,
                    filter = { barcode -> filter(barcode.data) },
                    result = { result ->
                        when (result) {
                            is BarcodeResult.OnSuccess -> {
                                if (filter(result.barcode.data)) {
                                    hasScanned = true
                                    statusText = "QR code scanned"
                                    onScanSuccess(result.barcode.data)
                                }
                            }
                            is BarcodeResult.OnFailed -> {
                                statusText = "Scan failed: ${result.exception.message ?: "Unknown error"}"
                                onScanError?.invoke(result.exception)
                            }
                        }
                    },
                )
            }
            QrScannerViewfinderOverlay()
        }

        Spacer(modifier = Modifier.height(spacing.md))

        QrScannerControlBar(
            statusText = statusText,
            isTorchSupported = true,
            isTorchEnabled = scannerController.torchEnabled,
            onToggleTorch = {
                scannerController.setTorch(!scannerController.torchEnabled)
            },
            onScanAgain = {
                hasScanned = false
                statusText = "Align QR code within frame"
                scanSessionKey++
            },
        )
    }
}
