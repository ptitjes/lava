package io.github.ptitjes.lava.core.document.text

internal enum class RichTextEditType {
    INSERT_TEXT,
    DELETE_TEXT,
    SPLIT_BLOCK,
    JOIN_BLOCK,
    UPDATE_BLOCK,
    FORMAT_SPAN,
    UNFORMAT_SPAN,
    UPDATE_SPAN,
}
