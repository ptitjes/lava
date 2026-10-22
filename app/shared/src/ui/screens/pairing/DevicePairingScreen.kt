package io.github.ptitjes.lava.ui.screens.pairing

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.serialization.Serializable

@Serializable
public enum class PairingMode {
    HOST_ENROLL,
    SCANNER_AUTHORIZE,
    DEVICE_MANAGEMENT,
}

@Serializable
public enum class PairingTab {
    QR_CODE,
    SAS_CODE,
    CAMERA_SCANNER,
    MANUAL_ENTRY,
}

@Serializable
public data class DevicePairingScreen(
    val initialMode: PairingMode = PairingMode.HOST_ENROLL,
) : Screen

public sealed interface DevicePairingUiEvent : CircuitUiEvent {
    public data class SetMode(val mode: PairingMode) : DevicePairingUiEvent
    public data class SelectTab(val tab: PairingTab) : DevicePairingUiEvent
    public data class StartHostEnrollment(val ttlSeconds: Long = 180) : DevicePairingUiEvent
    public data class ScanQrPayload(val uri: String) : DevicePairingUiEvent
    public data class UpdateSasInput(val code: String) : DevicePairingUiEvent
    public data class SetDeviceNameInput(val name: String) : DevicePairingUiEvent
    public data class ConfirmAuthorization(val deviceName: String) : DevicePairingUiEvent
    public data class RevokeDevice(val deviceId: String) : DevicePairingUiEvent
    public data object ToggleTorch : DevicePairingUiEvent
    public data class TickTimer(val remainingSeconds: Int) : DevicePairingUiEvent
    public data object CancelPairing : DevicePairingUiEvent
    public data object RefreshPairingPayload : DevicePairingUiEvent
}

public data class DevicePairingUiState(
    val localUser: UserIdentityState? = null,
    val mode: PairingMode = PairingMode.HOST_ENROLL,
    val selectedTab: PairingTab = PairingTab.QR_CODE,
    val pairingPayload: PairingPayloadState? = null,
    val remainingSeconds: Int = 180,
    val totalTtlSeconds: Int = 180,
    val countdownProgress: Float = 1.0f,
    val isExpired: Boolean = false,
    val sasCode: String = "",
    val sasInput: String = "",
    val isSasValid: Boolean = false,
    val scannedPayload: PairingPayloadState? = null,
    val targetDeviceFingerprint: String? = null,
    val deviceNameInput: String = "New Secondary Device",
    val isTorchEnabled: Boolean = false,
    val isAuthorizing: Boolean = false,
    val isPairingSuccessful: Boolean = false,
    val enrolledDevices: List<EnrolledDeviceState> = emptyList(),
    val errorMessage: String? = null,
    val eventSink: (DevicePairingUiEvent) -> Unit,
) : CircuitUiState
