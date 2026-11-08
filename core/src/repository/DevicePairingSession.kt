package io.github.ptitjes.lava.core.repository

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.StateFlow

public sealed interface DevicePairingState {
    public data object Idle : DevicePairingState

    public data class Advertising(val payload: PairingPayloadState) : DevicePairingState

    public data class Connecting(val rendezvousToken: String) : DevicePairingState

    public data class WaitingForEnrollingDevice(val rendezvousToken: String) : DevicePairingState

    public data class WaitingForConfirmation(
        val rendezvousToken: String,
        val sasCode: String,
        val deviceFingerprint: String,
        val deviceName: String,
        val deviceSigningPubKeyHex: String,
        val deviceEncryptionPubKeyHex: String,
    ) : DevicePairingState

    public data class Delegating(val rendezvousToken: String) : DevicePairingState

    public data object Completed : DevicePairingState

    public data class Failed(val message: String) : DevicePairingState

    public data object Cancelled : DevicePairingState
}

public interface DevicePairingSession : AutoCloseable {
    public val state: StateFlow<DevicePairingState>

    public suspend fun awaitCompletion(timeout: Duration = 30.seconds): Result<Unit>

    public suspend fun confirmDelegation(customDeviceName: String? = null) {}
}
