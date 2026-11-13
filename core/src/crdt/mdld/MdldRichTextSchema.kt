package io.github.ptitjes.lava.core.crdt.mdld

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.markdown.MarkdownBlock
import io.github.ptitjes.lava.core.crdt.markdown.MarkdownSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import io.github.ptitjes.lava.core.format.mdld.MDLDPayload
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Block-level MD-LD prefix declaration (`[prefix] <namespaceIri>`). */
@Serializable
public data class MdldPrefixDeclaration(
    public val prefix: String,
    public val namespaceIri: String,
)

/**
 * Stage 3 MD-LD block attribute CRDT composing Stage 2's [MdBlock] with independent [LWWRegister]s
 * for block-level [MDLDPayload] (`ldRegister`) and [MdldPrefixDeclaration] (`prefixRegister`).
 */
@Serializable
public data class MdldBlock(
    override val markdown: MdBlock = MdBlock.DEFAULT,
    public val ldRegister: LWWRegister<MDLDPayload?> = LWWRegister(null),
    public val prefixRegister: LWWRegister<MdldPrefixDeclaration?> = LWWRegister(null),
) : Quilted<MdldBlock>, MarkdownBlock<MdldBlock> {

    public val ld: MDLDPayload?
        get() = ldRegister.value

    public val prefixDeclaration: MdldPrefixDeclaration?
        get() = prefixRegister.value

    override val lamport: Long
        get() = maxOf(markdown.lamport, ldRegister.lamport, prefixRegister.lamport)

    override fun withMarkdown(newMarkdown: MdBlock): MdldBlock = copy(markdown = newMarkdown)

    override fun formattingSpan(span: MdSpan): MdldSpan = MdldSpan.Formatting(span)

    public fun withLd(
        newLd: MDLDPayload?,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = ldRegister.replicaId,
    ): MdldBlock =
        copy(
            ldRegister = LWWRegister(newLd, lamport, replicaId),
        )

    public fun withPrefix(
        newPrefix: MdldPrefixDeclaration?,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = prefixRegister.replicaId,
    ): MdldBlock =
        copy(
            prefixRegister = LWWRegister(newPrefix, lamport, replicaId),
        )

    override fun stamp(previous: MdldBlock?, lamport: Long, replicaId: ReplicaId): MdldBlock =
        MdldBlock(
            markdown = markdown.stamp(previous?.markdown, lamport, replicaId),
            ldRegister = ldRegister.stampAgainst(previous?.ldRegister, lamport, replicaId),
            prefixRegister =
                prefixRegister.stampAgainst(previous?.prefixRegister, lamport, replicaId),
        )

    override fun piece(other: MdldBlock): MdldBlock =
        MdldBlock(
            markdown = markdown.piece(other.markdown),
            ldRegister = ldRegister.piece(other.ldRegister),
            prefixRegister = prefixRegister.piece(other.prefixRegister),
        )

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    public companion object {
        public val DEFAULT: MdldBlock = MdldBlock()
    }
}

public typealias MdLdBlock = MdldBlock

/**
 * Stage 3 MD-LD inline span CRDT representing either a Stage 2 [Formatting] mark or a Stage 3
 * [Semantic] Linked Data annotation with [ExpandBehavior.None].
 */
@Serializable
public sealed interface MdldSpan : Quilted<MdldSpan>, MarkdownSpan<MdldSpan> {
    @Serializable
    public data class Formatting(
        override val mdSpan: MdSpan,
    ) : MdldSpan {
        public constructor(
            style: MdSpanStyle,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ) : this(MdSpan(style, lamport, replicaId))

        override val style: MdSpanStyle
            get() = mdSpan.style

        override val expandBehavior: ExpandBehavior
            get() = mdSpan.style.defaultExpandBehavior

        override val lamport: Long
            get() = mdSpan.lamport

        override fun withMdSpan(newMdSpan: MdSpan): Formatting = Formatting(newMdSpan)

        override fun stamp(previous: MdldSpan?, lamport: Long, replicaId: ReplicaId): MdldSpan =
            Formatting(mdSpan.stamp((previous as? Formatting)?.mdSpan, lamport, replicaId))

        override fun piece(other: MdldSpan): MdldSpan =
            when (other) {
                is Formatting -> Formatting(mdSpan.piece(other.mdSpan))
                is Semantic -> other
            }

        override fun causalDots(): Set<Dot> = emptySet()

        override fun causalFloor(): VersionVector = VersionVector()
    }

    @Serializable
    public data class Semantic(
        public val payloadRegister: LWWRegister<MDLDPayload>,
    ) : MdldSpan {
        public constructor(
            payload: MDLDPayload,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ) : this(LWWRegister(payload, lamport, replicaId))

        override val mdSpan: MdSpan?
            get() = null

        public val payload: MDLDPayload
            get() = payloadRegister.value

        override val expandBehavior: ExpandBehavior
            get() = ExpandBehavior.None

        override val lamport: Long
            get() = payloadRegister.lamport

        override fun withMdSpan(newMdSpan: MdSpan): MdldSpan = Formatting(newMdSpan)

        override fun stamp(previous: MdldSpan?, lamport: Long, replicaId: ReplicaId): MdldSpan =
            Semantic(
                payloadRegister.stampAgainst(
                    (previous as? Semantic)?.payloadRegister,
                    lamport,
                    replicaId,
                ),
            )

        override fun piece(other: MdldSpan): MdldSpan =
            when (other) {
                is Semantic -> {
                    if (
                        payloadRegister.lamport == other.payloadRegister.lamport &&
                            payloadRegister.replicaId == other.payloadRegister.replicaId
                    ) {
                        Semantic(
                            LWWRegister(
                                payload.piece(other.payload),
                                payloadRegister.lamport,
                                payloadRegister.replicaId,
                            ),
                        )
                    } else {
                        Semantic(payloadRegister.piece(other.payloadRegister))
                    }
                }
                is Formatting -> this
            }

        override fun causalDots(): Set<Dot> = emptySet()

        override fun causalFloor(): VersionVector = VersionVector()
    }
}

public typealias MdLdSpan = MdldSpan

public typealias MdldRichTextCrdt = RichTextCrdt<MdldBlock, MdldSpan>

public typealias MdldRichTextRope = RichTextRope<MdldBlock, MdldSpan>

public typealias MdldRichTextEditor = RichTextEditor<MdldBlock, MdldSpan>

public typealias MdldRichText = RichText<MdldBlock, MdldSpan>

public fun mdldRichText(
    replicaId: ReplicaId,
    initialState: MdldRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MdldRichText =
    RichText(
        replicaId = replicaId,
        initialState = initialState,
        defaultBlockAttributes = MdldBlock.DEFAULT,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

public fun mdldRichText(
    replicaId: String,
    initialState: MdldRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MdldRichText =
    mdldRichText(
        replicaId = ReplicaId(replicaId),
        initialState = initialState,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

// =========================================================================
// Coalesced Stage 3 MD-LD Mutation Helpers on MdldRichTextEditor
// =========================================================================

public fun MdldRichTextEditor.setSemanticSpan(
    range: IntRange,
    payload: MDLDPayload,
    spanId: SpanId = SpanId.random(),
): SpanId {
    return addSpan(
        range = range,
        attributes = MdldSpan.Semantic(payload),
        expand = ExpandBehavior.None,
        spanId = spanId,
    )
}

public fun MdldRichTextEditor.updateSemanticSpan(
    spanId: SpanId,
    payload: MDLDPayload,
): Boolean {
    val existing = spanById(spanId) ?: return false
    val currentSem = existing.payload as? MdldSpan.Semantic
    val nextLamp = (currentSem?.payloadRegister?.lamport ?: 0L) + 1L
    val repId = currentSem?.payloadRegister?.replicaId ?: ReplicaId("")
    return updateSpan(
        spanId = spanId,
        attributes = MdldSpan.Semantic(LWWRegister(payload, nextLamp, repId)),
    )
}

public fun MdldRichTextEditor.removeSemanticSpan(spanId: SpanId): Boolean = removeSpan(spanId)

public fun MdldRichTextEditor.setBlockLd(
    blockId: BlockId,
    payload: MDLDPayload?,
): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withLd(payload))
}

public fun MdldRichTextEditor.setBlockPrefix(
    blockId: BlockId,
    prefix: MdldPrefixDeclaration?,
): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withPrefix(prefix))
}
