package io.github.ptitjes.lava.core.identity

import io.github.ptitjes.lava.core.repository.DevicePairingSession
import io.github.ptitjes.lava.core.repository.PairingPayloadState

/**
 * Top-level coordinator for interactive device pairing, QR generation, SAS code verification, and
 * cryptographic delegation over ephemeral pairing rooms.
 */
public interface DevicePairingCoordinator : AutoCloseable {
    public suspend fun generatePairingPayload(ttlSeconds: Long = 180): PairingPayloadState

    public suspend fun startPairingHostSession(payload: PairingPayloadState): DevicePairingSession

    public suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession

    public suspend fun createPairingJoinerSession(pairingUri: String): DevicePairingSession

    public suspend fun executeHost(
        payload: PairingPayloadState,
        onPairingCompleted: (suspend () -> Unit)? = null,
    ): AutoCloseable

    public suspend fun executeJoin(
        pairingUri: String,
        deviceName: String,
    ): Boolean

    public fun verifySasCode(sasCode: String, payload: PairingPayloadState): Boolean =
        sasCode.trim() == payload.sasCode.trim()

    override fun close() {}
}
