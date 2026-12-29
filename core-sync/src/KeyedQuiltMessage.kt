package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Per-key sequence acknowledgement entry carried in [KeyedQuiltMessage.AckBatch]. */
@Serializable
internal data class KeySeqAck<K>(
    public val key: K,
    public val origin: ReplicaId,
    public val ackedSeq: Long,
)

/**
 * Compact per-key digest summary carried in [KeyedQuiltMessage.CollectionDigest] and
 * [KeyedQuiltMessage.KeyDigest].
 */
@Serializable
internal data class KeyDigestSummary(
    public val priority: Int,
    public val stateRoot: Long,
)

/** Cryptographic signature metadata attached to outbound [Delta] and [SyncResponse] frames. */
@Serializable
internal data class CommitSignature(
    public val authorPersonaId: String,
    public val signerDeviceDidKey: String,
    public val signatureBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CommitSignature) return false
        return authorPersonaId == other.authorPersonaId &&
            signerDeviceDidKey == other.signerDeviceDidKey &&
            signatureBytes.contentEquals(other.signatureBytes)
    }

    override fun hashCode(): Int {
        var result = authorPersonaId.hashCode()
        result = 31 * result + signerDeviceDidKey.hashCode()
        result = 31 * result + signatureBytes.contentHashCode()
        return result
    }
}

/**
 * CBOR wire protocol messages for [KeyedQuilter], multiplexed over [us.tractat.kuilt.core.MuxSeam]
 * channel tag `0x00`.
 */
@Serializable
internal sealed interface KeyedQuiltMessage<K> {

    @Serializable
    public data class Delta<K>(
        public val key: K,
        public val origin: ReplicaId,
        public val seq: Long,
        public val payload: ByteArray,
        public val signature: CommitSignature? = null,
    ) : KeyedQuiltMessage<K> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Delta<*>) return false
            return key == other.key &&
                origin == other.origin &&
                seq == other.seq &&
                payload.contentEquals(other.payload) &&
                signature == other.signature
        }

        override fun hashCode(): Int {
            var result = key?.hashCode() ?: 0
            result = 31 * result + origin.hashCode()
            result = 31 * result + seq.hashCode()
            result = 31 * result + payload.contentHashCode()
            result = 31 * result + (signature?.hashCode() ?: 0)
            return result
        }
    }

    @Serializable
    public data class AckBatch<K>(
        public val acks: List<KeySeqAck<K>>,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class Resend<K>(
        public val key: K,
        public val origin: ReplicaId,
        public val fromSeq: Long,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class CollectionDigest<K>(
        public val collectionRoot: Long,
        public val inlineSummaries: Map<K, KeyDigestSummary>,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class KeyDigestRequest<K>(
        public val keys: List<K>? = null,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class KeyDigest<K>(
        public val summaries: Map<K, KeyDigestSummary>,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class SyncRequest<K>(
        public val key: K,
        public val priority: Int,
        public val watermark: CausalWatermark? = null,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class SyncResponse<K>(
        public val key: K,
        public val priority: Int,
        public val payload: ByteArray,
        public val isFullState: Boolean,
        public val signature: CommitSignature? = null,
    ) : KeyedQuiltMessage<K> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SyncResponse<*>) return false
            return key == other.key &&
                priority == other.priority &&
                payload.contentEquals(other.payload) &&
                isFullState == other.isFullState &&
                signature == other.signature
        }

        override fun hashCode(): Int {
            var result = key?.hashCode() ?: 0
            result = 31 * result + priority
            result = 31 * result + payload.contentHashCode()
            result = 31 * result + isFullState.hashCode()
            result = 31 * result + (signature?.hashCode() ?: 0)
            return result
        }
    }

    @Serializable
    public data class Delivered<K>(
        public val delivered: Map<K, VersionVector>,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class DeliveredRequest<K>(
        public val keys: List<K>,
    ) : KeyedQuiltMessage<K>
}
