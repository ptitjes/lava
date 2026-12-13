package io.github.ptitjes.lava.core.identity

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.foundation.util.runBlockingPlatform
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKey
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp

/**
 * Persona-ready cryptographic identity for the local physical device.
 *
 * Encapsulates Kuilt's non-exportable P-256 [DeviceKey] from `DeviceKeyStore`, signing and
 * verifying device-authored payloads via domain-separated [signApp] and [verifyApp] with versioned
 * domain contexts.
 */
public interface DeviceIdentity {
    public val deviceKey: DeviceKey
    public val didKey: DidKey
        get() = deviceKey.id

    /** Deterministic compact CRDT ReplicaId derived from this device's DidKey. */
    public val replicaId: ReplicaId

    public suspend fun signApp(context: String, data: ByteArray): ByteArray =
        deviceKey.signApp(context, data)

    public suspend fun verifyApp(context: String, data: ByteArray, signature: ByteArray): Boolean =
        didKey.verifyApp(context, data, signature)

    public companion object {
        public const val CONTEXT_COMMIT_V1: String = "lava.commit.v1"
        public const val CONTEXT_PAIRING_V1: String = "lava.pairing.v1"

        public suspend fun verifyApp(
            didKey: DidKey,
            context: String,
            data: ByteArray,
            signature: ByteArray,
        ): Boolean = didKey.verifyApp(context, data, signature)
    }
}

public class LavaDeviceIdentity(
    override val deviceKey: DeviceKey,
) : DeviceIdentity {
    override val replicaId: ReplicaId = didKey.toReplicaId()
}

public fun DeviceIdentity(deviceKey: DeviceKey): DeviceIdentity = LavaDeviceIdentity(deviceKey)

/** Deterministically derives a 16-character lowercase hex [ReplicaId] from [DidKey]. */
public fun DidKey.toReplicaId(): ReplicaId {
    val hash =
        runBlockingPlatform(Dispatchers.Default) {
            CryptographyProvider.Default.get(SHA256).hasher().hash(value.encodeToByteArray())
        }
    return ReplicaId(hash.toHexString().take(16).lowercase())
}
