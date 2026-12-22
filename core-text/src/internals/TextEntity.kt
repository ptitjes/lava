package io.github.ptitjes.lava.core.text.internals

import io.github.ptitjes.lava.core.text.base.BlockId
import us.tractat.kuilt.crdt.FugueId

/**
 * Individual entity stored in a [BTreeTextRope], representing one element of
 * `UndoableFugue<Char>.baseSequence` (including zero-weight tombstones).
 */
internal data class TextEntity(
    override val id: FugueId,
    val char: Char,
    override val deleted: Boolean,
    override val tag: Long = 0L,
) : BaseTextEntity<TextEntity> {
    override val visibleChar: Char?
        get() = if (deleted) null else char

    override val openedBlockId: BlockId?
        get() = if (!deleted && char == '\n') BlockId(id) else null

    override fun withTag(tag: Long): TextEntity = copy(tag = tag)

    override fun withDeleted(deleted: Boolean): TextEntity = copy(deleted = deleted)
}
