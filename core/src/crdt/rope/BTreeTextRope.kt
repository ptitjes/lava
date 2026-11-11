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
) : BaseTextMetric {
    companion object {
        val ZERO: TextMetric = TextMetric(0, 0, 0, 0)
    }
}

internal object TextMetricMonoid : Monoid<TextMetric> {
    override val zero: TextMetric = TextMetric.ZERO

    override fun combine(a: TextMetric, b: TextMetric): TextMetric =
        TextMetric(
            entityCount = a.entityCount + b.entityCount,
            charCount = a.charCount + b.charCount,
            newlineCount = a.newlineCount + b.newlineCount,
            blockCount = a.blockCount + b.blockCount,
        )
}

internal object TextEntityMeasurer : Measurer<TextEntity, TextMetric> {
    override fun measure(element: TextEntity): TextMetric {
        if (element.deleted) {
            return TextMetric(
                entityCount = 1,
                charCount = 0,
                newlineCount = 0,
                blockCount = 0,
            )
        }
        val isNewline = if (element.char == '\n') 1 else 0
        return TextMetric(
            entityCount = 1,
            charCount = 1,
            newlineCount = isNewline,
            blockCount = isNewline,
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
    entityIndexById: Map<FugueId, Int>,
    compactPositions: Map<FugueId, FugueId> = emptyMap(),
) :
    BTreeBaseTextRope<TextEntity, TextMetric, BlockRange>(tree, entityIndexById, compactPositions),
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

    override fun blockSplitterEntityIndexOf(blockId: BlockId): Int = entityIndexOf(blockId.id)

    override fun prefixMetricAfterBlockNewline(
        splitterEntityIndex: Int,
        prefixBeforeSplitter: TextMetric,
    ): TextMetric =
        TextMetric(
            entityCount = prefixBeforeSplitter.entityCount + 1,
            charCount = prefixBeforeSplitter.charCount + 1,
            newlineCount = prefixBeforeSplitter.newlineCount + 1,
            blockCount = prefixBeforeSplitter.blockCount + 1,
        )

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
        val newTree = tree.insert(entityIndex, entity)
        val newIndexMap = shiftEntityIndexMapOnInsert(entityIndex, entity.id)
        return BTreeTextRope(newTree, newIndexMap, compactPositions)
    }

    /** Insert a batch of [entities] starting at [entityIndex] in $O(\log N + K)$ time. */
    fun insertEntities(entityIndex: Int, entities: List<TextEntity>): BTreeTextRope {
        if (entities.isEmpty()) return this
        if (entities.size == 1) return insertEntity(entityIndex, entities[0])
        val newTree = tree.insertAll(entityIndex, entities)
        val k = entities.size
        val updated = HashMap<FugueId, Int>(entityIndexById.size + k)
        if (entityIndex == tree.size) {
            updated.putAll(entityIndexById)
        } else {
            for ((id, idx) in entityIndexById) {
                updated[id] = if (idx >= entityIndex) idx + k else idx
            }
        }
        for (i in entities.indices) {
            updated[entities[i].id] = entityIndex + i
        }
        return BTreeTextRope(newTree, updated, compactPositions)
    }

    /** Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time. */
    fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): BTreeTextRope {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val newTree = tree.set(entityIndex, existing.copy(deleted = deleted))
        return BTreeTextRope(newTree, entityIndexById, compactPositions)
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

        return BTreeTextRope(currentTree, entityIndexById, compactPositions)
    }

    companion object {
        private val EMPTY: BTreeTextRope =
            BTreeTextRope(
                tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer),
                entityIndexById = emptyMap(),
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
                        entityIndexById = emptyMap(),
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
            val indexMap = HashMap<FugueId, Int>(orderedIds.size)
            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                val ch = insertsById[id] ?: continue
                val isDel = deletions.isDeleted(id)
                indexMap[id] = entities.size
                entities.add(TextEntity(id = id, char = ch, deleted = isDel))
            }
            val btree =
                MetricBTree.fromList(entities, TextMetricMonoid, TextEntityMeasurer, minDegree)
            return BTreeTextRope(btree, indexMap, compactPos)
        }
    }
}
