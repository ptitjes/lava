package io.github.ptitjes.lava.core.document.text.base

/** Generic parsed inline span relative to a single block's plain text. */
public data class ParsedRichSpan<out S>(
    public val start: Int,
    public val end: Int,
    public val attributes: S,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
    public val spanId: SpanId = SpanId.random(),
)
