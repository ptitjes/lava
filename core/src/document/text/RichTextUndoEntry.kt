package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.UndoOperation
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.SpanId
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Quilted

internal data class RichTextUndoEntry<Block : Quilted<Block>, Span : Quilted<Span>>(
    val editType: RichTextEditType,
    val fugueId: FugueId? = null,
    val startAnchorId: FugueId? = null,
    val endAnchorId: FugueId? = null,
    val char: Char? = null,
    val blockId: BlockId? = null,
    val previousBlockAttributes: Block? = null,
    val newBlockAttributes: Block? = null,
    val spanId: SpanId? = null,
    val previousSpanAttributes: Span? = null,
    val newSpanAttributes: Span? = null,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<RichTextEditType> {
    val payload: Span?
        get() = newSpanAttributes ?: previousSpanAttributes

    override val kind: RichTextEditType
        get() = editType

    override val text: String?
        get() = char?.toString()
}
