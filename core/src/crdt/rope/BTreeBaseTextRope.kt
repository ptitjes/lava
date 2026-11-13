package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.BlockRope
import io.github.ptitjes.lava.core.crdt.CaretBias
import io.github.ptitjes.lava.core.crdt.Position
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide

/** Common entity contract for elements stored in a [BTreeBaseTextRope]. */
internal interface BaseTextEntity<E : BaseTextEntity<E>> {
    val id: FugueId
    val deleted: Boolean
    val visibleChar: Char?

    /**
     * When this entity is an active block splitter, the [BlockId] of the block it opens; `null`
     * otherwise.
     */
    val openedBlockId: BlockId?

    /** Monotonic order tag for $O(\log N)$ entity index lookup without map shifting. */
    val tag: Double

    fun withTag(tag: Double): E

    fun withDeleted(deleted: Boolean): E
}

/** Common monoid metric contract for [BTreeBaseTextRope] subtrees. */
internal interface BaseTextMetric {
    val entityCount: Int
    val charCount: Int
    val newlineCount: Int
    val blockCount: Int
    val openedBlockIds: Set<BlockId>
    val maxTag: Double
}

/**
 * Shared persistent B-tree rope base class providing $O(\log N)$ character, line, [Position],
 * block, and `entityIndex` coordinate queries for both [BTreeTextRope] and [BTreeRichTextRope].
 */
internal abstract class BTreeBaseTextRope<
    E : BaseTextEntity<E>,
    M : BaseTextMetric,
    out Block,
    Self : BTreeBaseTextRope<E, M, Block, Self>,
>(
    internal val tree: MetricBTree<E, M>,
    internal val idToTag: Map<FugueId, Double> = emptyMap(),
    internal val compactPositions: Map<FugueId, FugueId> = emptyMap(),
) : BlockRope<Block>, CharSequence {

    /** Total number of `baseSequence` entities (including tombstones). */
    val entityCount: Int
        get() = tree.size

    override val length: Int
        get() = tree.summary.charCount

    override val lineCount: Int
        get() = tree.summary.newlineCount + 1

    override val blockCount: Int
        get() = tree.summary.blockCount + 1

    internal abstract fun createRope(
        tree: MetricBTree<E, M>,
        idToTag: Map<FugueId, Double>,
        compactPositions: Map<FugueId, FugueId>,
    ): Self

    /** Lookup the block-level attributes [Block] for [blockId]. */
    protected abstract fun blockAttributesFor(blockId: BlockId): Block

    private fun createBlockRange(
        id: BlockId,
        blockIndex: Int,
        charRange: IntRange,
        lineRange: IntRange,
    ): BlockRange<Block> =
        BlockRange(
            id = id,
            blockIndex = blockIndex,
            charRange = charRange,
            lineRange = lineRange,
            attributes = blockAttributesFor(id),
        )

    /**
     * Lookup the `entityIndex` of the block-splitting entity that opens [blockId], or `-1` if not
     * found.
     */
    protected open fun blockSplitterEntityIndexOf(blockId: BlockId): Int =
        findBlockSplitterEntityIndex(blockId)

    /**
     * Locate the block splitter entity index opening [blockId] in $O(\log N)$ time by descending
     * the augmented B-tree.
     */
    protected fun findBlockSplitterEntityIndex(blockId: BlockId): Int {
        if (blockId == BlockId.HEAD) return 0
        if (tree.isEmpty() || blockId !in tree.summary.openedBlockIds) return -1
        return findBlockSplitterInNode(tree.root, blockId, 0)
    }

    private fun findBlockSplitterInNode(
        node: MetricBTree.Node<E, M>,
        blockId: BlockId,
        prefixEntities: Int,
    ): Int {
        when (node) {
            is MetricBTree.Node.Leaf -> {
                for (i in node.items.indices) {
                    val item = node.items[i]
                    if (item.openedBlockId == blockId) {
                        return prefixEntities + i
                    }
                }
                return -1
            }
            is MetricBTree.Node.Internal -> {
                var running = prefixEntities
                for (child in node.children) {
                    if (blockId in child.summary.openedBlockIds) {
                        val res = findBlockSplitterInNode(child, blockId, running)
                        if (res != -1) return res
                    }
                    running += child.size
                }
                return -1
            }
        }
    }

    override fun get(index: Int): Char {
        if (index !in 0..<length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        val element =
            lookup.element
                ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        return element.visibleChar
            ?: throw IndexOutOfBoundsException("Entity at index $index has no visible character")
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) {
            throw IndexOutOfBoundsException(
                "startIndex=$startIndex, endIndex=$endIndex, length=$length",
            )
        }
        return text(startIndex..<endIndex)
    }

    override fun text(range: IntRange): String {
        if (range.isEmpty()) {
            require(range.first in 0..length) {
                "Range $range out of bounds for length $length"
            }
            return ""
        }
        val start = range.first
        val endExclusive = range.last + 1
        if (start < 0 || endExclusive > length || start > endExclusive) {
            throw IndexOutOfBoundsException("Range $range out of bounds for length $length")
        }
        val count = endExclusive - start
        if (count == 0) return ""
        val startEntityIdx = tree.findByMetric { it.charCount > start }.index
        val endEntityIdx =
            if (endExclusive == length) {
                tree.size
            } else {
                tree.findByMetric { it.charCount >= endExclusive }.index + 1
            }
        val sb = StringBuilder(count)
        tree.forEachRange(startEntityIdx, endEntityIdx) { entity ->
            val ch = entity.visibleChar
            if (ch != null && sb.length < count) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    override fun toString(): String = text(0..<length)

    /**
     * Resolve the entity [E] of the visible character at [index] (in `0 until length`) in $O(\log
     * N)$ time.
     */
    fun entityAtCharIndex(index: Int): E {
        if (index !in 0..<length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        return lookup.element
            ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
    }

    /**
     * Resolve the [FugueId] of the visible character at [index] (in `0 until length`) in $O(\log
     * N)$ time.
     */
    fun idAtCharIndex(index: Int): FugueId = entityAtCharIndex(index).id

    /**
     * Resolve the `baseSequence` `entityIndex` of the visible character at [index] (in `0 until
     * length`) in $O(\log N)$ time.
     */
    fun charIndexToEntityIndex(index: Int): Int {
        if (index !in 0..<length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return tree.findByMetric { it.charCount > index }.index
    }

    /**
     * Convert a `baseSequence` `entityIndex` (in `0..entityCount`) to the number of visible
     * characters preceding it in $O(\log N)$ time.
     */
    fun entityIndexToCharIndex(entityIndex: Int): Int {
        if (entityIndex !in 0..entityCount) {
            throw IndexOutOfBoundsException(
                "Entity index $entityIndex out of bounds for entityCount $entityCount",
            )
        }
        return tree.prefixSummary(entityIndex).charCount
    }

    /** Lookup the `baseSequence` `entityIndex` for [id], or `-1` if [id] is not in the rope. */
    fun entityIndexOf(id: FugueId): Int {
        val tag = idToTag[id] ?: return -1
        if (tree.isEmpty()) return -1
        val lookup = tree.findByMetric { it.maxTag >= tag }
        val candidate = lookup.element
        if (candidate != null && candidate.id == id) {
            return lookup.index
        }
        return -1
    }

    /**
     * Resolve a [CaretAnchor] for the visible character [index] (in `0..length`) and [bias] in
     * $O(\log N)$ time.
     *
     * - Under [CaretBias.Right] (or when `index == length`), anchors to the `(index - 1)`-th
     *   visible character (or [FugueId.HEAD] when `index == 0`), so the caret remains positioned
     *   immediately after that character.
     * - Under [CaretBias.Left] (when `index in 0 until length`), anchors to the `index`-th visible
     *   character, so the caret remains positioned immediately before that character.
     */
    override fun caretAnchorAt(index: Int, bias: CaretBias): CaretAnchor {
        if (index !in 0..length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (length == 0) {
            return CaretAnchor(FugueId.HEAD, bias)
        }
        return when (bias) {
            CaretBias.Right -> {
                if (index == 0) {
                    CaretAnchor(FugueId.HEAD, CaretBias.Right)
                } else {
                    CaretAnchor(idAtCharIndex(index - 1), CaretBias.Right)
                }
            }
            CaretBias.Left -> {
                if (index < length) {
                    CaretAnchor(idAtCharIndex(index), CaretBias.Left)
                } else {
                    CaretAnchor(idAtCharIndex(length - 1), CaretBias.Right)
                }
            }
        }
    }

    /**
     * Resolve a [CaretAnchor] back to a visible character index (`0..length`) in $O(\log N)$ time,
     * gracefully handling deleted tombstones and causally compacted [FugueId]s.
     */
    override fun resolveCaretAnchor(anchor: CaretAnchor): Int =
        resolveCaretAnchorOrNull(anchor) ?: 0

    override fun resolveCaretAnchorOrNull(anchor: CaretAnchor): Int? {
        val targetId = anchor.entityId
        if (targetId == FugueId.HEAD) return 0

        var entityIdx = entityIndexOf(targetId)
        var effectiveBias = anchor.bias

        if (entityIdx < 0 && compactPositions.isNotEmpty()) {
            var cur = targetId
            val visited = HashSet<FugueId>()
            while (cur != FugueId.HEAD && visited.add(cur)) {
                cur = compactPositions[cur] ?: break
                if (cur == FugueId.HEAD) return 0
                val ancIdx = entityIndexOf(cur)
                if (ancIdx >= 0) {
                    entityIdx = ancIdx
                    effectiveBias = CaretBias.Right
                    break
                }
            }
        }

        if (entityIdx < 0) return null
        val entity = tree[entityIdx]
        val charsBefore = tree.prefixSummary(entityIdx).charCount
        return if (entity.visibleChar != null) {
            when (effectiveBias) {
                CaretBias.Right -> (charsBefore + 1).coerceIn(0, length)
                CaretBias.Left -> charsBefore.coerceIn(0, length)
            }
        } else {
            charsBefore.coerceIn(0, length)
        }
    }

    /**
     * Return `0` when `index == 0`, or the `entityIndex` immediately after the `(index - 1)`-th
     * visible character.
     */
    protected fun rawEntityIndexAfterPrecedingChar(index: Int): Int {
        if (index == 0) return 0
        val prevLookup = tree.findByMetric { it.charCount >= index }
        return prevLookup.index + 1
    }

    protected fun computeInsertTag(entityIndex: Int): Double {
        if (tree.isEmpty()) return 0.0
        val leftTag = if (entityIndex > 0) tree[entityIndex - 1].tag else tree[0].tag - 1.0
        val rightTag =
            if (entityIndex < tree.size) tree[entityIndex].tag else tree[tree.size - 1].tag + 1.0
        val mid = (leftTag + rightTag) / 2.0
        return if (mid == leftTag || mid == rightTag) {
            leftTag + (rightTag - leftTag) * 0.5
        } else {
            mid
        }
    }

    protected fun computeBatchInsertTags(entityIndex: Int, count: Int): DoubleArray {
        if (count == 0) return DoubleArray(0)
        if (tree.isEmpty()) {
            return DoubleArray(count) { (it + 1).toDouble() }
        }
        val leftTag =
            if (entityIndex > 0) tree[entityIndex - 1].tag else tree[0].tag - (count + 1).toDouble()
        val rightTag =
            if (entityIndex < tree.size) tree[entityIndex].tag
            else tree[tree.size - 1].tag + (count + 1).toDouble()
        val step = (rightTag - leftTag) / (count + 1)
        return DoubleArray(count) { i -> leftTag + step * (i + 1) }
    }

    override fun indexToPosition(index: Int): Position {
        if (index !in 0..length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return Position.ZERO
        val prevCharLookup = tree.findByMetric { it.charCount >= index }
        val prefixWithPrev =
            tree.monoid.combine(prevCharLookup.prefixMetric, prevCharLookup.elementMetric)
        val line = prefixWithPrev.newlineCount
        if (line == 0) {
            return Position(line = 0, column = index)
        }
        val newlineLookup = tree.findByMetric { it.newlineCount >= line }
        val lineStartCharIndex = newlineLookup.prefixMetric.charCount + 1
        return Position(line = line, column = index - lineStartCharIndex)
    }

    override fun positionToIndex(position: Position): Int {
        val line = position.line
        if (line !in 0..<lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val range = lineRange(line)
        val lineLength = if (range.isEmpty()) 0 else (range.last - range.first + 1)
        if (position.column !in 0..lineLength) {
            throw IndexOutOfBoundsException(
                "Column ${position.column} out of bounds for line $line of length $lineLength",
            )
        }
        return range.first + position.column
    }

    override fun lineRange(line: Int): IntRange {
        if (line !in 0..<lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val startCharIdx =
            if (line == 0) {
                0
            } else {
                val prevNewline = tree.findByMetric { it.newlineCount >= line }
                prevNewline.prefixMetric.charCount + 1
            }
        val endExclusiveCharIdx =
            if (line == lineCount - 1) {
                length
            } else {
                val nextNewline = tree.findByMetric { it.newlineCount >= line + 1 }
                nextNewline.prefixMetric.charCount
            }
        return startCharIdx..<endExclusiveCharIdx
    }

    override val blocks: List<BlockRange<Block>> by
        lazy(LazyThreadSafetyMode.PUBLICATION) {
            computeBlocks()
        }

    override val blockIds: Set<BlockId>
        get() =
            if (tree.isEmpty()) setOf(BlockId.HEAD)
            else setOf(BlockId.HEAD) + tree.summary.openedBlockIds

    private fun computeBlocks(): List<BlockRange<Block>> {
        val count = blockCount
        val result = ArrayList<BlockRange<Block>>(count)
        var currentBlockId = BlockId.HEAD
        var currentBlockIndex = 0
        var currentStartChar = 0
        var currentStartLine = 0

        tree.queryRange(
            startIndex = 0,
            endExclusive = tree.size,
            shouldVisitSubtree = { _, _, summary -> summary.blockCount > 0 },
            visitor = { entityIdx, entity, _ ->
                val nextBlockId = entity.openedBlockId
                if (nextBlockId != null) {
                    val prefixAfterNewline = tree.prefixSummary(entityIdx + 1)
                    val endExclusiveChar = prefixAfterNewline.charCount - 1
                    val endInclusiveLine = prefixAfterNewline.newlineCount - 1
                    result.add(
                        createBlockRange(
                            id = currentBlockId,
                            blockIndex = currentBlockIndex,
                            charRange = currentStartChar..<endExclusiveChar,
                            lineRange = currentStartLine..endInclusiveLine,
                        ),
                    )
                    currentBlockId = nextBlockId
                    currentBlockIndex++
                    currentStartChar = prefixAfterNewline.charCount
                    currentStartLine = prefixAfterNewline.newlineCount
                }
            },
        )
        result.add(
            createBlockRange(
                id = currentBlockId,
                blockIndex = currentBlockIndex,
                charRange = currentStartChar..<length,
                lineRange = currentStartLine..(lineCount - 1),
            ),
        )
        return result
    }

    override fun blockByIndex(blockIndex: Int): BlockRange<Block> {
        if (blockIndex !in 0..<blockCount) {
            throw IndexOutOfBoundsException(
                "Block index $blockIndex out of bounds for blockCount $blockCount",
            )
        }
        val blockId: BlockId
        val startCharIdx: Int
        val startLineIdx: Int
        if (blockIndex == 0) {
            blockId = BlockId.HEAD
            startCharIdx = 0
            startLineIdx = 0
        } else {
            val splitterLookup = tree.findByMetric { it.blockCount >= blockIndex }
            val splitterEntity =
                splitterLookup.element
                    ?: throw IndexOutOfBoundsException("Block index $blockIndex out of bounds")
            blockId =
                splitterEntity.openedBlockId
                    ?: error(
                        "Block splitter at index ${splitterLookup.index} missing openedBlockId",
                    )
            val prefixAfterNewline =
                tree.monoid.combine(splitterLookup.prefixMetric, splitterLookup.elementMetric)
            startCharIdx = prefixAfterNewline.charCount
            startLineIdx = prefixAfterNewline.newlineCount
        }
        return resolveBlockRangeWithEnd(
            blockId = blockId,
            blockIndex = blockIndex,
            startCharIdx = startCharIdx,
            startLineIdx = startLineIdx,
        )
    }

    override fun blockAt(index: Int): BlockRange<Block> {
        if (index !in 0..length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return blockByIndex(0)
        val prevCharLookup = tree.findByMetric { it.charCount >= index }
        val blockIndex =
            tree.monoid
                .combine(prevCharLookup.prefixMetric, prevCharLookup.elementMetric)
                .blockCount
        return blockByIndex(blockIndex)
    }

    override fun blockById(blockId: BlockId): BlockRange<Block>? {
        if (blockId == BlockId.HEAD) {
            return blockByIndex(0)
        }
        val splitterIdx = blockSplitterEntityIndexOf(blockId)
        if (splitterIdx !in 0 until tree.size) return null
        val splitterEntity = tree[splitterIdx]
        if (splitterEntity.openedBlockId != blockId) return null
        val prefixBefore = tree.prefixSummary(splitterIdx)
        val prefixAfterNewline = tree.prefixSummary(splitterIdx + 1)
        val blockIndex = prefixBefore.blockCount + 1
        return resolveBlockRangeWithEnd(
            blockId = blockId,
            blockIndex = blockIndex,
            startCharIdx = prefixAfterNewline.charCount,
            startLineIdx = prefixAfterNewline.newlineCount,
        )
    }

    private fun resolveBlockRangeWithEnd(
        blockId: BlockId,
        blockIndex: Int,
        startCharIdx: Int,
        startLineIdx: Int,
    ): BlockRange<Block> {
        val endExclusiveCharIdx: Int
        val endInclusiveLineIdx: Int
        if (blockIndex == blockCount - 1) {
            endExclusiveCharIdx = length
            endInclusiveLineIdx = lineCount - 1
        } else {
            val nextSplitterLookup = tree.findByMetric { it.blockCount >= blockIndex + 1 }
            val nextPrefixAfterNewline =
                tree.monoid.combine(
                    nextSplitterLookup.prefixMetric,
                    nextSplitterLookup.elementMetric,
                )
            endExclusiveCharIdx = nextPrefixAfterNewline.charCount - 1
            endInclusiveLineIdx = nextPrefixAfterNewline.newlineCount - 1
        }
        return createBlockRange(
            id = blockId,
            blockIndex = blockIndex,
            charRange = startCharIdx..<endExclusiveCharIdx,
            lineRange = startLineIdx..endInclusiveLineIdx,
        )
    }

    /** Insert a single [entity] at [entityIndex] in $O(\log N)$ time. */
    fun insertEntity(entityIndex: Int, entity: E): Self {
        val tag = computeInsertTag(entityIndex)
        val entityWithTag = entity.withTag(tag)
        val newTree = tree.insert(entityIndex, entityWithTag)
        val newIdToTag = idToTag + (entity.id to tag)
        return createRope(newTree, newIdToTag, compactPositions)
    }

    /** Insert a batch of [entities] starting at [entityIndex] in $O(\log N + K)$ time. */
    fun insertEntities(entityIndex: Int, entities: List<E>): Self {
        if (entities.isEmpty()) {
            @Suppress("UNCHECKED_CAST")
            return this as Self
        }
        if (entities.size == 1) return insertEntity(entityIndex, entities[0])
        val tags = computeBatchInsertTags(entityIndex, entities.size)
        val entitiesWithTags = ArrayList<E>(entities.size)
        val newIdToTag = HashMap<FugueId, Double>(idToTag.size + entities.size)
        newIdToTag.putAll(idToTag)
        for (i in entities.indices) {
            val tag = tags[i]
            entitiesWithTags.add(entities[i].withTag(tag))
            newIdToTag[entities[i].id] = tag
        }
        val newTree = tree.insertAll(entityIndex, entitiesWithTags)
        return createRope(newTree, newIdToTag, compactPositions)
    }

    /** Update the deletion status of the entity at [entityIndex] in $O(\log N)$ time. */
    fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): Self {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) {
            @Suppress("UNCHECKED_CAST")
            return this as Self
        }
        val newTree = tree.set(entityIndex, existing.withDeleted(deleted))
        return createRope(newTree, idToTag, compactPositions)
    }

    /** Update the deletion status of the entity with [id] in $O(\log N)$ time. */
    fun setEntityDeleted(id: FugueId, deleted: Boolean): Self {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) {
            @Suppress("UNCHECKED_CAST")
            return this as Self
        }
        return setEntityDeletedAt(entityIndex, deleted)
    }

    /** Update the deletion status of a collection of entities in $O(K \log N)$ time. */
    fun setEntitiesDeleted(deletions: Map<FugueId, Boolean>): Self {
        if (deletions.isEmpty()) {
            @Suppress("UNCHECKED_CAST")
            return this as Self
        }
        var currentTree = tree
        var modified = false

        for ((id, deleted) in deletions) {
            val entityIndex = entityIndexOf(id)
            if (entityIndex < 0 || entityIndex >= currentTree.size) continue
            val existing = currentTree[entityIndex]
            if (existing.deleted == deleted) continue
            currentTree = currentTree.set(entityIndex, existing.withDeleted(deleted))
            modified = true
        }

        if (!modified) {
            @Suppress("UNCHECKED_CAST")
            return this as Self
        }

        return createRope(currentTree, idToTag, compactPositions)
    }

    companion object {
        internal fun <T, E : BaseTextEntity<E>, M : BaseTextMetric> buildTreeFromBaseAndDeletions(
            baseSequence: Fugue<T>,
            deletions: ReversibleDeletions<FugueId>,
            monoid: Monoid<M>,
            measurer: Measurer<E, M>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
            createEntity: (id: FugueId, value: T, deleted: Boolean, tag: Double) -> E,
        ): Triple<MetricBTree<E, M>, Map<FugueId, Double>, Map<FugueId, FugueId>> {
            val size = baseSequence.size
            val compactPos = extractCompactPositions(baseSequence)
            if (size == 0) {
                return Triple(
                    MetricBTree.empty(monoid, measurer, minDegree),
                    emptyMap(),
                    compactPos,
                )
            }
            val orderedIds = extractOrderedBaseIds(baseSequence)
            val insertsById = HashMap<FugueId, T>(size)
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Insert<T>) {
                    insertsById[op.id] = op.value
                }
            }

            val entities = ArrayList<E>(orderedIds.size)
            val idToTag = HashMap<FugueId, Double>(orderedIds.size)
            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                val item = insertsById[id] ?: continue
                val isDel = deletions.isDeleted(id)
                val tag = (i + 1).toDouble()
                idToTag[id] = tag
                entities.add(createEntity(id, item, isDel, tag))
            }

            val tree =
                MetricBTree.fromList(
                    elements = entities,
                    monoid = monoid,
                    measurer = measurer,
                    minDegree = minDegree,
                )
            return Triple(tree, idToTag, compactPos)
        }

        internal fun <V> extractCompactPositions(baseSequence: Fugue<V>): Map<FugueId, FugueId> {
            var map: HashMap<FugueId, FugueId>? = null
            for (op in baseSequence.operations()) {
                if (op is FugueOp.Compact && op.positions.isNotEmpty()) {
                    if (map == null) map = HashMap(op.positions.size)
                    map.putAll(op.positions)
                }
            }
            return map ?: emptyMap()
        }

        /**
         * Extract the canonical sequence order of [FugueId]s in [baseSequence] by constructing the
         * Fugue tree over `baseSequence.operations()` using the exact Fugue ordering rules:
         * - Left children: ascending [FugueId].
         * - Right children: reverse rightOrigin sequence order, breaking ties by sender-id
         *   descending.
         */
        internal fun <V> extractOrderedBaseIds(baseSequence: Fugue<V>): List<FugueId> {
            val ops = baseSequence.operations().toList()
            if (ops.isEmpty()) return emptyList()

            val insertsById = HashMap<FugueId, FugueOp.Insert<V>>(ops.size)
            val compactPositions = HashMap<FugueId, FugueId>()
            val tombstones = HashSet<FugueId>()
            val compactedIds = HashSet<FugueId>()

            for (op in ops) {
                when (op) {
                    is FugueOp.Insert<V> -> insertsById[op.id] = op
                    is FugueOp.Remove<V> -> tombstones.add(op.id)
                    is FugueOp.Compact -> {
                        compactPositions.putAll(op.positions)
                        compactedIds.addAll(op.positions.keys)
                    }
                }
            }
            for (gcId in compactedIds) {
                insertsById.remove(gcId)
                tombstones.remove(gcId)
            }
            if (insertsById.isEmpty()) return emptyList()

            val present = insertsById.keys

            fun nearestPresentAncestor(id: FugueId): FugueId {
                var cur = id
                val visited = HashSet<FugueId>()
                while (cur != FugueId.HEAD && cur !in present && visited.add(cur)) {
                    cur = compactPositions[cur] ?: return FugueId.HEAD
                }
                return if (cur == FugueId.HEAD || cur in present) cur else FugueId.HEAD
            }

            class FugueTreeNode(
                val id: FugueId,
                val parent: FugueTreeNode?,
                val side: FugueSide,
                val rightOrigin: FugueTreeNode?,
                val leftChildren: ArrayList<FugueTreeNode> = ArrayList(),
                val rightChildren: ArrayList<FugueTreeNode> = ArrayList(),
            )

            val nodes = HashMap<FugueId, FugueTreeNode>(insertsById.size + 1)
            val headNode =
                FugueTreeNode(
                    id = FugueId.HEAD,
                    parent = null,
                    side = FugueSide.Right,
                    rightOrigin = null,
                )
            nodes[FugueId.HEAD] = headNode

            val sortedInserts =
                insertsById.values.sortedWith(
                    compareBy({ it.id.lamport }, { it.id.replicaId.value }),
                )
            for (insert in sortedInserts) {
                val effectiveParentId =
                    if (insert.parent == FugueId.HEAD || insert.parent in present) {
                        insert.parent
                    } else {
                        nearestPresentAncestor(insert.parent)
                    }
                val parentNode = nodes[effectiveParentId] ?: headNode
                val rightOriginNode =
                    insert.rightOrigin?.let { ro ->
                        val effectiveRo =
                            if (ro == FugueId.HEAD || ro in present) ro
                            else nearestPresentAncestor(ro)
                        nodes[effectiveRo]
                    }
                val node =
                    FugueTreeNode(
                        id = insert.id,
                        parent = parentNode,
                        side = insert.side,
                        rightOrigin = rightOriginNode,
                    )
                nodes[insert.id] = node
                if (insert.side == FugueSide.Left) {
                    parentNode.leftChildren.add(node)
                } else {
                    parentNode.rightChildren.add(node)
                }
            }

            fun treeDepth(node: FugueTreeNode): Int {
                var depth = 0
                var current = node
                while (true) {
                    current = current.parent ?: break
                    depth++
                }
                return depth
            }

            fun isNodeLess(a: FugueTreeNode, b: FugueTreeNode): Boolean {
                val aDepth = treeDepth(a)
                val bDepth = treeDepth(b)
                var aAnc = a
                var bAnc = b
                var lastAncSideOfA = a.side
                var lastAncSideOfB = b.side

                if (aDepth > bDepth) {
                    var d = aDepth
                    while (d > bDepth) {
                        lastAncSideOfA = aAnc.side
                        aAnc = aAnc.parent ?: return false
                        d--
                    }
                    if (aAnc === b) return lastAncSideOfA == FugueSide.Left
                }
                if (bDepth > aDepth) {
                    var d = bDepth
                    while (d > aDepth) {
                        lastAncSideOfB = bAnc.side
                        bAnc = bAnc.parent ?: return false
                        d--
                    }
                    if (bAnc === a) return lastAncSideOfB == FugueSide.Right
                }

                while (aAnc.parent !== bAnc.parent) {
                    lastAncSideOfA = aAnc.side
                    lastAncSideOfB = bAnc.side
                    aAnc = aAnc.parent ?: break
                    bAnc = bAnc.parent ?: break
                }
                if (aAnc.side != bAnc.side) return aAnc.side == FugueSide.Left
                val ancParent = aAnc.parent ?: return false
                val siblings =
                    if (aAnc.side == FugueSide.Left) {
                        ancParent.leftChildren
                    } else {
                        ancParent.rightChildren
                    }
                return siblings.indexOf(aAnc) < siblings.indexOf(bAnc)
            }

            fun isRightOriginLess(a: FugueTreeNode?, b: FugueTreeNode?): Boolean =
                when {
                    a === b -> false
                    a == null -> false
                    b == null -> true
                    else -> isNodeLess(a, b)
                }

            val rightComparator =
                Comparator<FugueTreeNode> { a, b ->
                    val roA = a.rightOrigin
                    val roB = b.rightOrigin
                    when {
                        isRightOriginLess(roA, roB) -> 1
                        isRightOriginLess(roB, roA) -> -1
                        else -> b.id.compareTo(a.id)
                    }
                }

            val sortStack = ArrayDeque<FugueTreeNode>()
            sortStack.addLast(headNode)
            while (sortStack.isNotEmpty()) {
                val cur = sortStack.removeLast()
                if (cur.leftChildren.size > 1) {
                    cur.leftChildren.sortWith(compareBy { it.id })
                }
                if (cur.rightChildren.size > 1) {
                    cur.rightChildren.sortWith(rightComparator)
                }
                for (i in cur.rightChildren.indices.reversed()) sortStack.addLast(
                    cur.rightChildren[i],
                )
                for (i in cur.leftChildren.indices.reversed()) sortStack.addLast(
                    cur.leftChildren[i],
                )
            }

            val result = ArrayList<FugueId>(insertsById.size)
            val traverseStack = ArrayDeque<Pair<FugueTreeNode, Boolean>>()
            traverseStack.addLast(headNode to false)
            while (traverseStack.isNotEmpty()) {
                val [node, emitOnly] = traverseStack.removeLast()
                if (emitOnly) {
                    if (node.id != FugueId.HEAD && node.id !in tombstones) {
                        result.add(node.id)
                    }
                } else {
                    for (i in node.rightChildren.indices.reversed()) {
                        traverseStack.addLast(node.rightChildren[i] to false)
                    }
                    if (node.id != FugueId.HEAD) {
                        traverseStack.addLast(node to true)
                    }
                    for (i in node.leftChildren.indices.reversed()) {
                        traverseStack.addLast(node.leftChildren[i] to false)
                    }
                }
            }
            return result
        }
    }
}
