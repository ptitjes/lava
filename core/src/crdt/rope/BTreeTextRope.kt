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
public data class TextEntity(
    public val id: FugueId,
    public val char: Char,
    public val deleted: Boolean,
)

/**
 * Monoid summary for [BTreeTextRope] subtrees.
 *
 * - [entityCount]: total number of `baseSequence` entities (including tombstones)
 * - [charCount]: total number of visible (non-deleted) characters
 * - [newlineCount]: total number of visible (non-deleted) `\n` characters
 * - [blockCount]: total number of visible block-splitting `\n` characters (equals [newlineCount] in plain text)
 */
public data class TextMetric(
    public val entityCount: Int,
    public val charCount: Int,
    public val newlineCount: Int,
    public val blockCount: Int,
) {
    public companion object {
        public val ZERO: TextMetric = TextMetric(0, 0, 0, 0)
    }
}

public object TextMetricMonoid : Monoid<TextMetric> {
    override val zero: TextMetric = TextMetric.ZERO

    override fun combine(a: TextMetric, b: TextMetric): TextMetric = TextMetric(
        entityCount = a.entityCount + b.entityCount,
        charCount = a.charCount + b.charCount,
        newlineCount = a.newlineCount + b.newlineCount,
        blockCount = a.blockCount + b.blockCount,
    )
}

public object TextEntityMeasurer : Measurer<TextEntity, TextMetric> {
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
 * Immutable [TextRope] (`BlockRope<Unit>`) backed by a persistent [MetricBTree] over
 * [UndoableFugue] character entities (including zero-weight tombstones).
 *
 * Provides:
 * - $O(\log N)$ translation between `entityIndex` (in `baseSequence`), visible character `index: Int`,
 *   0-based [Position] `(line, column)`, and line-based [BlockRange]`<Unit>`s (where line 0 has
 *   [BlockId.HEAD] and subsequent lines have `BlockId(newlineId)`).
 * - $O(\log N)$ incremental updates on local insertion ([insertEntity]), deletion, and undeletion ([setEntityDeleted]).
 * - $O(N)$ bottom-up construction from [UndoableFugue] ([fromFugue]).
 */
public class BTreeTextRope internal constructor(
    public val tree: MetricBTree<TextEntity, TextMetric>,
    internal val entityIndexById: Map<FugueId, Int>,
) : TextRope {

    /** Total number of `baseSequence` entities (including tombstones). */
    public val entityCount: Int get() = tree.size

    override val length: Int get() = tree.summary.charCount

    override val lineCount: Int get() = tree.summary.newlineCount + 1

    override val blockCount: Int get() = tree.summary.blockCount + 1

    override fun get(index: Int): Char {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        val element = lookup.element
            ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        return element.char
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) {
            throw IndexOutOfBoundsException("startIndex=$startIndex, endIndex=$endIndex, length=$length")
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
        val endEntityIdx = if (endExclusive == length) {
            tree.size
        } else {
            tree.findByMetric { it.charCount >= endExclusive }.index + 1
        }
        val sb = StringBuilder(count)
        tree.forEachRange(startEntityIdx, endEntityIdx) { entity ->
            if (!entity.deleted && sb.length < count) {
                sb.append(entity.char)
            }
        }
        return sb.toString()
    }

    override fun toString(): String = text(0..<length)

    /**
     * Resolve the [TextEntity] at visible character [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun entityAtCharIndex(index: Int): TextEntity {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val lookup = tree.findByMetric { it.charCount > index }
        return lookup.element
            ?: throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
    }

    /**
     * Resolve the [FugueId] of the visible character at [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun idAtCharIndex(index: Int): FugueId = entityAtCharIndex(index).id

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new character at
     * visible character [index] (in `0..length`) should be inserted in $O(\log N)$ time.
     *
     * For `index == 0`, returns `0`.
     * For `index > 0`, returns the entity index immediately after the `(index - 1)`-th visible character,
     * so the new character has the `(index - 1)`-th visible character as its left origin in `baseSequence`.
     */
    public fun charIndexToInsertEntityIndex(index: Int): Int {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return 0
        val prevLookup = tree.findByMetric { it.charCount >= index }
        return prevLookup.index + 1
    }

    /**
     * Resolve the `baseSequence` `entityIndex` of the visible character at [index] (in `0 until length`) in $O(\log N)$ time.
     */
    public fun charIndexToEntityIndex(index: Int): Int {
        if (index < 0 || index >= length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return tree.findByMetric { it.charCount > index }.index
    }

    /**
     * Convert a `baseSequence` `entityIndex` (in `0..entityCount`) to the number of visible characters preceding it in $O(\log N)$ time.
     */
    public fun entityIndexToCharIndex(entityIndex: Int): Int {
        if (entityIndex < 0 || entityIndex > entityCount) {
            throw IndexOutOfBoundsException("Entity index $entityIndex out of bounds for entityCount $entityCount")
        }
        return tree.prefixSummary(entityIndex).charCount
    }

    /**
     * Lookup the `baseSequence` `entityIndex` for [id], or `-1` if [id] is not in the rope.
     */
    public fun entityIndexOf(id: FugueId): Int {
        val cached = entityIndexById[id]
        if (cached != null && cached in 0 until tree.size && tree[cached].id == id) {
            return cached
        }
        var found = -1
        tree.forEachIndexedRange(0, tree.size) { idx, entity, _ ->
            if (found == -1 && entity.id == id) {
                found = idx
            }
        }
        return found
    }

    override fun indexToPosition(index: Int): Position {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        if (index == 0) return Position.ZERO
        // Find the index-th visible character (1-based) to get the prefix summary before index
        val prevCharLookup = tree.findByMetric { it.charCount >= index }
        val prefixWithPrev = TextMetricMonoid.combine(prevCharLookup.prefixMetric, prevCharLookup.elementMetric)
        val line = prefixWithPrev.newlineCount
        if (line == 0) {
            return Position(line = 0, column = index)
        }
        // Find the line-th visible newline (1-based)
        val newlineLookup = tree.findByMetric { it.newlineCount >= line }
        val lineStartCharIndex = newlineLookup.prefixMetric.charCount + 1
        return Position(line = line, column = index - lineStartCharIndex)
    }

    override fun positionToIndex(position: Position): Int {
        val line = position.line
        if (line < 0 || line >= lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val range = lineRange(line)
        val lineLength = if (range.isEmpty()) 0 else (range.last - range.first + 1)
        if (position.column < 0 || position.column > lineLength) {
            throw IndexOutOfBoundsException(
                "Column ${position.column} out of bounds for line $line of length $lineLength",
            )
        }
        return range.first + position.column
    }

    override fun lineRange(line: Int): IntRange {
        if (line < 0 || line >= lineCount) {
            throw IndexOutOfBoundsException("Line $line out of bounds for lineCount $lineCount")
        }
        val startCharIdx = if (line == 0) {
            0
        } else {
            val prevNewline = tree.findByMetric { it.newlineCount >= line }
            prevNewline.prefixMetric.charCount + 1
        }
        val endExclusiveCharIdx = if (line == lineCount - 1) {
            length
        } else {
            val nextNewline = tree.findByMetric { it.newlineCount >= line + 1 }
            nextNewline.prefixMetric.charCount
        }
        return startCharIdx..<endExclusiveCharIdx
    }

    override val blocks: List<BlockRange<Unit>>
        get() {
            val count = blockCount
            val result = ArrayList<BlockRange<Unit>>(count)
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
                                attributes = Unit,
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
                    attributes = Unit,
                ),
            )
            return result
        }

    override fun blockAt(blockIndex: Int): BlockRange<Unit> {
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
            attributes = Unit,
        )
    }

    override fun blockAtIndex(index: Int): BlockRange<Unit> {
        if (index < 0 || index > length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        val pos = indexToPosition(index)
        return blockAt(pos.line)
    }

    override fun blockAtPosition(position: Position): BlockRange<Unit> {
        // Validate position (throws IndexOutOfBoundsException if line or column is invalid)
        positionToIndex(position)
        return blockAt(position.line)
    }

    override fun blockById(blockId: BlockId): BlockRange<Unit>? {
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
            attributes = Unit,
        )
    }

    // -------------------------------------------------------------------------
    // Incremental O(log N) Rope Updates
    // -------------------------------------------------------------------------

    /**
     * Insert a single [entity] at [entityIndex] in $O(\log N)$ time.
     */
    public fun insertEntity(entityIndex: Int, entity: TextEntity): BTreeTextRope {
        val newTree = tree.insert(entityIndex, entity)
        val newIndexMap = if (entityIndex == tree.size) {
            entityIndexById + (entity.id to entityIndex)
        } else {
            val updated = HashMap<FugueId, Int>(entityIndexById.size + 1)
            for ((k, v) in entityIndexById) {
                updated[k] = if (v >= entityIndex) v + 1 else v
            }
            updated[entity.id] = entityIndex
            updated
        }
        return BTreeTextRope(newTree, newIndexMap)
    }

    /**
     * Insert a batch of [entities] starting at [entityIndex] in $O(\log N + K)$ time.
     */
    public fun insertEntities(entityIndex: Int, entities: List<TextEntity>): BTreeTextRope {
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
    public fun setEntityDeletedAt(entityIndex: Int, deleted: Boolean): BTreeTextRope {
        val existing = tree[entityIndex]
        if (existing.deleted == deleted) return this
        val newTree = tree.set(entityIndex, existing.copy(deleted = deleted))
        return BTreeTextRope(newTree, entityIndexById)
    }

    /**
     * Update the deletion status of the entity with [id] in $O(\log N)$ time.
     */
    public fun setEntityDeleted(id: FugueId, deleted: Boolean): BTreeTextRope {
        val entityIndex = entityIndexOf(id)
        if (entityIndex < 0) return this
        return setEntityDeletedAt(entityIndex, deleted)
    }

    public companion object {
        private val EMPTY: BTreeTextRope = BTreeTextRope(
            tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer),
            entityIndexById = emptyMap(),
        )

        public fun empty(): BTreeTextRope = EMPTY

        /**
         * Reconstruct a [BTreeTextRope] in $O(N)$ bottom-up from an [UndoableFugue]`<Char>`.
         */
        public fun fromFugue(
            fugue: UndoableFugue<Char>,
            minDegree: Int = MetricBTree.DEFAULT_MIN_DEGREE,
        ): BTreeTextRope = fromBaseAndDeletions(fugue.baseSequence, fugue.deletions, minDegree)

        /**
         * Reconstruct a [BTreeTextRope] in $O(N)$ bottom-up from [baseSequence] and [deletions].
         */
        public fun fromBaseAndDeletions(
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

        /**
         * Extract the canonical sequence order of [FugueId]s in [baseSequence] by constructing
         * the Fugue tree over `baseSequence.operations()` using the exact Fugue ordering rules:
         * - Left children: ascending [FugueId].
         * - Right children: reverse rightOrigin sequence order, breaking ties by sender-id descending.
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
                val side: us.tractat.kuilt.crdt.FugueSide,
                val rightOrigin: FugueTreeNode?,
                val leftChildren: ArrayList<FugueTreeNode> = ArrayList(),
                val rightChildren: ArrayList<FugueTreeNode> = ArrayList(),
            )

            val nodes = HashMap<FugueId, FugueTreeNode>(insertsById.size + 1)
            val headNode = FugueTreeNode(
                id = FugueId.HEAD,
                parent = null,
                side = us.tractat.kuilt.crdt.FugueSide.Right,
                rightOrigin = null,
            )
            nodes[FugueId.HEAD] = headNode

            val sortedInserts = insertsById.values.sortedWith(
                compareBy({ it.id.lamport }, { it.id.replicaId.value }),
            )
            for (insert in sortedInserts) {
                val effectiveParentId = if (insert.parent == FugueId.HEAD || insert.parent in present) {
                    insert.parent
                } else {
                    nearestPresentAncestor(insert.parent)
                }
                val parentNode = nodes[effectiveParentId] ?: headNode
                val rightOriginNode = insert.rightOrigin?.let { ro ->
                    val effectiveRo = if (ro == FugueId.HEAD || ro in present) ro else nearestPresentAncestor(ro)
                    nodes[effectiveRo]
                }
                val node = FugueTreeNode(
                    id = insert.id,
                    parent = parentNode,
                    side = insert.side,
                    rightOrigin = rightOriginNode,
                )
                nodes[insert.id] = node
                if (insert.side == us.tractat.kuilt.crdt.FugueSide.Left) {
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
                    if (aAnc === b) return lastAncSideOfA == us.tractat.kuilt.crdt.FugueSide.Left
                }
                if (bDepth > aDepth) {
                    var d = bDepth
                    while (d > aDepth) {
                        lastAncSideOfB = bAnc.side
                        bAnc = bAnc.parent ?: return false
                        d--
                    }
                    if (bAnc === a) return lastAncSideOfB == us.tractat.kuilt.crdt.FugueSide.Right
                }

                while (aAnc.parent !== bAnc.parent) {
                    lastAncSideOfA = aAnc.side
                    lastAncSideOfB = bAnc.side
                    aAnc = aAnc.parent ?: break
                    bAnc = bAnc.parent ?: break
                }
                if (aAnc.side != bAnc.side) return aAnc.side == us.tractat.kuilt.crdt.FugueSide.Left
                val ancParent = aAnc.parent ?: return false
                val siblings = if (aAnc.side == us.tractat.kuilt.crdt.FugueSide.Left) {
                    ancParent.leftChildren
                } else {
                    ancParent.rightChildren
                }
                return siblings.indexOf(aAnc) < siblings.indexOf(bAnc)
            }

            fun isRightOriginLess(a: FugueTreeNode?, b: FugueTreeNode?): Boolean = when {
                a === b -> false
                a == null -> false
                b == null -> true
                else -> isNodeLess(a, b)
            }

            val rightComparator = Comparator<FugueTreeNode> { a, b ->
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
                for (i in cur.rightChildren.indices.reversed()) sortStack.addLast(cur.rightChildren[i])
                for (i in cur.leftChildren.indices.reversed()) sortStack.addLast(cur.leftChildren[i])
            }

            val result = ArrayList<FugueId>(insertsById.size)
            val traverseStack = ArrayDeque< Pair<FugueTreeNode, Boolean> >()
            traverseStack.addLast(headNode to false)
            while (traverseStack.isNotEmpty()) {
                val (node, emitOnly) = traverseStack.removeLast()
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
