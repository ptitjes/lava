package io.github.ptitjes.lava.ui.contracts

import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import com.slack.circuit.runtime.screen.Screen
import com.slack.circuit.serialization.CircuitSerializable
import dev.zacsweers.metro.AppScope
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import io.github.ptitjes.lava.core.identity.PairingPayloadState
import io.github.ptitjes.lava.core.identity.UserIdentityState
import kotlinx.serialization.Serializable

@CircuitSerializable(AppScope::class)
public data class DevicePairingScreen(
    val initialMode: Mode = Mode.HOST_ENROLL,
    val enrollOnly: Boolean = false,
    val showModeHeader: Boolean = true,
    val scrollable: Boolean = true,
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
        public data class UpdateCurrentDeviceName(val name: String) : Event

        public data class SetMode(val mode: Mode) : Event

        public data class SelectTab(val tab: Tab) : Event

        public data class StartHostEnrollment(val ttlSeconds: Long = 180) : Event

        public data class ScanQrPayload(val uri: String) : Event

        public data class UpdateSasInput(val code: String) : Event

        public data class SetDeviceNameInput(val name: String) : Event

        public data class ConfirmAuthorization(val deviceName: String = "") : Event

        public data object RejectSasMismatch : Event

        public data class RevokeDevice(val deviceId: String) : Event

        public data class AcknowledgeAnomaly(val anomalyId: String) : Event

        public data object ToggleTorch : Event

        public data class TickTimer(val remainingSeconds: Int) : Event

        public data object CancelPairing : Event

        public data object RefreshPairingPayload : Event

        public data object Back : Event
    }

    public sealed interface State : CircuitUiState {
        public val currentDeviceName: String
        public val localUser: UserIdentityState?
        public val mode: Mode
        public val enrollOnly: Boolean
            get() = false

        public val showModeHeader: Boolean
            get() = true

        public val scrollable: Boolean
            get() = true

        public val isPairingSuccessful: Boolean
            get() = false

        public val errorMessage: String?
            get() = null

        public val eventSink: (Event) -> Unit

        public val pairingPayload: PairingPayloadState?
            get() = null

        public val remainingSeconds: Int
            get() = 0

        public val totalTtlSeconds: Int
            get() = 0

        public val countdownProgress: Float
            get() = 0f

        public val isExpired: Boolean
            get() = false

        public val sasCode: String
            get() = ""

        public val scannedPayload: PairingPayloadState?
            get() = null

        public val targetDeviceFingerprint: String?
            get() = null

        public val targetDeviceName: String?
            get() = null

        public val deviceNameInput: String
            get() = ""

        public val sasInput: String
            get() = ""

        public val isSasValid: Boolean
            get() = false

        public val isTorchEnabled: Boolean
            get() = false

        public val isAuthorizing: Boolean
            get() = false

        public val enrolledDevices: List<EnrolledDeviceState>
            get() = emptyList()

        public val revocationFeedback: RevocationFeedback?
            get() = null

        public val personaAnomalies: List<PersonaAnomalyBannerItem>
            get() = emptyList()

        public val selectedTab: Tab
            get() = Tab.QR_CODE

        public data class HostEnroll(
            override val currentDeviceName: String = "Lava Device",
            override val localUser: UserIdentityState? = null,
            override val scrollable: Boolean = true,
            override val enrollOnly: Boolean = false,
            override val showModeHeader: Boolean = true,
            override val selectedTab: Tab = Tab.QR_CODE,
            override val pairingPayload: PairingPayloadState? = null,
            override val remainingSeconds: Int = 180,
            override val totalTtlSeconds: Int = 180,
            override val countdownProgress: Float = 1.0f,
            override val isExpired: Boolean = false,
            override val sasCode: String = "",
            override val targetDeviceFingerprint: String? = null,
            override val isPairingSuccessful: Boolean = false,
            override val errorMessage: String? = null,
            override val eventSink: (Event) -> Unit,
        ) : State {
            override val mode: Mode
                get() = Mode.HOST_ENROLL
        }

        public data class ScannerAuthorize(
            override val currentDeviceName: String = "Lava Device",
            override val localUser: UserIdentityState? = null,
            override val scrollable: Boolean = true,
            override val enrollOnly: Boolean = false,
            override val showModeHeader: Boolean = true,
            override val selectedTab: Tab = Tab.CAMERA_SCANNER,
            override val scannedPayload: PairingPayloadState? = null,
            override val targetDeviceFingerprint: String? = null,
            override val targetDeviceName: String? = null,
            override val deviceNameInput: String = "New Secondary Device",
            override val sasCode: String = "",
            override val sasInput: String = "",
            override val isSasValid: Boolean = false,
            override val isTorchEnabled: Boolean = false,
            override val isAuthorizing: Boolean = false,
            override val isPairingSuccessful: Boolean = false,
            override val errorMessage: String? = null,
            override val eventSink: (Event) -> Unit,
        ) : State {
            override val mode: Mode
                get() = Mode.SCANNER_AUTHORIZE
        }

        public data class DeviceManagement(
            override val currentDeviceName: String = "Lava Device",
            override val localUser: UserIdentityState? = null,
            override val scrollable: Boolean = true,
            override val enrolledDevices: List<EnrolledDeviceState> = emptyList(),
            override val revocationFeedback: RevocationFeedback? = null,
            override val personaAnomalies: List<PersonaAnomalyBannerItem> = emptyList(),
            override val isPairingSuccessful: Boolean = false,
            override val errorMessage: String? = null,
            override val eventSink: (Event) -> Unit,
        ) : State {
            override val mode: Mode
                get() = Mode.DEVICE_MANAGEMENT
        }

        public companion object {
            public operator fun invoke(
                currentDeviceName: String = "Lava Device",
                localUser: UserIdentityState? = null,
                mode: Mode = Mode.HOST_ENROLL,
                selectedTab: Tab =
                    if (mode == Mode.SCANNER_AUTHORIZE) Tab.CAMERA_SCANNER else Tab.QR_CODE,
                pairingPayload: PairingPayloadState? = null,
                remainingSeconds: Int = 180,
                totalTtlSeconds: Int = 180,
                countdownProgress: Float = 1.0f,
                isExpired: Boolean = false,
                sasCode: String = "",
                sasInput: String = "",
                isSasValid: Boolean = false,
                scannedPayload: PairingPayloadState? = null,
                targetDeviceFingerprint: String? = null,
                targetDeviceName: String? = null,
                deviceNameInput: String = "New Secondary Device",
                isTorchEnabled: Boolean = false,
                isAuthorizing: Boolean = false,
                isPairingSuccessful: Boolean = false,
                enrolledDevices: List<EnrolledDeviceState> = emptyList(),
                revocationFeedback: RevocationFeedback? = null,
                personaAnomalies: List<PersonaAnomalyBannerItem> = emptyList(),
                errorMessage: String? = null,
                eventSink: (Event) -> Unit = {},
            ): State =
                when (mode) {
                    Mode.HOST_ENROLL ->
                        HostEnroll(
                            currentDeviceName = currentDeviceName,
                            localUser = localUser,
                            selectedTab = selectedTab,
                            pairingPayload = pairingPayload,
                            remainingSeconds = remainingSeconds,
                            totalTtlSeconds = totalTtlSeconds,
                            countdownProgress = countdownProgress,
                            isExpired = isExpired,
                            sasCode = sasCode,
                            targetDeviceFingerprint = targetDeviceFingerprint,
                            isPairingSuccessful = isPairingSuccessful,
                            errorMessage = errorMessage,
                            eventSink = eventSink,
                        )
                    Mode.SCANNER_AUTHORIZE ->
                        ScannerAuthorize(
                            currentDeviceName = currentDeviceName,
                            localUser = localUser,
                            selectedTab = selectedTab,
                            scannedPayload = scannedPayload,
                            targetDeviceFingerprint = targetDeviceFingerprint,
                            targetDeviceName = targetDeviceName,
                            deviceNameInput = deviceNameInput,
                            sasCode = sasCode,
                            sasInput = sasInput,
                            isSasValid = isSasValid,
                            isTorchEnabled = isTorchEnabled,
                            isAuthorizing = isAuthorizing,
                            isPairingSuccessful = isPairingSuccessful,
                            errorMessage = errorMessage,
                            eventSink = eventSink,
                        )
                    Mode.DEVICE_MANAGEMENT ->
                        DeviceManagement(
                            currentDeviceName = currentDeviceName,
                            localUser = localUser,
                            enrolledDevices = enrolledDevices,
                            revocationFeedback = revocationFeedback,
                            personaAnomalies = personaAnomalies,
                            isPairingSuccessful = isPairingSuccessful,
                            errorMessage = errorMessage,
                            eventSink = eventSink,
                        )
                }
        }
    }

    @kotlinx.serialization.Serializable
    public data class RevocationFeedback(
        public val revokedDeviceDidKey: String,
        public val revokedDeviceName: String,
        public val hostsToTell: List<String> = emptyList(),
    )
}
