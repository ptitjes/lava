package io.github.ptitjes.lava.core.document.text.md

import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.MarkdownSpan
import io.github.ptitjes.lava.core.document.util.crdt.LWWRegister
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Single-style inline span CRDT wrapping [io.github.ptitjes.lava.core.document.text.md.MdSpanStyle]
 * in an [LWWRegister].
 */
@Serializable
public data class MdSpan(
    public val styleRegister: LWWRegister<MdSpanStyle>,
) : Quilted<MdSpan>, MarkdownSpan<MdSpan> {
    public constructor(
        style: MdSpanStyle,
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ) : this(LWWRegister(style, lamport, replicaId))

    override val mdSpan: MdSpan
        get() = this

    override val style: MdSpanStyle
        get() = styleRegister.value

    override val expandBehavior: ExpandBehavior
        get() = style.defaultExpandBehavior

    override val lamport: Long
        get() = styleRegister.lamport

    override fun withMdSpan(newMdSpan: MdSpan): MdSpan = newMdSpan

    override fun stamp(previous: MdSpan?, lamport: Long, replicaId: ReplicaId): MdSpan =
        MdSpan(styleRegister.stampAgainst(previous?.styleRegister, lamport, replicaId))

    override fun piece(other: MdSpan): MdSpan = MdSpan(styleRegister.piece(other.styleRegister))

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    override fun collectAuthorLamports(into: MutableMap<ReplicaId, Long>) {
        styleRegister.recordAuthorLamport(into)
    }

    override fun digest(): Long = styleRegister.digest()

    override fun sliceSince(attributeLamports: Map<ReplicaId, Long>): MdSpan? =
        if (styleRegister.isNewerThan(attributeLamports)) this else null
}
