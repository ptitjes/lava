package io.github.ptitjes.lava.core.crdt

import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletionsSerializer
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import io.github.ptitjes.lava.core.crdt.fugue.insertAllAt
import io.github.ptitjes.lava.core.crdt.span.AnchorType
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.RichTextItem
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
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
 * Speaks exclusively in terms of `entityIndex: Int`, [FugueId], [BlockId], and [SpanId]. All
 * character-index (`index: Int`) and `(line, column)` ([Position]) coordinate resolutions and span
 * range queries live on [RichTextRope].
 *
 * Backed by [UndoableFugue] over [RichTextItem] and [AttributeMap].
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

    override fun maxLamport(): Long = fugue.maxLamport()

    private fun nextLamport(): Long = maxLamport() + 1L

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
                is RichTextItem.Anchor -> Unit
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
    ): EditResult<RichTextCrdt<Block, Span>, FugueId> {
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
        return EditResult(newState, Patch(delta), insertOp.id)
    }

    /** Insert a character at `baseSequence` [entityIndex] (in `0..baseSequence.size`). */
    public fun insertChar(
        replicaId: ReplicaId,
        entityIndex: Int,
        ch: Char,
    ): EditResult<RichTextCrdt<Block, Span>, FugueId> =
        insertItem(replicaId, entityIndex, RichTextItem.Text(ch))

    /**
     * Insert a contiguous list of [RichTextItem]s starting at `baseSequence` [entityIndex] (in
     * `0..baseSequence.size`).
     */
    public fun insertItems(
        replicaId: ReplicaId,
        entityIndex: Int,
        items: List<RichTextItem>,
    ): EditResult<RichTextCrdt<Block, Span>, List<FugueId>> {
        require(entityIndex in 0..baseSequence.size) {
            "Entity index $entityIndex out of bounds for baseSequence size ${baseSequence.size}"
        }
        if (items.isEmpty()) {
            return EditResult(this, Patch(empty()), emptyList())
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
        return EditResult(newState, Patch(delta), result.ops.map { it.id })
    }

    /**
     * Insert a string of characters starting at `baseSequence` [entityIndex] (in
     * `0..baseSequence.size`).
     */
    public fun insertText(
        replicaId: ReplicaId,
        entityIndex: Int,
        text: CharSequence,
    ): EditResult<RichTextCrdt<Block, Span>, List<FugueId>> {
        val items = List(text.length) { RichTextItem.Text(text[it]) }
        return insertItems(replicaId, entityIndex, items)
    }

    /**
     * Insert a block-splitting [RichTextItem.BlockBreak] entity at `baseSequence` [entityIndex],
     * and record [newBlockAttributes] under `BlockId(id)` in [blockAttributes].
     *
     * @return [EditResult] whose value is `BlockId(id)`
     */
    public fun insertBlockBreak(
        replicaId: ReplicaId,
        entityIndex: Int,
        newBlockAttributes: Block,
    ): EditResult<RichTextCrdt<Block, Span>, BlockId> {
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
        val (newBlockAttrs, deltaBlockAttrs) = blockAttributes.put(blockId, newBlockAttributes)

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
        return EditResult(newState, Patch(delta), blockId)
    }

    /** Delete the [RichTextItem.BlockBreak] entity (`blockId.id`) for a non-HEAD block. */
    public fun deleteBlockBreak(
        replicaId: ReplicaId,
        blockId: BlockId,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        if (blockId == BlockId.HEAD) {
            return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
    }

    /** Undelete the [RichTextItem.BlockBreak] entity (`blockId.id`). */
    public fun undeleteBlockBreak(
        replicaId: ReplicaId,
        blockId: BlockId,
        attributes: Block? = null,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        if (blockId == BlockId.HEAD) {
            return EditResult(this, Patch(empty()), false)
        }
        val (newFugue, deletionsPatch) = fugue.undelete(replicaId, nextLamport(), blockId.id)

        var newBlockAttrs = blockAttributes
        var deltaBlockAttrs = AttributeMap.empty<BlockId, Block>()
        if (attributes != null) {
            val (updated, deltaAttr) = blockAttributes.put(blockId, attributes)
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
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Update the block attributes for [blockId] in [blockAttributes] using lattice-merge
     * [AttributeMap.put].
     */
    public fun updateBlock(
        blockId: BlockId,
        newAttributes: Block,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        val blockExists =
            blockId == BlockId.HEAD ||
                blockAttributes.containsKey(blockId) ||
                baseSequence.operations().any {
                    it is FugueOp.Insert<RichTextItem> && it.id == blockId.id
                }
        if (!blockExists) {
            return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Directly set the block attributes for [blockId] in [blockAttributes] (used when restoring
     * previous attributes on local undo/redo when the attribute type does not carry an internal LWW
     * clock).
     */
    internal fun setBlock(
        blockId: BlockId,
        attributes: Block?,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), true)
    }

    /** Mark an entity with [id] as deleted by [replicaId]. */
    public fun deleteById(
        replicaId: ReplicaId,
        id: FugueId,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), true)
    }

    /** Mark multiple entities with [ids] as deleted by [replicaId]. */
    public fun deleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        if (ids.isEmpty()) return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
    }

    /** Clear the deletion mark for an entity with [id] by [replicaId]. */
    public fun undeleteById(
        replicaId: ReplicaId,
        id: FugueId,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), true)
    }

    /** Clear the deletion mark for multiple entities with [ids] by [replicaId]. */
    public fun undeleteByIds(
        replicaId: ReplicaId,
        ids: Collection<FugueId>,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        if (ids.isEmpty()) return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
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
    ): EditResult<RichTextCrdt<Block, Span>, Pair<FugueId, FugueId>> {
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
                value = RichTextItem.Anchor(spanId, AnchorType.End, expand),
            )
        val (fugueAfterStart, startOp) =
            fugueAfterEnd.insertAt(
                replicaId = replicaId,
                entityIndex = startEntityIndex,
                value = RichTextItem.Anchor(spanId, AnchorType.Start, expand),
            )

        val (newSpanAttributes, deltaSpanAttributes) = spanAttributes.put(spanId, payload)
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
        return EditResult(newState, Patch(delta), startOp.id to endOp.id)
    }

    /** Delete all anchors belonging to [spanId] by [replicaId]. */
    public fun deleteAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        val anchors =
            baseSequence
                .operations()
                .filterIsInstance<FugueOp.Insert<RichTextItem>>()
                .filter {
                    it.value is RichTextItem.Anchor &&
                        (it.value as RichTextItem.Anchor).spanId == spanId
                }
                .toList()
        if (anchors.isEmpty() && spanAttributes[spanId] == null) {
            return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Revive all anchors belonging to [spanId] by [replicaId], optionally merging [payload] into
     * [spanAttributes].
     */
    public fun reviveAnchorPair(
        replicaId: ReplicaId,
        spanId: SpanId,
        payload: Span? = null,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        val anchors =
            baseSequence
                .operations()
                .filterIsInstance<FugueOp.Insert<RichTextItem>>()
                .filter {
                    it.value is RichTextItem.Anchor &&
                        (it.value as RichTextItem.Anchor).spanId == spanId
                }
                .toList()
        if (anchors.isEmpty() && payload == null) {
            return EditResult(this, Patch(empty()), false)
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
        val targetPayload = payload ?: spanAttributes[spanId]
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
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Update the span attribute payload for [spanId] in [spanAttributes] using lattice-merge
     * [AttributeMap.put].
     */
    public fun updateSpan(
        spanId: SpanId,
        newPayload: Span,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
        val spanExists =
            spanAttributes[spanId] != null ||
                baseSequence.operations().any {
                    it is FugueOp.Insert<RichTextItem> &&
                        it.value is RichTextItem.Anchor &&
                        (it.value as RichTextItem.Anchor).spanId == spanId
                }
        if (!spanExists) {
            return EditResult(this, Patch(empty()), false)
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
        return EditResult(newState, Patch(delta), true)
    }

    /**
     * Directly set the span attribute payload for [spanId] in [spanAttributes] (used when restoring
     * previous attributes on local undo/redo).
     */
    internal fun setSpan(
        spanId: SpanId,
        payload: Span?,
    ): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), true)
    }

    public fun apply(op: FugueOp<RichTextItem>): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), applied)
    }

    public fun piece(other: Fugue<RichTextItem>): EditResult<RichTextCrdt<Block, Span>, Boolean> {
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
        return EditResult(newState, Patch(delta), changed)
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
            mergedFugue.baseSequence.size > 0 &&
                (other.fugue.baseSequence.operations().any { it is FugueOp.Compact } ||
                    (fugue.baseSequence.operations().any { it is FugueOp.Compact } &&
                        other.fugue.baseSequence.size > 0))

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
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        internal val cbor = kotlinx.serialization.cbor.Cbor { ignoreUnknownKeys = true }

        public fun <Block : Quilted<Block>, Span : Quilted<Span>> empty():
            RichTextCrdt<Block, Span> = RichTextCrdt()

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun <Block : Quilted<Block>, Span : Quilted<Span>> encode(
            crdt: RichTextCrdt<Block, Span>,
            blockSerializer: KSerializer<Block>,
            spanSerializer: KSerializer<Span>,
        ): ByteArray =
            cbor.encodeToByteArray(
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
            cbor.decodeFromByteArray(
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
            cbor.encodeToByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                op,
            )

        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        public fun decodeOp(bytes: ByteArray): FugueOp<RichTextItem> =
            cbor.decodeFromByteArray(
                Fugue.opSerializer(RichTextItem.serializer()),
                bytes,
            )

        public fun <Span : Quilted<Span>> serializer(
            spanSerializer: KSerializer<Span>,
        ): KSerializer<RichTextCrdt<NoBlock, Span>> =
            RichTextCrdtSerializer(NoBlock.serializer(), spanSerializer)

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
                if (item is RichTextItem.Anchor) {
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

public class RichTextCrdtSerializer<Block : Quilted<Block>, Span : Quilted<Span>>(
    blockSerializer: KSerializer<Block>,
    spanSerializer: KSerializer<Span>,
) : KSerializer<RichTextCrdt<Block, Span>> {
    private val sequenceSerializer = Fugue.wireSerializer(RichTextItem.serializer())
    private val spanAttributesSerializer =
        AttributeMap.serializer(SpanId.serializer(), spanSerializer)
    private val deletionsSerializer = ReversibleDeletionsSerializer(FugueId.serializer())
    private val blockAttributesSerializer =
        AttributeMap.serializer(BlockId.serializer(), blockSerializer)

    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("io.github.ptitjes.lava.core.crdt.RichTextCrdt") {
            element("sequence", sequenceSerializer.descriptor)
            element("attributes", spanAttributesSerializer.descriptor)
            element("peerDeletions", deletionsSerializer.descriptor, isOptional = true)
            element("baseSequence", sequenceSerializer.descriptor, isOptional = true)
            element("blockAttributes", blockAttributesSerializer.descriptor, isOptional = true)
        }

    override fun serialize(encoder: Encoder, value: RichTextCrdt<Block, Span>) {
        encoder.encodeStructure(descriptor) {
            encodeSerializableElement(descriptor, 0, sequenceSerializer, value.baseSequence)
            encodeSerializableElement(descriptor, 1, spanAttributesSerializer, value.spanAttributes)
            if (value.deletions.isNotEmpty()) {
                encodeSerializableElement(descriptor, 2, deletionsSerializer, value.deletions)
            }
            if (value.blockAttributes.isNotEmpty()) {
                encodeSerializableElement(
                    descriptor,
                    4,
                    blockAttributesSerializer,
                    value.blockAttributes,
                )
            }
        }
    }

    override fun deserialize(decoder: Decoder): RichTextCrdt<Block, Span> {
        return decoder.decodeStructure(descriptor) {
            var seq: Fugue<RichTextItem>? = null
            var spanAttr: AttributeMap<SpanId, Span>? = null
            var del: ReversibleDeletions<FugueId>? = null
            var baseSeq: Fugue<RichTextItem>? = null
            var blockAttr: AttributeMap<BlockId, Block>? = null

            while (true) {
                when (val index = decodeElementIndex(descriptor)) {
                    CompositeDecoder.DECODE_DONE -> break
                    0 -> seq = decodeSerializableElement(descriptor, 0, sequenceSerializer)
                    1 ->
                        spanAttr =
                            decodeSerializableElement(descriptor, 1, spanAttributesSerializer)
                    2 -> del = decodeSerializableElement(descriptor, 2, deletionsSerializer)
                    3 -> baseSeq = decodeSerializableElement(descriptor, 3, sequenceSerializer)
                    4 ->
                        blockAttr =
                            decodeSerializableElement(descriptor, 4, blockAttributesSerializer)
                    else -> error("Unexpected index: $index")
                }
            }

            val finalSeq = baseSeq ?: seq ?: Fugue.empty()
            val finalSpanAttr = spanAttr ?: AttributeMap.empty()
            val finalDel = del ?: ReversibleDeletions.empty()
            val finalBlockAttr = blockAttr ?: AttributeMap.empty()
            RichTextCrdt(
                baseSequence = finalSeq,
                blockAttributes = finalBlockAttr,
                spanAttributes = finalSpanAttr,
                deletions = finalDel,
            )
        }
    }
}
