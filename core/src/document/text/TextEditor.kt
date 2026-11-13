package io.github.ptitjes.lava.core.document.text

/**
 * Scoped transactional editing receiver for block-partitioned documents (`Document.edit { ... }`).
 */
public interface TextEditor<out Block> : TextRope<Block> {
    public fun insert(index: Int, text: CharSequence)

    public fun delete(range: IntRange)

    public fun replace(range: IntRange, text: CharSequence) {
        delete(range)
        insert(range.first, text)
    }
}
