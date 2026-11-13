package io.github.ptitjes.lava.core.document.text

import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import kotlin.time.Clock
import us.tractat.kuilt.crdt.ReplicaId

public typealias MdRichTextCrdt = RichTextCrdt<MdBlock, MdSpan>

public typealias MdRichTextRope = RichTextRope<MdBlock, MdSpan>

public typealias MdRichTextEditor = RichTextEditor<MdBlock, MdSpan>

public typealias MdRichText = RichText<MdBlock, MdSpan>

/** Create a new [MdRichText] document instance with [MdBlock.Companion.DEFAULT]. */
public fun MdRichText(
    replicaId: ReplicaId,
    initialState: MdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): MdRichText =
    RichText(
        replicaId = replicaId,
        initialState = initialState,
        defaultBlockAttributes = MdBlock.DEFAULT,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

public fun MdRichText(
    replicaId: String,
    initialState: MdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): MdRichText =
    MdRichText(
        replicaId = ReplicaId(replicaId),
        initialState = initialState,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )
