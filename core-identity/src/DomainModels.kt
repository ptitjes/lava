package io.github.ptitjes.lava.core.identity

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId

@Serializable
public data class UserIdentityState(
    public val userId: String,
    public val masterPublicKeyHex: String,
    public val deviceDidKey: String? = null,
    public val deviceSigningPublicKeyHex: String? = deviceDidKey,
    public val deviceEncryptionPublicKeyHex: String? = null,
)

@Serializable
public data class ContactCardState(
    public val personaId: String,
    public val compactInceptionHex: String = "",
    public val displayName: String,
    public val activeDeviceSealAnnouncements: List<DeviceSealAnnouncement> = emptyList(),
    public val rendezvousHint: String? = null,
    public val verifiedAt: Long = 0L,
) {
    public val userId: String
        get() = personaId
}

@Serializable
public data class StoredProfileIdentity(
    public val peerId: ReplicaId,
    public val masterPrivateKeyHex: String? = null,
    public val masterPublicKeyHex: String,
    public val deviceDidKey: String? = null,
    public val deviceSigningPrivateKeyHex: String? = null,
    public val deviceSigningPublicKeyHex: String? = deviceDidKey,
    public val deviceEncryptionPrivateKeyHex: String,
    public val deviceEncryptionPublicKeyHex: String,
    public val personalSyncSecretHex: String? = null,
    public val personaId: String? = null,
    public val inceptionWireHex: String? = null,
    public val deviceSealAnnouncementJson: String? = null,
)

@Serializable
public data class EnrolledDeviceState(
    public val deviceId: String,
    public val deviceName: String,
    public val deviceDidKey: String = deviceId,
    public val deviceSigningPublicKeyHex: String = deviceDidKey,
    public val deviceEncryptionPublicKeyHex: String,
    public val enrolledAt: Long = 0L,
    public val isRevoked: Boolean = false,
    public val isCurrentDevice: Boolean = false,
    public val signatureHex: String? = null,
    public val sealAnnouncement: DeviceSealAnnouncement? = null,
)

public sealed interface DeviceRevocationResult {
    public data class Revoked(
        public val deviceDidKey: String,
        public val hostsToTell: List<String>,
    ) : DeviceRevocationResult

    public data class Refused(
        public val reason: String,
    ) : DeviceRevocationResult
}

@Serializable
public enum class PersonaAnomalyKind {
    FORK,
    UNEXPECTED_ENDORSEMENT,
}

@Serializable
public data class PersonaAnomalyRecord(
    public val id: String,
    public val personaId: String,
    public val kind: PersonaAnomalyKind,
    public val deviceDidKey: String,
    public val proposerDidKey: String? = null,
    public val statementHashHex: String,
    public val secondStatementHashHex: String? = null,
    public val detectedAtMillis: Long,
    public val acknowledged: Boolean = false,
)

@Serializable
public data class PairingPayloadState(
    public val rendezvousToken: String,
    public val masterPublicKeyHex: String,
    public val sasCode: String,
    public val expiresAt: Long,
    public val pairingUri: String = "",
    public val ephemeralPublicKeyHex: String = "",
    public val deviceFingerprint: String = "",
    public val deviceSigningPublicKeyHex: String = "",
    public val deviceEncryptionPublicKeyHex: String = "",
    public val tlsPin: String = "",
)

public sealed interface DevicePairingState {
    public data object Idle : DevicePairingState

    public data class Advertising(public val payload: PairingPayloadState) : DevicePairingState

    public data class Connecting(public val rendezvousToken: String) : DevicePairingState

    public data class WaitingForEnrollingDevice(public val rendezvousToken: String) :
        DevicePairingState

    public data class WaitingForConfirmation(
        public val rendezvousToken: String,
        public val sasCode: String,
        public val deviceFingerprint: String,
        public val deviceName: String,
        public val deviceSigningPubKeyHex: String,
        public val deviceEncryptionPubKeyHex: String,
    ) : DevicePairingState

    public data class Delegating(public val rendezvousToken: String) : DevicePairingState

    public data object Completed : DevicePairingState

    public data class Failed(public val message: String) : DevicePairingState

    public data object Cancelled : DevicePairingState
}

public interface DevicePairingSession : AutoCloseable {
    public val state: StateFlow<DevicePairingState>

    public suspend fun awaitCompletion(timeout: Duration = 30.seconds): Result<Unit>

    public suspend fun confirmDelegation(customDeviceName: String? = null) {}

    public suspend fun confirmDelegation(
        customDeviceName: String? = null,
        verifiedSasCode: String? = null,
    ) {
        confirmDelegation(customDeviceName)
    }

    public suspend fun rejectSasMismatch(reason: String = "SAS code mismatch") {
        close()
    }

    public fun updateLocalDeviceName(name: String) {}
}
