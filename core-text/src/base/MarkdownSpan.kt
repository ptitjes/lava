package io.github.ptitjes.lava.core.text.base

import io.github.ptitjes.lava.core.text.crdt.StampedAttribute
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle

/** Common contract for Markdown-capable inline span attribute types ([MdSpan] and `MdLdSpan`). */
public interface MarkdownSpan<out Self> : StampedAttribute<@UnsafeVariance Self> {
    public val mdSpan: MdSpan?

    public val style: MdSpanStyle?
        get() = mdSpan?.style

    public val expandBehavior: ExpandBehavior

    public val defaultExpandBehavior: ExpandBehavior
        get() = expandBehavior

    public fun withMdSpan(newMdSpan: MdSpan): Self
}
