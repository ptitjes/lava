package io.github.ptitjes.lava.core.document.text.base

import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.md.WrapperId
import io.github.ptitjes.lava.core.document.util.crdt.StampedAttribute
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Common contract for Markdown-capable block attribute types
 * ([io.github.ptitjes.lava.core.document.text.md.MdBlock] and `MdLdBlock`).
 */
public interface MarkdownBlock<out Self> : StampedAttribute<@UnsafeVariance Self> {
    public val markdown: MdBlock

    public val kind: MdBlockKind
        get() = markdown.kind

    public val wrappers: List<MdBlockWrapper>
        get() = markdown.wrappers

    public fun withMarkdown(newMarkdown: MdBlock): Self

    public fun withKind(
        newKind: MdBlockKind,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.kindRegister.replicaId,
    ): Self = withMarkdown(markdown.withKind(newKind, lamport, replicaId))

    public fun withWrappers(
        newWrappers: List<MdBlockWrapper>,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.wrappersRegister.replicaId,
    ): Self = withMarkdown(markdown.withWrappers(newWrappers, lamport, replicaId))

    public fun withWrapperIdAt(
        depth: Int,
        newId: WrapperId,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.wrappersRegister.replicaId,
    ): Self = withMarkdown(markdown.withWrapperIdAt(depth, newId, lamport, replicaId))

    public fun formattingSpan(span: MdSpan): MarkdownSpan<*>
}
