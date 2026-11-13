package io.github.ptitjes.lava.core.document.text.internals

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.RichTextItem
import us.tractat.kuilt.crdt.FugueId

/**
 * Individual entity stored in a [BTreeRichTextRope], representing one element of
 * `UndoableFugue<RichTextItem>.baseSequence` (including zero-weight tombstones,
 * [RichTextItem.BlockBreak]s, and [RichTextItem.SpanAnchor]s).
 */
internal data class RichTextEntity(
    override val id: FugueId,
    val item: RichTextItem,
    override val deleted: Boolean,
    override val tag: Double = 0.0,
) : BaseTextEntity<RichTextEntity> {
    override val visibleChar: Char?
        get() =
            if (deleted) {
                null
            } else {
                when (item) {
                    is RichTextItem.Text -> item.char
                    is RichTextItem.BlockBreak -> '\n'
                    is RichTextItem.SpanAnchor -> null
                }
            }

    override val openedBlockId: BlockId?
        get() = if (!deleted && item is RichTextItem.BlockBreak) BlockId(id) else null

    override fun withTag(tag: Double): RichTextEntity = copy(tag = tag)

    override fun withDeleted(deleted: Boolean): RichTextEntity = copy(deleted = deleted)
}
