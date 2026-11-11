package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp

/**
 * Individual entity stored in a [BTreeTextRope], representing one element of
 * `UndoableFugue<Char>.baseSequence` (including zero-weight tombstones).
 */
internal data class TextEntity(
    override val id: FugueId,
    val char: Char,
    override val deleted: Boolean,
    override val tag: Double = 0.0,
) : BaseTextEntity {
    override val visibleChar: Char?
        get() = if (deleted) null else char

    override val openedBlockId: BlockId?
        get() = if (!deleted && char == '\n') BlockId(id) else null
}

/**
 * Monoid summary for [BTreeTextRope] subtrees.
 *
 * - [entityCount]: total number of `baseSequence` entities (including tombstones)
 * - [charCount]: total number of visible (non-deleted) characters
 * - [newlineCount]: total number of visible (non-deleted) `\n` characters
 * - [blockCount]: total number of visible block-splitting `\n` characters (equals [newlineCount] in
 *   plain text)
 */
internal data class TextMetric(
    override val entityCount: Int,
    override val charCount: Int,
    override val newlineCount: Int,
    override val blockCount: Int,
    override val openedBlockIds: Set<BlockId> = emptySet(),
    override val maxTag: Double = Double.NEGATIVE_INFINITY,
) : BaseTextMetric {
    companion object {
        val ZERO: TextMetric = TextMetric(0, 0, 0, 0, emptySet(), Double.NEGATIVE_INFINITY)
    }
}

internal object TextMetricMonoid : Monoid<TextMetric> {
    override val zero: TextMetric = TextMetric.ZERO

    override fun combine(a: TextMetric, b: TextMetric): TextMetric {
        if (a === zero) return b
        if (b === zero) return a
        val mergedBlocks =
            when {
                a.openedBlockIds.isEmpty() -> b.openedBlockIds
                b.openedBlockIds.isEmpty() -> a.openedBlockIds
                else -> a.openedBlockIds + b.openedBlockIds
            }
        return TextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
            openedBlockIds = mergedBlocks,
            maxTag = maxOf(a.maxTag, b.maxTag),
        )
    }
}

internal object TextEntityMeasurer : Measurer<TextEntity, TextMetric> {
    override fun measure(element: TextEntity): TextMetric {
        if (element.deleted) {
            return TextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
                openedBlockIds = emptySet(),
                maxTag = element.tag,
            )
        }
        val isNewline = if (element.char == '\n') 1 else 0
        val openedBlocks = if (isNewline == 1) setOf(BlockId(element.id)) else emptySet()
        return TextMetric(
            entityCount = 1,
            charCount = 1,
            newlineCount = isNewline,
            blockCount = isNewline,
            openedBlockIds = openedBlocks,
            maxTag = element.tag,
        )
    }
}

/**
 * Immutable [TextRope] backed by a persistent [MetricBTree] over [UndoableFugue] character entities
 * (including zero-weight tombstones).
 */
internal class BTreeTextRope
internal constructor(
    tree: MetricBTree<TextEntity, TextMetric>,
    idToTag: Map<FugueId, Double> = emptyMap(),
    compactPositions: Map<FugueId, FugueId> = emptyMap(),
) :
    BTreeBaseTextRope<TextEntity, TextMetric, BlockRange>(tree, idToTag, compactPositions),
    TextRope {

    override fun createBlockRange(
        id: BlockId,
        blockIndex: Int,
        charRange: IntRange,
        lineRange: IntRange,
    ): BlockRange =
        BlockRange(
            id = id,
            blockIndex = blockIndex,
            charRange = charRange,
            lineRange = lineRange,
        )

    override fun prefixMetricAfterBlockNewline(
        splitterEntityIndex: Int,
        prefixBeforeSplitter: TextMetric,
    ): TextMetric {
        val splitter = tree[splitterEntityIndex]
        val splitterMetric = TextEntityMeasurer.measure(splitter)
        return TextMetricMonoid.combine(prefixBeforeSplitter, splitterMetric)
    }

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new character at
     * visible character [index] (in `0..length`) should be inserted in $O(\log N)$ time.
     */
    fun charIndexToInsertEntityIndex(index: Int): Int {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return rawEntityIndexAfterPrecedingChar(index)
    }

    /** Insert a single [entity] at [entityIndex] in $O(\log N)$ time. */
    fun insertEntity(entityIndex: Int, entity: TextEntity): BTreeTextRope {
        val tag = computeInsertTag(entityIndex)
        val entityWithTag = entity.copy(tag = tag)
        val newTree = tree.insert(entityIndex, entityWithTag)
        val newIdToTag = idToTag + (entity.id to tag)
        return BTreeTextRope(newTree, newIdToTag, compactPositions)
    }

    /** Insert a batch of [entities] starting at [entityIndex] in $O(\log N + K)$ time. */
    fun insertEntities(entityIndex: Int, entities: List<TextEntity>): BTreeTextRope {
        if (entities.isEmpty()) return this
        if (entities.size == 1) return insertEntity(entityIndex, entities[0])
        val tags = computeBatchInsertTags(entityIndex, entities.size)
        val entitiesWithTags = ArrayList<TextEntity>(entities.size)
        val newIdToTag = HashMap<FugueId, Double>(idToTag.size + entities.size)
        newIdToTag.putAll(idToTag)
        for (i in entities.indices) {
            val tag = tags[i]
            entitiesWithTags.add(entities[i].copy(tag = tag))
            newIdToTag[entities[i].id] = tag
        }
        val newTree = tree.insertAll(entityIndex, entitiesWithTags)
        return BTreeTextRope(newTree, newIdToTag, compactPositions)
    }

    /** Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time. */
    fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): BTreeTextRope {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val newTree = tree.set(entityIndex, existing.copy(deleted = deleted))
        return BTreeTextRope(newTree, idToTag, compactPositions)
    }

    /** Update the deletion status of the entity with [id] in $O(\log N)$ time. */
    fun setEntityDeleted(id: FugueId, deleted: Boolean): BTreeTextRope {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) return this
        return setEntityDeletedAt(entityIndex, deleted)
    }

    /** Update the deletion status of a collection of entities in $O(K \log N)$ time. */
    fun setEntitiesDeleted(deletions: Map<FugueId, Boolean>): BTreeTextRope {
        if (deletions.isEmpty()) return this
        var currentTree = tree
        var modified = false

        for ((id, deleted) in deletions) {
            val entityIndex = entityIndexOf(id)
            if (entityIndex < 0 || entityIndex >= currentTree.size) continue
            val existing = currentTree[entityIndex]
            if (existing.deleted == deleted) continue
            currentTree = currentTree.set(entityIndex, existing.copy(deleted = deleted))
            modified = true
        }

        if (!modified) return this

        return BTreeTextRope(currentTree, idToTag, compactPositions)
    }

    companion object {
        private val EMPTY: BTreeTextRope =
            BTreeTextRope(
                tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer),
                idToTag = emptyMap(),
            )

        fun empty(): BTreeTextRope = EMPTY

        /** Reconstruct a [BTreeTextRope] in $O(N)$ bottom-up from an [UndoableFugue]`<Char>`. */
        fun fromFugue(
            fugue: UndoableFugue<Char>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeTextRope = fromBaseAndDeletions(fugue.baseSequence, fugue.deletions, minDegree)

        /**
         * Reconstruct a [BTreeTextRope] in $O(N)$ bottom-up from [baseSequence] and [deletions].
         */
        fun fromBaseAndDeletions(
            baseSequence: Fugue<Char>,
            deletions: ReversibleDeletions<FugueId>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeTextRope {
            val size = baseSequence.size
            val compactPos = extractCompactPositions(baseSequence)
            if (size == 0) {
                return if (minDegree == MetricBTree.DEFAULT_MIN_DEGREE && compactPos.isEmpty()) {
                    EMPTY
                } else {
                    BTreeTextRope(
                        tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer, minDegree),
                        idToTag = emptyMap(),
                        compactPositions = compactPos,
                    )
                }
            }
            val orderedIds = extractOrderedBaseIds(baseSequence)
            val insertsById = HashMap<FugueId, Char>(size)
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Insert<Char>) {
                    insertsById[op.id] = op.value
                }
            }
            val entities = ArrayList<TextEntity>(orderedIds.size)
            val idToTag = HashMap<FugueId, Double>(orderedIds.size)
            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                val ch = insertsById[id] ?: continue
                val isDel = deletions.isDeleted(id)
                val tag = (i + 1).toDouble()
                idToTag[id] = tag
                entities.add(TextEntity(id = id, char = ch, deleted = isDel, tag = tag))
            }
            val btree =
                MetricBTree.fromList(entities, TextMetricMonoid, TextEntityMeasurer, minDegree)
            return BTreeTextRope(btree, idToTag, compactPos)
        }
    }
}
