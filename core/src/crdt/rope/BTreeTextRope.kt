package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp

/**
 * Individual entity stored in a [BTreeTextRope], representing one element of `UndoableFugue<Char>.baseSequence`
 * (including zero-weight tombstones).
 */
internal data class TextEntity(
    override val id: FugueId,
    val char: Char,
    override val deleted: Boolean,
) : BaseTextEntity {
    override val visibleChar: Char?
        get() = if (deleted) null else char
}

/**
 * Monoid summary for [BTreeTextRope] subtrees.
 *
 * - [entityCount]: total number of `baseSequence` entities (including tombstones)
 * - [charCount]: total number of visible (non-deleted) characters
 * - [newlineCount]: total number of visible (non-deleted) `\n` characters
 * - [blockCount]: total number of visible block-splitting `\n` characters (equals [newlineCount] in plain text)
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

    override fun combine(a: TextMetric, b: TextMetric): TextMetric = TextMetric(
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
 * Immutable [TextRope] backed by a persistent [MetricBTree] over
 * [UndoableFugue] character entities (including zero-weight tombstones).
 */
internal class BTreeTextRope internal constructor(
    tree: MetricBTree<TextEntity, TextMetric>,
    entityIndexById: Map<FugueId, Int>,
) : BTreeBaseTextRope<TextEntity, TextMetric>(tree, entityIndexById), TextRope {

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

    override val blocks: List<BlockRange>
        get() {
            val count = blockCount
            val result = ArrayList<BlockRange>(count)
            var currentBlockId = BlockId.HEAD
            var currentBlockIndex = 0
            var currentStartChar = 0

            tree.queryRange(
                startIndex = 0,
                endExclusive = tree.size,
                shouldVisitSubtree = { _, _, summary -> summary.newlineCount > 0 },
                visitor = { entityIdx, entity, _ ->
                    if (!entity.deleted && entity.char == '\n') {
                        val newlineCharIdx = tree.prefixSummary(entityIdx).charCount
                        result.add(
                            BlockRange(
                                id = currentBlockId,
                                blockIndex = currentBlockIndex,
                                charRange = currentStartChar..<newlineCharIdx,
                                lineRange = currentBlockIndex..currentBlockIndex,
                            ),
                        )
                        currentBlockId = BlockId(entity.id)
                        currentBlockIndex++
                        currentStartChar = newlineCharIdx + 1
                    }
                },
            )
            result.add(
                BlockRange(
                    id = currentBlockId,
                    blockIndex = currentBlockIndex,
                    charRange = currentStartChar..<length,
                    lineRange = currentBlockIndex..currentBlockIndex,
                ),
            )
            return result
        }

    override fun blockAt(blockIndex: Int): BlockRange {
        if (blockIndex < 0 || blockIndex >= blockCount) {
            throw IndexOutOfBoundsException("Block index $blockIndex out of bounds for blockCount $blockCount")
        }
        val blockId: BlockId
        val startCharIdx: Int
        if (blockIndex == 0) {
            blockId = BlockId.HEAD
            startCharIdx = 0
        } else {
            val prevNewline = tree.findByMetric { it.newlineCount >= blockIndex }
            val newlineEntity = prevNewline.element
                ?: throw IndexOutOfBoundsException("Block index $blockIndex out of bounds")
            blockId = BlockId(newlineEntity.id)
            startCharIdx = prevNewline.prefixMetric.charCount + 1
        }
        val endExclusiveCharIdx = if (blockIndex == blockCount - 1) {
            length
        } else {
            val nextNewline = tree.findByMetric { it.newlineCount >= blockIndex + 1 }
            nextNewline.prefixMetric.charCount
        }
        return BlockRange(
            id = blockId,
            blockIndex = blockIndex,
            charRange = startCharIdx..<endExclusiveCharIdx,
            lineRange = blockIndex..blockIndex,
        )
    }

    override fun blockAtIndex(index: Int): BlockRange {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val pos = indexToPosition(index)
        return blockAt(pos.line)
    }

    override fun blockAtPosition(position: Position): BlockRange {
        positionToIndex(position)
        return blockAt(position.line)
    }

    override fun blockById(blockId: BlockId): BlockRange? {
        if (blockId == BlockId.HEAD) {
            return blockAt(0)
        }
        val entityIdx = entityIndexOf(blockId.id)
        if (entityIdx < 0) return null
        val entity = tree[entityIdx]
        if (entity.deleted || entity.char != '\n') return null
        val prefix = tree.prefixSummary(entityIdx)
        val blockIndex = prefix.newlineCount + 1
        val startCharIdx = prefix.charCount + 1
        val endExclusiveCharIdx = if (blockIndex == blockCount - 1) {
            length
        } else {
            val nextNewline = tree.findByMetric { it.newlineCount >= blockIndex + 1 }
            nextNewline.prefixMetric.charCount
        }
        return BlockRange(
            id = blockId,
            blockIndex = blockIndex,
            charRange = startCharIdx..<endExclusiveCharIdx,
            lineRange = blockIndex..blockIndex,
        )
    }

    /**
     * Insert a single [entity] at [entityIndex] in $O(\log N)$ time.
     */
    fun insertEntity(entityIndex: Int, entity: TextEntity): BTreeTextRope {
        val newTree = tree.insert(entityIndex, entity)
        val newIndexMap = shiftEntityIndexMapOnInsert(entityIndex, entity.id)
        return BTreeTextRope(newTree, newIndexMap)
    }

    /**
     * Insert a batch of [entities] starting at [entityIndex] in $O(\log N + K)$ time.
     */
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
        return BTreeTextRope(newTree, updated)
    }

    /**
     * Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time.
     */
    fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): BTreeTextRope {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val newTree = tree.set(entityIndex, existing.copy(deleted = deleted))
        return BTreeTextRope(newTree, entityIndexById)
    }

    /**
     * Update the deletion status of the entity with [id] in $O(\log N)$ time.
     */
    fun setEntityDeleted(id: FugueId, deleted: Boolean): BTreeTextRope {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) return this
        return setEntityDeletedAt(entityIndex, deleted)
    }

    companion object {
        private val EMPTY: BTreeTextRope = BTreeTextRope(
            tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer),
            entityIndexById = emptyMap(),
        )

        fun empty(): BTreeTextRope = EMPTY

        /**
         * Reconstruct a [BTreeTextRope] in $O(N)$ bottom-up from an [UndoableFugue]`<Char>`.
         */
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
            if (size == 0) {
                return if (minDegree == MetricBTree.DEFAULT_MIN_DEGREE) {
                    EMPTY
                } else {
                    BTreeTextRope(
                        tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer, minDegree),
                        entityIndexById = emptyMap(),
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
            val btree = MetricBTree.fromList(entities, TextMetricMonoid, TextEntityMeasurer, minDegree)
            return BTreeTextRope(btree, indexMap)
        }
    }
}
