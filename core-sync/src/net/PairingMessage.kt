package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.identity.DeviceSealAnnouncement
import io.github.ptitjes.lava.core.identity.EnrolledDeviceState
import kotlinx.serialization.Serializable

/**
 * Live pairing frames exchanged over the Kuilt Ephemeral Room between enrolling and authorizing
 * devices.
 */
@Serializable
internal sealed interface PairingMessage {

    /**
     * Sent by the authorizing device with its ephemeral P-256 ECDH public key and an AES-GCM
     * encrypted [AuthorizerHelloBody] proving possession of the QR-derived shared secret.
     */
    @Serializable
    public data class AuthorizerHello(
        val ephemeralPublicKeyHex: String,
        val encryptedBodyHex: String,
    ) : PairingMessage

    /**
     * Sent by the enrolling device after completing QR-pinned P-256 ECDH, carrying an AES-GCM
     * encrypted [EnrollingHelloBody] with its fresh [PersonaDeviceKey], sealing key, and signed
     * [DeviceSealAnnouncement].
     */
    @Serializable
    public data class EnrollingHello(
        val encryptedBodyHex: String,
    ) : PairingMessage

    /**
     * Sent by the authorizing device after SAS confirmation and `PersonaStore.endorse`, carrying an
     * AES-GCM encrypted [AuthorizeDelegationBody] with `PersonaGraph.statements`,
     * `PersonalSyncSecret`, and active `Root Content Key`s.
     */
    @Serializable
    public data class AuthorizeDelegation(
        val encryptedBodyHex: String,
    ) : PairingMessage

    /**
     * Acknowledgment transmitted by the enrolling device after successfully adopting the Persona
     * and persisting all transferred credentials.
     */
    @Serializable
    public data class DelegationAck(
        val success: Boolean,
        val message: String? = null,
    ) : PairingMessage

    /** Rejection/abort notification (e.g., on SAS mismatch). */
    @Serializable
    public data class PairingRejected(
        val reason: String,
    ) : PairingMessage
}

@Serializable
internal data class AuthorizerHelloBody(
    val personaId: String,
)

@Serializable
internal data class EnrollingHelloBody(
    val didKey: String,
    val personaSealingKeyHex: String,
    val sealPublicKeyHex: String,
    val deviceSealAnnouncement: DeviceSealAnnouncement,
    val deviceFingerprint: String,
    val sasCode: String,
    val deviceName: String,
    val transportDeviceDidKey: String,
)

@Serializable
internal data class TransferredRootKey(
    val rootId: String,
    val epoch: Long,
    val keyHex: String,
    val rootName: String? = null,
    val isShared: Boolean = false,
)

@Serializable
internal data class AuthorizeDelegationBody(
    val personaId: String,
    val personaStatementsWireHex: List<String>,
    val deviceName: String,
    val personalSyncSecretHex: String,
    val rootContentKeys: List<TransferredRootKey> = emptyList(),
    val deviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    val enrolledDevices: List<EnrolledDeviceState> = emptyList(),
)
