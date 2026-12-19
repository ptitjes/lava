package io.github.ptitjes.lava.core.identity

public interface DevicePairingCoordinator : AutoCloseable {
    override fun close() {}

    public suspend fun generatePairingPayload(ttlSeconds: Long = 180): PairingPayloadState

    public suspend fun startPairingHostSession(
        payload: PairingPayloadState,
    ): DevicePairingSession

    public suspend fun startPairingHostSession(
        payload: PairingPayloadState,
        deviceName: String?,
    ): DevicePairingSession = startPairingHostSession(payload)

    public suspend fun createPairingJoinerSession(
        payload: PairingPayloadState,
    ): DevicePairingSession

    public suspend fun createPairingJoinerSession(
        pairingUri: String,
        deviceName: String = "Remote Device",
    ): DevicePairingSession

    public suspend fun executeHost(
        payload: PairingPayloadState,
        onPairingCompleted: (suspend () -> Unit)? = null,
    ): AutoCloseable

    public suspend fun executeJoin(
        pairingUri: String,
        deviceName: String = "Remote Device",
    ): Boolean

    public fun verifySasCode(sasCode: String, payload: PairingPayloadState): Boolean =
        sasCode.trim() == payload.sasCode.trim()
}
