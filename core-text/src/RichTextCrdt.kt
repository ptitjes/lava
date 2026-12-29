package io.github.ptitjes.lava.core.text

import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.SliceOutcome
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.RichTextItem
import io.github.ptitjes.lava.core.text.base.SpanAnchorType
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.crdt.MutationResult
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.StampedAttribute
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.crdt.insertAllAt
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier

/**
 * Immutable CRDT state for rich-text documents with block boundaries, paired anchors, and
 * lattice-merged block and span attributes.
 *
 * Speaks exclusively in terms of `entityIndex: Int`, [FugueId],
 * [io.github.ptitjes.lava.core.text.base.BlockId], and [SpanId]. All character-index (`index: Int`)
 * and `(line, column)` ([io.github.ptitjes.lava.core.text.base.Position]) coordinate resolutions
 * and span range queries live on [RichTextRope].
 *
 * Backed by [UndoableFugue] over [RichTextItem] and
 * [io.github.ptitjes.lava.core.text.crdt.AttributeMap].
 */
@Serializable(with = RichTextCrdtSerializer::class)
public class RichTextCrdt<Block : Quilted<Block>, Span : Quilted<Span>>(
    public val fugue: UndoableFugue<RichTextItem> = UndoableFugue.empty(),
    public val blockAttributes: AttributeMap<BlockId, Block> = AttributeMap.empty(),
    public val spanAttributes: AttributeMap<SpanId, Span> = AttributeMap.empty(),
) : DocumentCrdt<RichTextCrdt<Block, Span>> {

    public constructor(
        baseSequence: Fugue<RichTextItem> = Fugue.empty(),
        blockAttributes: AttributeMap<BlockId, Block> = AttributeMap.empty(),
        spanAttributes: AttributeMap<SpanId, Span> = AttributeMap.empty(),
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(
        fugue = UndoableFugue(baseSequence, deletions),
        blockAttributes = blockAttributes,
        spanAttributes = spanAttributes,
    )

    public constructor(
        baseSequence: Fugue<RichTextItem>,
        attributes: AttributeMap<SpanId, Span>,
        deletions: ReversibleDeletions<FugueId> = ReversibleDeletions.empty(),
    ) : this(
        fugue = UndoableFugue(baseSequence, deletions),
        blockAttributes = AttributeMap.empty(),
        spanAttributes = attributes,
    )

    public val baseSequence: Fugue<RichTextItem>
        get() = fugue.baseSequence

    public val deletions: ReversibleDeletions<FugueId>
        get() = fugue.deletions

    public val entityCount: Int
        get() = baseSequence.size

    override fun maxLamport(): Long =
        maxOf(fugue.maxLamport(), blockAttributes.maxLamport(), spanAttributes.maxLamport())

    private fun nextLamport(): Long = maxLamport() + 1L

    private fun <V> LWWRegister<V>.isStampedBy(replicaId: ReplicaId): Boolean =
        this.replicaId == replicaId && !isUnstamped() && !isSentinel()

    private fun isFullyStampedBy(value: Any?, replicaId: ReplicaId): Boolean =
        when (value) {
            is MdBlock ->
                value.kindRegister.isStampedBy(replicaId) &&
                    value.wrappersRegister.isStampedBy(replicaId)
            is MdLdBlock ->
                isFullyStampedBy(value.markdown, replicaId) &&
                    value.ldRegister.isStampedBy(replicaId) &&
                    value.prefixRegister.isStampedBy(replicaId)
            is MdSpan -> value.styleRegister.isStampedBy(replicaId)
            is MdLdSpan.Formatting -> isFullyStampedBy(value.mdSpan, replicaId)
            is MdLdSpan.Semantic -> value.payloadRegister.isStampedBy(replicaId)
            else -> false
        }

    @Suppress("UNCHECKED_CAST")
    private fun <T> stampIfApplicable(
        value: T,
        previous: T?,
        replicaId: ReplicaId,
        baseLamport: Long,
    ): T =
        if (value is StampedAttribute<*>) {
            val stamped = value as StampedAttribute<T>
            stamped.stamp(
                previous = previous,
                lamport = maxOf(baseLamport, stamped.lamport) + 1L,
                replicaId = replicaId,
            )
        } else {
            value
        }

    /**
     * Return visible text content as a [String] (derived from non-deleted [RichTextItem.Text] and
     * [RichTextItem.BlockBreak] items).
     */
    public fun text(): String {
        if (baseSequence.size == 0) return ""
        val sb = StringBuilder()
        for (item in fugue.toList()) {
            when (item) {
                is RichTextItem.Text -> sb.append(item.char)
                is RichTextItem.BlockBreak -> sb.append('\n')
                is RichTextItem.SpanAnchor -> Unit
            }
        }
        return sb.toString()
    }

    /** Number of visible characters in the sequence. */
    public val length: Int
        get() {
            if (baseSequence.size == 0) return 0
            var count = 0
            for (op in baseSequence.operations()) {
                if (
                    op is FugueOp.Insert<RichTextItem> &&
                        (op.value is RichTextItem.Text || op.value is RichTextItem.BlockBreak) &&
                        !deletions.isDeleted(op.id)
                ) {
                    count++
                }
            }
            return count
        }

    internal fun allItems(): List<RichTextItem> = baseSequence.toList()

    internal fun visibleItems(): List<RichTextItem> = fugue.toList()

    internal fun visibleOps(): List<FugueOp.Insert<RichTextItem>> = fugue.visibleOps()

    public fun isDeleted(id: FugueId): Boolean = fugue.isDeleted(id)

    public fun deletingPeers(id: FugueId): Set<ReplicaId> = fugue.deletingPeers(id)

    public fun allDeletedIds(): Set<FugueId> = fugue.allDeletedIds()

    public fun blockAttribute(blockId: BlockId): Block? = blockAttributes[blockId]

    public fun spanAttribute(spanId: SpanId): Span? = spanAttributes[spanId]

    // -------------------------------------------------------------------------
    // Entity-Index & ID Mutators returning EditResult
    // -------------------------------------------------------------------------

    /**
     * Insert a single [RichTextItem] at `baseSequence` [entityIndex] (in `0..baseSequence.size`).
     */
    public fun insertItem(
        replicaId: ReplicaId,
        entityIndex: Int,
        item: RichTextItem,
    ): MutationResult<RichTextCrdt<Block, Span>, FugueId> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        val (newFugue, insertOp) = fugue.insertAt(replicaId, entityIndex, item)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty<RichTextItem>().apply(insertOp),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), insertOp.id)
    }

    /** Insert a character at `baseSequence` [entityIndex] (in `0..baseSequence.size`). */
    public fun insertChar(
        replicaId: ReplicaId,
        entityIndex: Int,
        ch: Char,
    ): MutationResult<RichTextCrdt<Block, Span>, FugueId> =
        insertItem(replicaId, entityIndex, RichTextItem.Text(ch))

    /**
     * Insert a contiguous list of [RichTextItem]s starting at `baseSequence` [entityIndex] (in
     * `0..baseSequence.size`).
     */
    public fun insertItems(
        replicaId: ReplicaId,
        entityIndex: Int,
        items: List<RichTextItem>,
    ): MutationResult<RichTextCrdt<Block, Span>, List<FugueId>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        if (items.isEmpty()) {
            return MutationResult(this, Patch(empty()), emptyList())
        }

        val result = baseSequence.insertAllAt(replicaId, entityIndex, items)
        val batchMaxLamport = result.ops.lastOrNull()?.id?.lamport ?: 0L
        val newFugue =
            UndoableFugue(
                baseSequence = result.state,
                deletions = deletions,
                seqMaxLamport = maxOf(fugue.maxLamport(), batchMaxLamport),
            )

        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = result.delta,
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), result.ops.map { it.id })
    }

    /**
     * Insert a string of characters starting at `baseSequence` [entityIndex] (in
     * `0..baseSequence.size`).
     */
    public fun insertText(
        replicaId: ReplicaId,
        entityIndex: Int,
        text: CharSequence,
    ): MutationResult<RichTextCrdt<Block, Span>, List<FugueId>> {
        val items = List(text.length) { RichTextItem.Text(text[it]) }
        return insertItems(replicaId, entityIndex, items)
    }

    /**
     * Insert a block-splitting [RichTextItem.BlockBreak] entity at `baseSequence` [entityIndex],
     * and record [newBlockAttributes] under `BlockId(id)` in [blockAttributes].
     *
     * @return [MutationResult] whose value is `BlockId(id)`
     */
    public fun insertBlockBreak(
        replicaId: ReplicaId,
        entityIndex: Int,
        newBlockAttributes: Block,
    ): MutationResult<RichTextCrdt<Block, Span>, BlockId> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        val (newFugue, insertOp) =
            fugue.insertAt(
                replicaId = replicaId,
                entityIndex = entityIndex,
                value = RichTextItem.BlockBreak,
            )
        val blockId = BlockId(insertOp.id)
        val stampedBlockAttributes =
            if (isFullyStampedBy(newBlockAttributes, replicaId)) {
                newBlockAttributes
            } else {
                stampIfApplicable(
                    value = newBlockAttributes,
                    previous = null,
                    replicaId = replicaId,
                    baseLamport =
                        maxOf(
                            newFugue.maxLamport(),
                            blockAttributes.maxLamport(),
                            spanAttributes.maxLamport(),
                        ),
                )
            }
        val (newBlockAttrs, deltaBlockAttrs) = blockAttributes.put(blockId, stampedBlockAttributes)

        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = newBlockAttrs,
                spanAttributes = spanAttributes,
            )
        val deltaBase = Fugue.empty<RichTextItem>().apply(insertOp)
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = deltaBase,
                blockAttributes = deltaBlockAttrs,
                spanAttributes = AttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), blockId)
    }

    /** Delete the [RichTextItem.BlockBreak] entity (`blockId.id`) for a non-HEAD block. */
    public fun deleteBlockBreak(
        replicaId: ReplicaId,
        blockId: BlockId,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        if (blockId == BlockId.HEAD) {
            return MutationResult(this, Patch(empty()), false)
        }
        val (newFugue, deletionsPatch) = fugue.delete(replicaId, nextLamport(), blockId.id)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = deletionsPatch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /** Undelete the [RichTextItem.BlockBreak] entity (`blockId.id`). */
    public fun undeleteBlockBreak(
        replicaId: ReplicaId,
        blockId: BlockId,
        attributes: Block? = null,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        if (blockId == BlockId.HEAD) {
            return MutationResult(this, Patch(empty()), false)
        }
        val (newFugue, deletionsPatch) = fugue.undelete(replicaId, nextLamport(), blockId.id)

        var newBlockAttrs = blockAttributes
        var deltaBlockAttrs = AttributeMap.empty<BlockId, Block>()
        if (attributes != null) {
            val stampedAttributes =
                stampIfApplicable(
                    value = attributes,
                    previous = blockAttributes[blockId],
                    replicaId = replicaId,
                    baseLamport =
                        maxOf(
                            newFugue.maxLamport(),
                            blockAttributes.maxLamport(),
                            spanAttributes.maxLamport(),
                        ),
                )
            val (updated, deltaAttr) = blockAttributes.put(blockId, stampedAttributes)
            newBlockAttrs = updated
            deltaBlockAttrs = deltaAttr
        }

        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = newBlockAttrs,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = deltaBlockAttrs,
                spanAttributes = AttributeMap.empty(),
                deletions = deletionsPatch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Update the block attributes for [blockId] in [blockAttributes], stamping any
     * [StampedAttribute] with `(replicaId, nextLamport())`.
     */
    public fun updateBlock(
        replicaId: ReplicaId,
        blockId: BlockId,
        newAttributes: Block,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val stamped =
            stampIfApplicable(
                value = newAttributes,
                previous = blockAttributes[blockId],
                replicaId = replicaId,
                baseLamport = maxLamport(),
            )
        return updateBlock(blockId, stamped)
    }

    /**
     * Update the block attributes for [blockId] in [blockAttributes] using lattice-merge
     * [AttributeMap.put].
     */
    public fun updateBlock(
        blockId: BlockId,
        newAttributes: Block,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val blockExists =
            blockId == BlockId.HEAD ||
                blockAttributes.containsKey(blockId) ||
                baseSequence.operations().any {
                    it is FugueOp.Insert<RichTextItem> && it.id == blockId.id
                }
        if (!blockExists) {
            return MutationResult(this, Patch(empty()), false)
        }
        val (newBlockAttrs, deltaBlockAttrs) = blockAttributes.put(blockId, newAttributes)
        val newState =
            RichTextCrdt(
                fugue = fugue,
                blockAttributes = newBlockAttrs,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = deltaBlockAttrs,
                spanAttributes = AttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Directly set the block attributes for [blockId] in [blockAttributes] (used when restoring
     * previous attributes on local undo/redo when the attribute type does not carry an internal LWW
     * clock).
     */
    internal fun setBlock(
        blockId: BlockId,
        attributes: Block?,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newBlockAttrs, deltaBlockAttrs) =
            if (attributes != null) {
                blockAttributes.set(blockId, attributes)
            } else {
                blockAttributes.delete(blockId)
            }
        val newState =
            RichTextCrdt(
                fugue = fugue,
                blockAttributes = newBlockAttrs,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = deltaBlockAttrs,
                spanAttributes = AttributeMap.empty(),
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /** Mark an entity with [id] as deleted by [replicaId]. */
    public fun deleteById(
        replicaId: ReplicaId,
        id: FugueId,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newFugue, patch) = fugue.delete(replicaId, nextLamport(), id)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = patch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /** Mark multiple entities with [ids] as deleted by [replicaId]. */
    public fun deleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        if (ids.isEmpty()) return MutationResult(this, Patch(empty()), false)
        val (newFugue, patch) = fugue.deleteAll(replicaId, nextLamport(), ids)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = patch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /** Clear the deletion mark for an entity with [id] by [replicaId]. */
    public fun undeleteById(
        replicaId: ReplicaId,
        id: FugueId,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newFugue, patch) = fugue.undelete(replicaId, nextLamport(), id)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = patch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /** Clear the deletion mark for multiple entities with [ids] by [replicaId]. */
    public fun undeleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        if (ids.isEmpty()) return MutationResult(this, Patch(empty()), false)
        val (newFugue, patch) = fugue.undeleteAll(replicaId, nextLamport(), ids)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = patch.delta,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Insert a paired `(Start, End)` anchor for [spanId] at `baseSequence` entity positions
     * [startEntityIndex] and [endEntityIndex] (where `0 <= startEntityIndex <= endEntityIndex <=
     * baseSequence.size`), and store [payload] in [spanAttributes].
     *
     * Note: The `End` anchor is inserted at [endEntityIndex] first, and then the `Start` anchor is
     * inserted at [startEntityIndex] so [startEntityIndex] is unaffected by the `End` insertion.
     */
    public fun insertAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
        startEntityIndex: Int,
        endEntityIndex: Int,
        payload: Span,
        expand: ExpandBehavior = ExpandBehavior.Both,
    ): MutationResult<RichTextCrdt<Block, Span>, Pair<FugueId, FugueId>> {
        require(startEntityIndex in 0..baseSequence.size) {
            "Start entity index $startEntityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        require(endEntityIndex in startEntityIndex..baseSequence.size) {
            "End entity index $endEntityIndex out of bounds ($startEntityIndex..${baseSequence.size})"
        }

        val (fugueAfterEnd, endOp) =
            fugue.insertAt(
                replicaId = replicaId,
                entityIndex = endEntityIndex,
                value = RichTextItem.SpanAnchor(spanId, SpanAnchorType.End, expand),
            )
        val (fugueAfterStart, startOp) =
            fugueAfterEnd.insertAt(
                replicaId = replicaId,
                entityIndex = startEntityIndex,
                value = RichTextItem.SpanAnchor(spanId, SpanAnchorType.Start, expand),
            )

        val stampedPayload =
            stampIfApplicable(
                value = payload,
                previous = spanAttributes[spanId],
                replicaId = replicaId,
                baseLamport =
                    maxOf(
                        fugueAfterStart.maxLamport(),
                        blockAttributes.maxLamport(),
                        spanAttributes.maxLamport(),
                    ),
            )
        val (newSpanAttributes, deltaSpanAttributes) = spanAttributes.put(spanId, stampedPayload)
        val newState =
            RichTextCrdt(
                fugue = fugueAfterStart,
                blockAttributes = blockAttributes,
                spanAttributes = newSpanAttributes,
            )

        val deltaFugue = Fugue.empty<RichTextItem>().apply(endOp).apply(startOp)
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = deltaFugue,
                blockAttributes = AttributeMap.empty(),
                spanAttributes = deltaSpanAttributes,
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), startOp.id to endOp.id)
    }

    /** Delete all anchors belonging to [spanId] by [replicaId]. */
    public fun deleteAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val anchors =
            baseSequence
                .operations()
                .filterIsInstance<FugueOp.Insert<RichTextItem>>()
                .filter {
                    it.value is RichTextItem.SpanAnchor &&
                        (it.value as RichTextItem.SpanAnchor).spanId == spanId
                }
                .toList()
        if (anchors.isEmpty() && spanAttributes[spanId] == null) {
            return MutationResult(this, Patch(empty()), false)
        }

        var currentFugue = fugue
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        for (anchor in anchors) {
            val lamportVal = currentFugue.maxLamport() + 1L
            val (updatedFugue, patch) = currentFugue.delete(replicaId, lamportVal, anchor.id)
            currentFugue = updatedFugue
            accumulatedDeletions = accumulatedDeletions.piece(patch.delta)
        }

        val newState =
            RichTextCrdt(
                fugue = currentFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
                deletions = accumulatedDeletions,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Revive all anchors belonging to [spanId] by [replicaId], optionally merging [payload] into
     * [spanAttributes].
     */
    public fun reviveAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
        payload: Span? = null,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val anchors =
            baseSequence
                .operations()
                .filterIsInstance<FugueOp.Insert<RichTextItem>>()
                .filter {
                    it.value is RichTextItem.SpanAnchor &&
                        (it.value as RichTextItem.SpanAnchor).spanId == spanId
                }
                .toList()
        if (anchors.isEmpty() && payload == null) {
            return MutationResult(this, Patch(empty()), false)
        }

        var currentFugue = fugue
        var accumulatedDeletions = ReversibleDeletions.empty<FugueId>()
        for (anchor in anchors) {
            val lamportVal = currentFugue.maxLamport() + 1L
            val (updatedFugue, patch) = currentFugue.undelete(replicaId, lamportVal, anchor.id)
            currentFugue = updatedFugue
            accumulatedDeletions = accumulatedDeletions.piece(patch.delta)
        }

        var newSpanAttributes = spanAttributes
        var deltaSpanAttributes = AttributeMap.empty<SpanId, Span>()
        val targetPayload =
            if (payload != null) {
                stampIfApplicable(
                    value = payload,
                    previous = spanAttributes[spanId],
                    replicaId = replicaId,
                    baseLamport =
                        maxOf(
                            currentFugue.maxLamport(),
                            blockAttributes.maxLamport(),
                            spanAttributes.maxLamport(),
                        ),
                )
            } else {
                spanAttributes[spanId]
            }
        if (targetPayload != null) {
            val (updatedAttr, deltaAttr) = spanAttributes.put(spanId, targetPayload)
            newSpanAttributes = updatedAttr
            deltaSpanAttributes = deltaAttr
        }

        val newState =
            RichTextCrdt(
                fugue = currentFugue,
                blockAttributes = blockAttributes,
                spanAttributes = newSpanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = deltaSpanAttributes,
                deletions = accumulatedDeletions,
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Update the span attribute payload for [spanId] in [spanAttributes], stamping any
     * [StampedAttribute] with `(replicaId, nextLamport())`.
     */
    public fun updateSpan(
        replicaId: ReplicaId,
        spanId: SpanId,
        newPayload: Span,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val stamped =
            stampIfApplicable(
                value = newPayload,
                previous = spanAttributes[spanId],
                replicaId = replicaId,
                baseLamport = maxLamport(),
            )
        return updateSpan(spanId, stamped)
    }

    /**
     * Update the span attribute payload for [spanId] in [spanAttributes] using lattice-merge
     * [AttributeMap.put].
     */
    public fun updateSpan(
        spanId: SpanId,
        newPayload: Span,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val spanExists =
            spanAttributes[spanId] != null ||
                baseSequence.operations().any {
                    it is FugueOp.Insert<RichTextItem> &&
                        it.value is RichTextItem.SpanAnchor &&
                        (it.value as RichTextItem.SpanAnchor).spanId == spanId
                }
        if (!spanExists) {
            return MutationResult(this, Patch(empty()), false)
        }

        val (newSpanAttributes, deltaSpanAttributes) = spanAttributes.put(spanId, newPayload)
        val newState =
            RichTextCrdt(
                fugue = fugue,
                blockAttributes = blockAttributes,
                spanAttributes = newSpanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = deltaSpanAttributes,
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), true)
    }

    /**
     * Directly set the span attribute payload for [spanId] in [spanAttributes] (used when restoring
     * previous attributes on local undo/redo).
     */
    internal fun setSpan(
        spanId: SpanId,
        payload: Span?,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newSpanAttributes, deltaSpanAttributes) =
            if (payload != null) {
                spanAttributes.set(spanId, payload)
            } else {
                spanAttributes.delete(spanId)
            }
        val newState =
            RichTextCrdt(
                fugue = fugue,
                blockAttributes = blockAttributes,
                spanAttributes = newSpanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                baseSequence = Fugue.empty(),
                blockAttributes = AttributeMap.empty(),
                spanAttributes = deltaSpanAttributes,
                deletions = ReversibleDeletions.empty(),
            )
        return MutationResult(newState, Patch(delta), true)
    }

    public fun apply(
        op: FugueOp<RichTextItem>,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newFugue, applied) = fugue.apply(op)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            if (applied) {
                RichTextCrdt<Block, Span>(
                    baseSequence = Fugue.empty<RichTextItem>().apply(op),
                    blockAttributes = AttributeMap.empty(),
                    spanAttributes = AttributeMap.empty(),
                    deletions = ReversibleDeletions.empty(),
                )
            } else {
                empty()
            }
        return MutationResult(newState, Patch(delta), applied)
    }

    public fun piece(
        other: Fugue<RichTextItem>,
    ): MutationResult<RichTextCrdt<Block, Span>, Boolean> {
        val (newFugue, changed) = fugue.piece(other)
        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = blockAttributes,
                spanAttributes = spanAttributes,
            )
        val delta =
            if (changed) {
                RichTextCrdt<Block, Span>(
                    baseSequence = other,
                    blockAttributes = AttributeMap.empty(),
                    spanAttributes = AttributeMap.empty(),
                    deletions = ReversibleDeletions.empty(),
                )
            } else {
                empty()
            }
        return MutationResult(newState, Patch(delta), changed)
    }

    /**
     * Compact the underlying [Fugue] sequence when operations are causally stable, homomorphically
     * purging both [blockAttributes] (for compacted `\n` IDs, except [BlockId.HEAD]) and
     * [spanAttributes] (once both Start and End anchors for a [SpanId] have been compacted).
     */
    override fun compact(
        stableCut: VersionVector,
        frontierMax: VersionVector,
        delivered: VersionVector,
    ): Pair<RichTextCrdt<Block, Span>, Patch<RichTextCrdt<Block, Span>>?> {
        val (newFugue, patch) = fugue.compact(stableCut, frontierMax, delivered)
        if (patch == null) return this to null

        val (newBlockAttributes, newSpanAttributes) =
            purgeCompactedAttributes(
                baseSequence = newFugue.baseSequence,
                blockAttrs = blockAttributes,
                spanAttrs = spanAttributes,
            )

        val newState =
            RichTextCrdt(
                fugue = newFugue,
                blockAttributes = newBlockAttributes,
                spanAttributes = newSpanAttributes,
            )
        val delta =
            RichTextCrdt<Block, Span>(
                fugue = patch.delta,
                blockAttributes = AttributeMap.empty(),
                spanAttributes = AttributeMap.empty(),
            )
        return newState to Patch(delta)
    }

    /** Compact the underlying [Fugue] sequence using a [CutFrontier]. */
    public fun compact(
        cut: CutFrontier,
        delivered: VersionVector,
    ): Pair<RichTextCrdt<Block, Span>, Patch<RichTextCrdt<Block, Span>>?> =
        compact(cut.stableCut, cut.frontierMax, delivered)

    override fun piece(other: RichTextCrdt<Block, Span>): RichTextCrdt<Block, Span> {
        val mergedFugue = fugue.piece(other.fugue)
        val mergedBlockAttributes = blockAttributes.piece(other.blockAttributes)
        val mergedSpanAttributes = spanAttributes.piece(other.spanAttributes)

        val hasCompaction =
            other.fugue.baseSequence.operations().any { it is FugueOp.Compact } ||
                (fugue.baseSequence.operations().any { it is FugueOp.Compact } &&
                    (other.fugue.baseSequence.size > 0 ||
                        other.fugue.deletions.isNotEmpty() ||
                        other.blockAttributes.isNotEmpty() ||
                        other.spanAttributes.isNotEmpty()))

        val (finalBlockAttributes, finalSpanAttributes) =
            if (hasCompaction) {
                purgeCompactedAttributes(
                    baseSequence = mergedFugue.baseSequence,
                    blockAttrs = mergedBlockAttributes,
                    spanAttrs = mergedSpanAttributes,
                )
            } else {
                mergedBlockAttributes to mergedSpanAttributes
            }

        return RichTextCrdt(
            fugue = mergedFugue,
            blockAttributes = finalBlockAttributes,
            spanAttributes = finalSpanAttributes,
        )
    }

    override fun causalDots(): Set<Dot> = fugue.causalDots()

    override fun causalFloor(): VersionVector = fugue.causalFloor()

    /** Compute a compact [CausalWatermark] representing this document's delivered state. */
    public fun causalWatermark(): CausalWatermark {
        val dots = causalDots()
        val delivered =
            if (dots.isEmpty()) {
                VersionVector.EMPTY
            } else {
                val maxByReplica = HashMap<ReplicaId, Long>()
                for (dot in dots) {
                    val prev = maxByReplica[dot.replica]
                    if (prev == null || dot.seq > prev) {
                        maxByReplica[dot.replica] = dot.seq
                    }
                }
                VersionVector(maxByReplica)
            }
        val attrLamports = HashMap<ReplicaId, Long>()
        blockAttributes.collectAuthorLamports(attrLamports)
        spanAttributes.collectAuthorLamports(attrLamports)
        return CausalWatermark(
            delivered = delivered,
            compactDigest = fugue.compactDigest(),
            deletionLamports = deletions.authorLamports(),
            deletionsDigest = deletions.digest(),
            attributeLamports = attrLamports,
            blockAttrsDigest = blockAttributes.digest(),
            spanAttrsDigest = spanAttributes.digest(),
        )
    }

    /**
     * Produce an incremental [SliceOutcome.Delta] relative to [watermark], or
     * [SliceOutcome.FullState] if [watermark] is behind a compaction boundary.
     */
    public fun sliceSince(watermark: CausalWatermark): SliceOutcome<RichTextCrdt<Block, Span>> {
        val slicedFugue = fugue.sliceSince(watermark) ?: return SliceOutcome.FullState
        var cachedLocalDominates: Boolean? = null
        val localDominatesOrEquals = {
            cachedLocalDominates
                ?: run {
                    val localAttrLamports = HashMap<ReplicaId, Long>()
                    blockAttributes.collectAuthorLamports(localAttrLamports)
                    spanAttributes.collectAuthorLamports(localAttrLamports)
                    dominatesOrEquals(localAttrLamports, watermark.attributeLamports).also {
                        cachedLocalDominates = it
                    }
                }
        }
        val slicedBlockAttrs =
            sliceAttributesSince(
                attrs = blockAttributes,
                watermarkLamports = watermark.attributeLamports,
                watermarkDigest = watermark.blockAttrsDigest,
                localDominatesOrEquals = localDominatesOrEquals,
            )
        val slicedSpanAttrs =
            sliceAttributesSince(
                attrs = spanAttributes,
                watermarkLamports = watermark.attributeLamports,
                watermarkDigest = watermark.spanAttrsDigest,
                localDominatesOrEquals = localDominatesOrEquals,
            )
        return SliceOutcome.Delta(
            RichTextCrdt(
                fugue = slicedFugue,
                blockAttributes = slicedBlockAttrs,
                spanAttributes = slicedSpanAttrs,
            ),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RichTextCrdt<*, *>) return false
        return fugue == other.fugue &&
            blockAttributes == other.blockAttributes &&
            spanAttributes == other.spanAttributes
    }

    override fun hashCode(): Int {
        var result = fugue.hashCode()
        result = 31 * result + blockAttributes.hashCode()
        result = 31 * result + spanAttributes.hashCode()
        return result
    }

    override fun toString(): String =
        "RichTextCrdt(text='${text()}', blocks=${blockAttributes.size}, " +
            "spans=${spanAttributes.size}, deleted=${allDeletedIds().size})"

    public companion object {
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> empty():
            RichTextCrdt<Block, Span> = RichTextCrdt()

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> encode(
            crdt: RichTextCrdt<Block, Span>,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): ByteArray =
            LavaCbor.encodeToByteArray(
                RichTextCrdt.serializer(blockSerializer, spanSerializer),
                crdt,
            )

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun <Span : Quilted<Span>> encode(
            crdt: RichTextCrdt<NoBlock, Span>,
            spanSerializer: KSerializer<Span>,
        ): ByteArray = encode(crdt, NoBlock.serializer(), spanSerializer)

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> decode(
            bytes: ByteArray,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): RichTextCrdt<Block, Span> =
            LavaCbor.decodeFromByteArray(
                RichTextCrdt.serializer(blockSerializer, spanSerializer),
                bytes,
            )

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun <Span : Quilted<Span>> decode(
            bytes: ByteArray,
            spanSerializer: KSerializer<Span>,
        ): RichTextCrdt<NoBlock, Span> = decode(bytes, NoBlock.serializer(), spanSerializer)

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun encodeOp(op: FugueOp<RichTextItem>): ByteArray =
            LavaCbor.encodeToByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                op,
            )

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<RichTextItem> =
            LavaCbor.decodeFromByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                bytes,
            )

        public fun <Span : Quilted<Span>> serializer(
            spanSerializer: KSerializer<Span>,
        ): KSerializer<RichTextCrdt<NoBlock, Span>> =
            RichTextCrdtSerializer(NoBlock.serializer(), spanSerializer)

        private fun <K, V : Quilted<V>> sliceAttributesSince(
            attrs: AttributeMap<K, V>,
            watermarkLamports: Map<ReplicaId, Long>,
            watermarkDigest: Long,
            localDominatesOrEquals: () -> Boolean,
        ): AttributeMap<K, V> {
            if (attrs.isEmpty() || attrs.digest() == watermarkDigest) return AttributeMap.empty()
            val sliced = LinkedHashMap<K, V>()
            for ((k, v) in attrs.entries) {
                if (v is StampedAttribute<*>) {
                    @Suppress("UNCHECKED_CAST")
                    val slicedAttr = (v as StampedAttribute<V>).sliceSince(watermarkLamports)
                    if (slicedAttr != null) {
                        sliced[k] = slicedAttr
                    }
                } else {
                    sliced[k] = v
                }
            }
            return when {
                sliced.isNotEmpty() -> AttributeMap(sliced)
                localDominatesOrEquals() -> attrs
                else -> AttributeMap.empty()
            }
        }

        private fun dominatesOrEquals(
            local: Map<ReplicaId, Long>,
            remote: Map<ReplicaId, Long>,
        ): Boolean {
            for ((replica, wmLamport) in remote) {
                if ((local[replica] ?: Long.MIN_VALUE) < wmLamport) return false
            }
            return true
        }

        private fun <Block : Quilted<Block>, Span : Quilted<Span>> purgeCompactedAttributes(
            baseSequence: Fugue<RichTextItem>,
            blockAttrs: AttributeMap<BlockId, Block>,
            spanAttrs: AttributeMap<SpanId, Span>,
        ): Pair<AttributeMap<BlockId, Block>, AttributeMap<SpanId, Span>> {
            val remainingInsertOps =
                baseSequence.operations().filterIsInstance<FugueOp.Insert<RichTextItem>>()
            val remainingIds = HashSet<FugueId>()
            val remainingAnchorSpanIds = HashSet<SpanId>()

            for (op in remainingInsertOps) {
                remainingIds.add(op.id)
                val item = op.value
                if (item is RichTextItem.SpanAnchor) {
                    remainingAnchorSpanIds.add(item.spanId)
                }
            }

            val finalBlockAttrs =
                if (blockAttrs.isNotEmpty()) {
                    val blocksToPurge =
                        blockAttrs.keys
                            .filter { blockId ->
                                blockId != BlockId.HEAD && blockId.id !in remainingIds
                            }
                            .toSet()
                    if (blocksToPurge.isNotEmpty()) {
                        blockAttrs.removeAll(blocksToPurge)
                    } else {
                        blockAttrs
                    }
                } else {
                    blockAttrs
                }

            val finalSpanAttrs =
                if (spanAttrs.isNotEmpty()) {
                    val spansToPurge =
                        spanAttrs.keys.filter { it !in remainingAnchorSpanIds }.toSet()
                    if (spansToPurge.isNotEmpty()) {
                        spanAttrs.removeAll(spansToPurge)
                    } else {
                        spanAttrs
                    }
                } else {
                    spanAttrs
                }

            return finalBlockAttrs to finalSpanAttrs
        }
    }
}
