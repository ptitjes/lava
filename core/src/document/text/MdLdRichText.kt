package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.time.Clock

public typealias MdLdRichTextCrdt = RichTextCrdt<MdLdBlock, MdLdSpan>

public typealias MdLdRichTextRope = RichTextRope<MdLdBlock, MdLdSpan>

public typealias MdLdRichTextEditor = RichTextEditor<MdLdBlock, MdLdSpan>

public typealias MdLdRichText = RichText<MdLdBlock, MdLdSpan>

public fun MdLdRichText(
    replicaId: ReplicaId,
    initialState: MdLdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): MdLdRichText =
    RichText(
        replicaId = replicaId,
        initialState = initialState,
        defaultBlockAttributes = MdLdBlock.DEFAULT,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

public fun MdLdRichText(
    replicaId: String,
    initialState: MdLdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): MdLdRichText =
    MdLdRichText(
        replicaId = ReplicaId(replicaId),
        initialState = initialState,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )
