package io.github.ptitjes.lava.core.text

import us.tractat.kuilt.crdt.FugueId

internal data class TextUndoEntry(
    val editType: TextEditType,
    val fugueId: FugueId,
    val char: Char,
    override val index: Int,
    override val timestamp: Long,
) : UndoOperation<TextEditType> {
    override val kind: TextEditType
        get() = editType

    override val text: String
        get() = char.toString()
}
