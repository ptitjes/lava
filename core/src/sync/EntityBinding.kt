package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.document.util.crdt.CausalWatermark
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Compact sync summary for a replicated entity, used in [KeyedQuiltMessage.CollectionDigest] and
 * [KeyedQuiltMessage.KeyDigest].
 */
@kotlinx.serialization.Serializable
public data class EntitySyncSummary(
    public val priority: Int,
    public val watermark: CausalWatermark,
    public val stateRoot: Long,
)

/** Result of decoding and merging a remote state or delta into a local [EntityBinding]. */
public data class MergeOutcome(
    public val changed: Boolean,
    public val summary: EntitySyncSummary,
)

/** A local delta payload produced for entity [key]. */
public data class KeyedDelta<K>(
    public val key: K,
    public val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeyedDelta<*>) return false
        return key == other.key && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = key?.hashCode() ?: 0
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/**
 * Type-erased binding to a single replicated CRDT entity, decoupling [KeyedQuilter] from concrete
 * [Quilted] state types and star-projection casts.
 */
public interface EntityBinding : AutoCloseable {
    public fun summary(): EntitySyncSummary

    public suspend fun encodeFullState(): ByteArray

    public suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray?

    public suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome

    public suspend fun compact(cut: CutFrontier): ByteArray?
}

/** Provides entity summaries and on-demand [EntityBinding]s for keys of type [K]. */
public interface KeyedEntityProvider<K> {
    public fun listSummaries(): Map<K, EntitySyncSummary>

    public suspend fun openBinding(key: K): EntityBinding?
}

/**
 * Strongly-typed [EntityBinding] implementation for any [Quilted] state [S], avoiding `Quilted<*>`
 * star-projection casts.
 */
@OptIn(ExperimentalSerializationApi::class)
public class TypedEntityBinding<S : Quilted<S>>(
    private val serializer: KSerializer<S>,
    private val getState: () -> S,
    private val mergeState: suspend (S) -> Boolean,
    private val computeSummary: (S) -> EntitySyncSummary,
    private val sliceState: (suspend (S, CausalWatermark) -> S?)? = null,
    private val compactState: (suspend (S, CutFrontier) -> S?)? = null,
    private val cbor: Cbor = DefaultKeyedQuiltCbor,
    private val onClose: () -> Unit = {},
) : EntityBinding {

    override fun summary(): EntitySyncSummary = computeSummary(getState())

    override suspend fun encodeFullState(): ByteArray =
        cbor.encodeToByteArray(serializer, getState())

    override suspend fun encodeSliceSince(watermark: CausalWatermark): ByteArray? {
        val slicer = sliceState ?: return null
        val slice = slicer(getState(), watermark) ?: return null
        return cbor.encodeToByteArray(serializer, slice)
    }

    override suspend fun decodeAndMerge(bytes: ByteArray): MergeOutcome {
        val incoming = cbor.decodeFromByteArray(serializer, bytes)
        val changed = mergeState(incoming)
        return MergeOutcome(changed = changed, summary = computeSummary(getState()))
    }

    override suspend fun compact(cut: CutFrontier): ByteArray? {
        val compactor = compactState ?: return null
        val delta = compactor(getState(), cut) ?: return null
        return cbor.encodeToByteArray(serializer, delta)
    }

    override fun close() {
        onClose()
    }
}

@OptIn(ExperimentalSerializationApi::class)
internal val DefaultKeyedQuiltCbor: Cbor = Cbor { ignoreUnknownKeys = true }
