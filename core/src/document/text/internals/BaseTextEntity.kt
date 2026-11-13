package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.text.base.BlockId
import us.tractat.kuilt.crdt.FugueId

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
