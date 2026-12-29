package io.github.ptitjes.lava.core.text.mdld

import io.github.ptitjes.lava.core.foundation.util.splitMix64
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdSpan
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

    override fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {
        markdown.collectAuthorLamports(into)
        ldRegister.recordAuthorLamport(into)
        prefixRegister.recordAuthorLamport(into)
    }

    override fun digest(): Long =
        splitMix64(markdown.digest() xor 0x1111111111111111L) xor
            splitMix64(ldRegister.digest() xor 0x2222222222222222L) xor
            splitMix64(prefixRegister.digest() xor 0x3333333333333333L)

    override fun sliceSince(attributeLamports: Map<ReplicaId, Long>): MdLdBlock? {
        val slicedMd = markdown.sliceSince(attributeLamports)
        val ldNewer = ldRegister.isNewerThan(attributeLamports)
        val prefixNewer = prefixRegister.isNewerThan(attributeLamports)
        if (slicedMd == null && !ldNewer && !prefixNewer) return null
        return MdLdBlock(
            markdown =
                slicedMd
                    ?: MdBlock(
                        kindRegister = markdown.kindRegister.asUnmodifiedSentinel(),
                        wrappersRegister = markdown.wrappersRegister.asUnmodifiedSentinel(),
                    ),
            ldRegister = if (ldNewer) ldRegister else ldRegister.asUnmodifiedSentinel(),
            prefixRegister =
                if (prefixNewer) prefixRegister else prefixRegister.asUnmodifiedSentinel(),
        )
    }

    public companion object {
        public val DEFAULT: MdLdBlock = MdLdBlock()
    }
}
