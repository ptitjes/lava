package io.github.ptitjes.lava.core.crdt.rope

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.TextRope
import io.github.ptitjes.lava.core.crdt.fugue.ReversibleDeletions
import io.github.ptitjes.lava.core.crdt.fugue.UndoableFugue
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId

/**
 * Individual entity stored in a [BTreeTextRope], representing one element of
 * `UndoableFugue<Char>.baseSequence` (including zero-weight tombstones).
 */
internal data class TextEntity(
    override val id: FugueId,
    val char: Char,
    override val deleted: Boolean,
    override val tag: Double = 0.0,
) : BaseTextEntity<TextEntity> {
    override val visibleChar: Char?
        get() = if (deleted) null else char

    override val openedBlockId: BlockId?
        get() = if (!deleted && char == '\n') BlockId(id) else null

    override fun withTag(tag: Double): TextEntity = copy(tag = tag)

    override fun withDeleted(deleted: Boolean): TextEntity = copy(deleted = deleted)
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
    BTreeBaseTextRope<TextEntity, TextMetric, BlockRange, BTreeTextRope>(
        tree,
        idToTag,
        compactPositions,
    ),
    TextRope {

    internal override fun createRope(
        tree: MetricBTree<TextEntity, TextMetric>,
        idToTag: Map<FugueId, Double>,
        compactPositions: Map<FugueId, FugueId>,
    ): BTreeTextRope = BTreeTextRope(tree, idToTag, compactPositions)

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
            val (tree, idToTag, compactPositions) =
                buildTreeFromBaseAndDeletions(
                    baseSequence = baseSequence,
                    deletions = deletions,
                    monoid = TextMetricMonoid,
                    measurer = TextEntityMeasurer,
                    minDegree = minDegree,
                ) { id, ch, deleted, tag ->
                    TextEntity(id = id, char = ch, deleted = deleted, tag = tag)
                }
            return BTreeTextRope(tree, idToTag, compactPositions)
        }
    }
}
