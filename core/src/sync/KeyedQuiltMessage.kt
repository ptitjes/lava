package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.document.util.crdt.CausalWatermark
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Per-key sequence acknowledgement entry carried in [KeyedQuiltMessage.AckBatch]. */
@Serializable
public data class KeySeqAck<K>(
    public val key: K,
    public val origin: ReplicaId,
    public val ackedSeq: Long,
)

/**
 * CBOR wire protocol messages for [KeyedQuilter], multiplexed over [us.tractat.kuilt.core.MuxSeam]
 * channel tag `0x00`.
 */
@Serializable
public sealed interface KeyedQuiltMessage<K> {

    @Serializable
    public data class Delta<K>(
        public val key: K,
        public val origin: ReplicaId,
        public val seq: Long,
        public val payload: ByteArray,
    ) : KeyedQuiltMessage<K> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Delta<*>) return false
            return key == other.key &&
                origin == other.origin &&
                seq == other.seq &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = key?.hashCode() ?: 0
            result = 31 * result + origin.hashCode()
            result = 31 * result + seq.hashCode()
            result = 31 * result + payload.contentHashCode()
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
        public val inlineSummaries: Map<K, EntitySyncSummary>,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class KeyDigestRequest<K>(
        public val keys: List<K>? = null,
    ) : KeyedQuiltMessage<K>

    @Serializable
    public data class KeyDigest<K>(
        public val summaries: Map<K, EntitySyncSummary>,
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
    ) : KeyedQuiltMessage<K> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SyncResponse<*>) return false
            return key == other.key &&
                priority == other.priority &&
                payload.contentEquals(other.payload) &&
                isFullState == other.isFullState
        }

        override fun hashCode(): Int {
            var result = key?.hashCode() ?: 0
            result = 31 * result + priority
            result = 31 * result + payload.contentHashCode()
            result = 31 * result + isFullState.hashCode()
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
