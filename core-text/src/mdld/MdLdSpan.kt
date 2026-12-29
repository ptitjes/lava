package io.github.ptitjes.lava.core.text.mdld

import io.github.ptitjes.lava.core.foundation.util.splitMix64
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.MarkdownSpan
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Stage 3 MD-LD inline span CRDT representing either a Stage 2 [Formatting] mark or a Stage 3
 * [Semantic] Linked Data annotation with [ExpandBehavior.None].
 */
@Serializable
public sealed interface MdLdSpan : Quilted<MdLdSpan>, MarkdownSpan<MdLdSpan> {
    @Serializable
    public data class Formatting(
        override val mdSpan: MdSpan,
    ) : MdLdSpan {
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

        override fun stamp(previous: MdLdSpan?, lamport: Long, replicaId: ReplicaId): MdLdSpan =
            Formatting(mdSpan.stamp((previous as? Formatting)?.mdSpan, lamport, replicaId))

        override fun piece(other: MdLdSpan): MdLdSpan =
            when (other) {
                is Formatting -> Formatting(mdSpan.piece(other.mdSpan))
                is Semantic -> other
            }

        override fun causalDots(): Set<Dot> = emptySet()

        override fun causalFloor(): VersionVector = VersionVector()

        override fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {
            mdSpan.collectAuthorLamports(into)
        }

        override fun digest(): Long = splitMix64(mdSpan.digest() xor 0x1111111111111111L)

        override fun sliceSince(attributeLamports: Map<ReplicaId, Long>): MdLdSpan? =
            mdSpan.sliceSince(attributeLamports)?.let { Formatting(it) }
    }

    @Serializable
    public data class Semantic(
        public val payloadRegister: LWWRegister<MdLdPayload>,
    ) : MdLdSpan {
        public constructor(
            payload: MdLdPayload,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ) : this(LWWRegister(payload, lamport, replicaId))

        override val mdSpan: MdSpan?
            get() = null

        public val payload: MdLdPayload
            get() = payloadRegister.value

        override val expandBehavior: ExpandBehavior
            get() = ExpandBehavior.None

        override val lamport: Long
            get() = payloadRegister.lamport

        override fun withMdSpan(newMdSpan: MdSpan): MdLdSpan = Formatting(newMdSpan)

        override fun stamp(previous: MdLdSpan?, lamport: Long, replicaId: ReplicaId): MdLdSpan =
            Semantic(
                payloadRegister.stampAgainst(
                    (previous as? Semantic)?.payloadRegister,
                    lamport,
                    replicaId,
                ),
            )

        override fun piece(other: MdLdSpan): MdLdSpan =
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

        override fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {
            payloadRegister.recordAuthorLamport(into)
        }

        override fun digest(): Long = splitMix64(payloadRegister.digest() xor 0x2222222222222222L)

        override fun sliceSince(attributeLamports: Map<ReplicaId, Long>): MdLdSpan? =
            if (payloadRegister.isNewerThan(attributeLamports)) this else null
    }
}
