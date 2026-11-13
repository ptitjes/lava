package io.github.ptitjes.lava.core.document.text.base

/**
 * A resolved character-offset span within a
 * [io.github.ptitjes.lava.core.document.text.RichTextRope] with start and end bounds and attribute
 * [payload].
 */
public data class SpanRange<out Span>(
    public val spanId: SpanId,
    public val start: Int,
    public val end: Int,
    public val payload: Span,
    public val expand: ExpandBehavior = ExpandBehavior.Both,
)
