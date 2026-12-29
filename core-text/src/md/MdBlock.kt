package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.foundation.util.splitMix64
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Lattice-merged compound Markdown block attributes stored in [AttributeMap] per [BlockId].
 *
 * Combines leaf [MdBlockKind] and ancestor [MdBlockWrapper] stack (from outermost to innermost)
 * using independent [LWWRegister] registers so concurrent updates to a block's kind and its wrapper
 * indentation merge deterministically via [Quilted.piece].
 */
@Serializable
public data class MdBlock(
    public val kindRegister: LWWRegister<MdBlockKind> = LWWRegister(MdBlockKind.Paragraph),
    public val wrappersRegister: LWWRegister<List<MdBlockWrapper>> = LWWRegister(emptyList()),
) : Quilted<MdBlock>, MarkdownBlock<MdBlock> {

    public constructor(
        kind: MdBlockKind,
        wrappers: List<MdBlockWrapper> = emptyList(),
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ) : this(
        kindRegister = LWWRegister(kind, lamport, replicaId),
        wrappersRegister = LWWRegister(wrappers, lamport, replicaId),
    )

    override val markdown: MdBlock
        get() = this

    override val kind: MdBlockKind
        get() = kindRegister.value

    override val wrappers: List<MdBlockWrapper>
        get() = wrappersRegister.value

    override val lamport: Long
        get() = maxOf(kindRegister.lamport, wrappersRegister.lamport)

    override fun withMarkdown(newMarkdown: MdBlock): MdBlock = newMarkdown

    override fun withKind(
        newKind: MdBlockKind,
        lamport: Long,
        replicaId: ReplicaId,
    ): MdBlock =
        copy(
            kindRegister = LWWRegister(newKind, lamport, replicaId),
        )

    override fun withWrappers(
        newWrappers: List<MdBlockWrapper>,
        lamport: Long,
        replicaId: ReplicaId,
    ): MdBlock =
        copy(
            wrappersRegister = LWWRegister(newWrappers, lamport, replicaId),
        )

    override fun withWrapperIdAt(
        depth: Int,
        newId: WrapperId,
        lamport: Long,
        replicaId: ReplicaId,
    ): MdBlock {
        val currentWrappers = wrappers
        require(depth in currentWrappers.indices) {
            "Wrapper depth $depth out of bounds (0..<${currentWrappers.size})"
        }
        val updated =
            currentWrappers.toMutableList().also { list ->
                list[depth] = list[depth].withId(newId)
            }
        return withWrappers(updated, lamport, replicaId)
    }

    override fun formattingSpan(span: MdSpan): MdSpan = span

    override fun stamp(previous: MdBlock?, lamport: Long, replicaId: ReplicaId): MdBlock =
        MdBlock(
            kindRegister = kindRegister.stampAgainst(previous?.kindRegister, lamport, replicaId),
            wrappersRegister =
                wrappersRegister.stampAgainst(previous?.wrappersRegister, lamport, replicaId),
        )

    override fun piece(other: MdBlock): MdBlock =
        MdBlock(
            kindRegister = kindRegister.piece(other.kindRegister),
            wrappersRegister = wrappersRegister.piece(other.wrappersRegister),
        )

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    override fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {
        kindRegister.recordAuthorLamport(into)
        wrappersRegister.recordAuthorLamport(into)
    }

    override fun digest(): Long =
        splitMix64(kindRegister.digest() xor 0x1111111111111111L) xor
            splitMix64(wrappersRegister.digest() xor 0x2222222222222222L)

    override fun sliceSince(attributeLamports: Map<ReplicaId, Long>): MdBlock? {
        val kindNewer = kindRegister.isNewerThan(attributeLamports)
        val wrappersNewer = wrappersRegister.isNewerThan(attributeLamports)
        if (!kindNewer && !wrappersNewer) return null
        return MdBlock(
            kindRegister = if (kindNewer) kindRegister else kindRegister.asUnmodifiedSentinel(),
            wrappersRegister =
                if (wrappersNewer) wrappersRegister else wrappersRegister.asUnmodifiedSentinel(),
        )
    }

    public companion object {
        public val DEFAULT: MdBlock = MdBlock()

        public fun paragraph(
            wrappers: List<MdBlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): MdBlock =
            MdBlock(
                kind = MdBlockKind.Paragraph,
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )

        public fun heading(
            level: Int = 1,
            wrappers: List<MdBlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): MdBlock =
            MdBlock(
                kind = MdBlockKind.Heading(level),
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )

        public fun codeBlock(
            language: String = "",
            wrappers: List<MdBlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): MdBlock =
            MdBlock(
                kind = MdBlockKind.CodeBlock(language),
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )
    }
}
