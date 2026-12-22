package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.rope.MetricBTree
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId

/**
 * Immutable [TextRope] backed by a persistent [io.github.ptitjes.lava.core.text.rope.MetricBTree]
 * over [UndoableFugue] character entities (including zero-weight tombstones).
 */
internal class BTreeTextRope
internal constructor(
    tree: MetricBTree<TextEntity, TextMetric>,
    idToTag: PersistentMap<FugueId, Long> = persistentMapOf(),
    compactPositions: Map<FugueId, FugueId> = emptyMap(),
) :
    BTreeBaseTextRope<TextEntity, TextMetric, Unit, BTreeTextRope>(
        tree,
        idToTag,
        compactPositions,
    ),
    TextRope<Unit> {

    internal override fun createRope(
        tree: MetricBTree<TextEntity, TextMetric>,
        idToTag: PersistentMap<FugueId, Long>,
        compactPositions: Map<FugueId, FugueId>,
    ): BTreeTextRope = BTreeTextRope(tree, idToTag, compactPositions)

    override fun blockAttributesFor(blockId: BlockId): Unit = Unit

    /**
     * Resolve the `baseSequence` `entityIndex` (in `0..entityCount`) where a new character at
     * visible character [index] (in `0..length`) should be inserted in $O(\log N)$ time.
     */
    fun charIndexToInsertEntityIndex(index: Int): Int {
        if (index !in 0..length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return rawEntityIndexAfterPrecedingChar(index)
    }

    companion object {
        private val EMPTY: BTreeTextRope =
            BTreeTextRope(
                tree = MetricBTree.empty(TextMetricMonoid, TextEntityMeasurer),
                idToTag = persistentMapOf(),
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
            val [tree, idToTag, compactPositions] =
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
