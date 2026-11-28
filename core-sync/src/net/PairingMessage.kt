package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.identity.DeviceCertificate
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import kotlinx.serialization.Serializable

/**
 * Live pairing frames exchanged over the Kuilt pairing Seam/Room between enrolling and authorizing
 * devices.
 */
@Serializable
public sealed interface PairingMessage {

    /**
     * Broadcast by the enrolling device upon connection to provide its public keys, SAS code, and
     * fingerprint.
     */
    @Serializable
    public data class EnrollingHello(
        val deviceSigningPublicKeyHex: String,
        val deviceEncryptionPublicKeyHex: String,
        val ephemeralPublicKeyHex: String,
        val deviceFingerprint: String,
        val sasCode: String,
        val deviceName: String = "Secondary Device",
    ) : PairingMessage

    /**
     * Transmitted by the authorizing device after user confirmation, carrying the signed
     * [DeviceCertificate] and master identity delegation back to the enrolling device.
     */
    @Serializable
    public data class AuthorizeDelegation(
        val userId: String,
        val masterPublicKeyHex: String,
        val deviceCertificate: DeviceCertificate,
        val deviceName: String,
        val personalSyncSecretHex: String? = null,
        val enrolledDevices: List<EnrolledDeviceState> = emptyList(),
    ) : PairingMessage

    /**
     * Acknowledgment transmitted by the enrolling device after successfully persisting the
     * delegation.
     */
    @Serializable
    public data class DelegationAck(
        val success: Boolean,
        val message: String? = null,
    ) : PairingMessage
}
