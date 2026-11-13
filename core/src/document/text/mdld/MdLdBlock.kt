package io.github.ptitjes.lava.core.document.text.mdld

import io.github.ptitjes.lava.core.document.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.util.crdt.LWWRegister
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Stage 3 MD-LD block attribute CRDT composing Stage 2's [MdBlock] with independent [LWWRegister]s
 * for block-level [MdLdPayload] (`ldRegister`) and [MdLdPrefixDeclaration] (`prefixRegister`).
 */
@Serializable
public data class MdLdBlock(
    override val markdown: MdBlock = MdBlock.DEFAULT,
    public val ldRegister: LWWRegister<MdLdPayload?> = LWWRegister(null),
    public val prefixRegister: LWWRegister<MdLdPrefixDeclaration?> = LWWRegister(null),
) : Quilted<MdLdBlock>, MarkdownBlock<MdLdBlock> {

    public val ld: MdLdPayload?
        get() = ldRegister.value

    public val prefixDeclaration: MdLdPrefixDeclaration?
        get() = prefixRegister.value

    override val lamport: Long
        get() = maxOf(markdown.lamport, ldRegister.lamport, prefixRegister.lamport)

    override fun withMarkdown(newMarkdown: MdBlock): MdLdBlock = copy(markdown = newMarkdown)

    override fun formattingSpan(span: MdSpan): MdLdSpan = MdLdSpan.Formatting(span)

    public fun withLd(
        newLd: MdLdPayload?,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = ldRegister.replicaId,
    ): MdLdBlock =
        copy(
            ldRegister = LWWRegister(newLd, lamport, replicaId),
        )

    public fun withPrefix(
        newPrefix: MdLdPrefixDeclaration?,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = prefixRegister.replicaId,
    ): MdLdBlock =
        copy(
            prefixRegister = LWWRegister(newPrefix, lamport, replicaId),
        )

    override fun stamp(previous: MdLdBlock?, lamport: Long, replicaId: ReplicaId): MdLdBlock =
        MdLdBlock(
            markdown = markdown.stamp(previous?.markdown, lamport, replicaId),
            ldRegister = ldRegister.stampAgainst(previous?.ldRegister, lamport, replicaId),
            prefixRegister =
                prefixRegister.stampAgainst(previous?.prefixRegister, lamport, replicaId),
        )

    override fun piece(other: MdLdBlock): MdLdBlock =
        MdLdBlock(
            markdown = markdown.piece(other.markdown),
            ldRegister = ldRegister.piece(other.ldRegister),
            prefixRegister = prefixRegister.piece(other.prefixRegister),
        )

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    public companion object {
        public val DEFAULT: MdLdBlock = MdLdBlock()
    }
}
