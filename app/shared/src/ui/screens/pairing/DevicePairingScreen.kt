package io.github.ptitjes.lava.ui.screens.pairing

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import io.github.ptitjes.lava.core.repository.EnrolledDeviceState
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.serialization.Serializable

@Serializable
public data class DevicePairingScreen(
    val initialMode: Mode = Mode.HOST_ENROLL,
) : Screen {

    @Serializable
    public enum class Mode {
        HOST_ENROLL,
        SCANNER_AUTHORIZE,
        DEVICE_MANAGEMENT,
    }

    @Serializable
    public enum class Tab {
        QR_CODE,
        SAS_CODE,
        CAMERA_SCANNER,
        MANUAL_ENTRY,
    }

    public sealed interface Event : CircuitUiEvent {
        public data class SetMode(val mode: Mode) : Event
        public data class SelectTab(val tab: Tab) : Event
        public data class StartHostEnrollment(val ttlSeconds: Long = 180) : Event
        public data class ScanQrPayload(val uri: String) : Event
        public data class UpdateSasInput(val code: String) : Event
        public data class SetDeviceNameInput(val name: String) : Event
        public data class ConfirmAuthorization(val deviceName: String) : Event
        public data class RevokeDevice(val deviceId: String) : Event
        public data object ToggleTorch : Event
        public data class TickTimer(val remainingSeconds: Int) : Event
        public data object CancelPairing : Event
        public data object RefreshPairingPayload : Event
    }

    public data class State(
        val localUser: UserIdentityState? = null,
        val mode: Mode = Mode.HOST_ENROLL,
        val selectedTab: Tab = Tab.QR_CODE,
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
        val eventSink: (Event) -> Unit,
    ) : CircuitUiState
}

public typealias PairingMode = DevicePairingScreen.Mode
public typealias PairingTab = DevicePairingScreen.Tab
public typealias DevicePairingUiEvent = DevicePairingScreen.Event
public typealias DevicePairingUiState = DevicePairingScreen.State
