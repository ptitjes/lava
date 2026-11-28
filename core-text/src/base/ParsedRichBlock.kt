package io.github.ptitjes.lava.core.text.base

/**
 * Generic parsed block before insertion into a [io.github.ptitjes.lava.core.text.RichTextEditor].
 */
public data class ParsedRichBlock<out B, out S>(
    public val block: B,
    public val plainText: String,
    public val inlineSpans: List<ParsedRichSpan<S>> = emptyList(),
)
