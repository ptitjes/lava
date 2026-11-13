package io.github.ptitjes.lava.core.document.text.base

import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.document.util.crdt.StampedAttribute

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
