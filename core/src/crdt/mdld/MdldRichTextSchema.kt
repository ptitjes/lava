package io.github.ptitjes.lava.core.crdt.mdld

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.markdown.MdBlock
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.markdown.isRangeFullyCoveredBySpans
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
    public val markdown: MdBlock = MdBlock.DEFAULT,
    public val ldRegister: LWWRegister<MDLDPayload?> = LWWRegister(null),
    public val prefixRegister: LWWRegister<MdldPrefixDeclaration?> = LWWRegister(null),
) : Quilted<MdldBlock> {
    public val kind: BlockKind
        get() = markdown.kind

    public val wrappers: List<BlockWrapper>
        get() = markdown.wrappers

    public val ld: MDLDPayload?
        get() = ldRegister.value

    public val prefixDeclaration: MdldPrefixDeclaration?
        get() = prefixRegister.value

    public val lamport: Long
        get() = maxOf(markdown.lamport, ldRegister.lamport, prefixRegister.lamport)

    public fun withMarkdown(newMarkdown: MdBlock): MdldBlock = copy(markdown = newMarkdown)

    public fun withKind(
        newKind: BlockKind,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.kindRegister.replicaId,
    ): MdldBlock =
        copy(
            markdown = markdown.withKind(newKind, lamport, replicaId),
        )

    public fun withWrappers(
        newWrappers: List<BlockWrapper>,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.wrappersRegister.replicaId,
    ): MdldBlock =
        copy(
            markdown = markdown.withWrappers(newWrappers, lamport, replicaId),
        )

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

/**
 * Stage 3 MD-LD inline span CRDT representing either a Stage 2 [Formatting] mark or a Stage 3
 * [Semantic] Linked Data annotation with [ExpandBehavior.None].
 */
@Serializable
public sealed interface MdldSpan : Quilted<MdldSpan> {
    public val expandBehavior: ExpandBehavior
    public val defaultExpandBehavior: ExpandBehavior
        get() = expandBehavior

    @Serializable
    public data class Formatting(
        public val mdSpan: MdSpan,
    ) : MdldSpan {
        public constructor(
            style: MdSpanStyle,
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ) : this(MdSpan(style, lamport, replicaId))

        public val style: MdSpanStyle
            get() = mdSpan.style

        override val expandBehavior: ExpandBehavior
            get() = mdSpan.style.defaultExpandBehavior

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

        public val payload: MDLDPayload
            get() = payloadRegister.value

        override val expandBehavior: ExpandBehavior
            get() = ExpandBehavior.None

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

/**
 * Toggle Stage 2 [MdSpanStyle] formatting on a Stage 3 [MdldRichTextEditor] while leaving
 * [MdldSpan.Semantic] spans untouched.
 */
public fun MdldRichTextEditor.toggleMdldStyle(
    range: IntRange,
    style: MdSpanStyle,
) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val queryStart = (range.first - 1).coerceAtLeast(0)
    val queryEnd = rangeEndExclusive.coerceAtMost(length)
    val candidates =
        spansIn(queryStart..<queryEnd).filter { s ->
            val fmt = s.payload as? MdldSpan.Formatting
            fmt != null && fmt.style.isSameCategory(style)
        }

    val overlapping = candidates.filter { it.end > range.first && it.start < rangeEndExclusive }
    if (isRangeFullyCoveredBySpans(range, overlapping)) {
        for (s in overlapping) {
            removeSpan(s.spanId)
            if (s.start < range.first) {
                addSpan(s.start..<range.first, s.payload, s.expand)
            }
            if (s.end > rangeEndExclusive) {
                addSpan(rangeEndExclusive..<s.end, s.payload, s.expand)
            }
        }
    } else {
        val adjacentOrOverlapping = candidates.filter {
            it.end >= range.first && it.start <= rangeEndExclusive
        }
        var unionStart = range.first
        var unionEnd = rangeEndExclusive
        for (s in adjacentOrOverlapping) {
            if (s.start < unionStart) unionStart = s.start
            if (s.end > unionEnd) unionEnd = s.end
            removeSpan(s.spanId)
        }
        addSpan(
            range = unionStart..<unionEnd,
            attributes = MdldSpan.Formatting(MdSpan(style)),
            expand = style.defaultExpandBehavior,
        )
    }
}

public fun MdldRichTextEditor.setMdldLink(
    range: IntRange,
    url: String,
    title: String = "",
    spanId: SpanId = SpanId.random(),
): SpanId {
    val rangeEndExclusive = if (range.isEmpty()) range.first else range.last + 1
    val existingLinks =
        spansIn(range).filter {
            (it.payload as? MdldSpan.Formatting)?.style is MdSpanStyle.Link
        }
    for (s in existingLinks) {
        removeSpan(s.spanId)
        if (s.start < range.first) {
            addSpan(s.start..<range.first, s.payload, ExpandBehavior.None)
        }
        if (s.end > rangeEndExclusive) {
            addSpan(rangeEndExclusive..<s.end, s.payload, ExpandBehavior.None)
        }
    }
    return addSpan(
        range = range,
        attributes = MdldSpan.Formatting(MdSpan(MdSpanStyle.Link(url, title))),
        expand = ExpandBehavior.None,
        spanId = spanId,
    )
}

public fun MdldRichTextEditor.clearMdldFormatting(range: IntRange) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val overlapping = spansIn(range).filter { it.payload is MdldSpan.Formatting }
    for (s in overlapping) {
        removeSpan(s.spanId)
        if (s.start < range.first) {
            addSpan(s.start..<range.first, s.payload, s.expand)
        }
        if (s.end > rangeEndExclusive) {
            addSpan(rangeEndExclusive..<s.end, s.payload, s.expand)
        }
    }
}

public fun MdldRichTextEditor.rebindTrailingMdldWrappersAfter(
    blockIndex: Int,
    depth: Int,
    oldWrapperId: WrapperId,
    newWrapperId: WrapperId = WrapperId.random(),
) {
    val startIdx = blockIndex + 1
    val allBlocks = blocks
    if (startIdx >= allBlocks.size) return
    val pairs = allBlocks.map { it.id to it.attributes.markdown }
    val rebindings =
        WrapperProjection.rebindTrailingContiguousWrappers(
            blocks = pairs,
            startBlockIndex = startIdx,
            depth = depth,
            oldWrapperId = oldWrapperId,
            newWrapperId = newWrapperId,
        )
    for ((trailingId, updatedMdAttrs) in rebindings) {
        val existing = blockById(trailingId)?.attributes ?: continue
        updateBlock(trailingId, existing.withMarkdown(updatedMdAttrs))
    }
}

public fun MdldRichTextEditor.setMdldBlockKind(blockId: BlockId, kind: BlockKind): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withKind(kind))
}

public fun MdldRichTextEditor.toggleMdldHeading(blockId: BlockId, level: Int): Boolean {
    val block = blockById(blockId) ?: return false
    val currentKind = block.attributes.kind
    val targetKind =
        if (currentKind is BlockKind.Heading && currentKind.level == level) {
            BlockKind.Paragraph
        } else {
            BlockKind.Heading(level)
        }
    return updateBlock(blockId, block.attributes.withKind(targetKind))
}

public fun MdldRichTextEditor.toggleMdldQuoteWrapper(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return if (last is BlockWrapper.Blockquote) {
        val droppedId = last.id
        val droppedDepth = wrappers.lastIndex
        val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
        rebindTrailingMdldWrappersAfter(block.blockIndex, droppedDepth, droppedId)
        ok
    } else {
        val depth = wrappers.size
        val prevBlock = if (block.blockIndex > 0) blockByIndex(block.blockIndex - 1) else null
        val prevQuote =
            prevBlock?.attributes?.wrappers?.getOrNull(depth) as? BlockWrapper.Blockquote
        val quoteId = prevQuote?.id ?: WrapperId.random()
        updateBlock(
            blockId,
            block.attributes.withWrappers(wrappers + BlockWrapper.Blockquote(quoteId)),
        )
    }
}

public fun MdldRichTextEditor.wrapMdldInCallout(
    blockId: BlockId,
    kind: BlockCalloutKind,
    toggleIfSame: Boolean = false,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return when {
        last is BlockWrapper.Callout && last.kind == kind && toggleIfSame -> {
            val droppedId = last.id
            val droppedDepth = wrappers.lastIndex
            val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
            rebindTrailingMdldWrappersAfter(block.blockIndex, droppedDepth, droppedId)
            ok
        }
        last is BlockWrapper.Callout -> {
            val depth = wrappers.lastIndex
            val targetId = last.id
            val updatedWrapper = last.copy(kind = kind)
            val allBlocks = blocks
            for (b in allBlocks) {
                val w = b.attributes.wrappers.toMutableList()
                if (depth in w.indices && w[depth].id == targetId) {
                    w[depth] = updatedWrapper
                    updateBlock(b.id, b.attributes.withWrappers(w))
                }
            }
            true
        }
        else -> {
            val callout = BlockWrapper.Callout(id = WrapperId.random(), kind = kind)
            updateBlock(blockId, block.attributes.withWrappers(wrappers + callout))
        }
    }
}

public fun MdldRichTextEditor.toggleMdldListItem(
    blockId: BlockId,
    kind: BlockListKind,
    checked: Boolean? = if (kind == BlockListKind.Task) false else null,
    ordinal: Int? = null,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return when {
        last is BlockWrapper.ListItem && last.kind == kind -> {
            val droppedId = last.id
            val droppedDepth = wrappers.lastIndex
            val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
            rebindTrailingMdldWrappersAfter(block.blockIndex, droppedDepth, droppedId)
            ok
        }
        last is BlockWrapper.ListItem -> {
            val updatedItem =
                BlockWrapper.ListItem(
                    id = last.id,
                    kind = kind,
                    checked = if (kind == BlockListKind.Task) (checked ?: false) else null,
                    ordinal = if (kind == BlockListKind.Ordered) ordinal else null,
                )
            updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1) + updatedItem))
        }
        else -> {
            val listItem =
                BlockWrapper.ListItem(
                    id = WrapperId.random(),
                    kind = kind,
                    checked = if (kind == BlockListKind.Task) (checked ?: false) else null,
                    ordinal = if (kind == BlockListKind.Ordered) ordinal else null,
                )
            updateBlock(blockId, block.attributes.withWrappers(wrappers + listItem))
        }
    }
}

public fun MdldRichTextEditor.indentMdldBlock(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    if (block.blockIndex == 0) return false
    val wrappers = block.attributes.wrappers
    val currentList = wrappers.lastOrNull() as? BlockWrapper.ListItem ?: return false
    val depth = wrappers.lastIndex
    val prevBlock = blockByIndex(block.blockIndex - 1)
    val prevWrappers = prevBlock.attributes.wrappers
    if (depth >= prevWrappers.size) return false
    val parentWrapper = prevWrappers[depth] as? BlockWrapper.ListItem ?: return false

    val nestedWrapper =
        BlockWrapper.ListItem(
            id = WrapperId.random(),
            kind = currentList.kind,
            checked = currentList.checked,
            ordinal = null,
        )
    val newWrappers = wrappers.dropLast(1) + parentWrapper + nestedWrapper
    val oldId = currentList.id
    val ok = updateBlock(blockId, block.attributes.withWrappers(newWrappers))
    rebindTrailingMdldWrappersAfter(block.blockIndex, depth, oldId)
    return ok
}

public fun MdldRichTextEditor.outdentMdldBlock(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    if (wrappers.isEmpty()) return false
    val dropped = wrappers.last()
    val droppedDepth = wrappers.lastIndex
    val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
    rebindTrailingMdldWrappersAfter(block.blockIndex, droppedDepth, dropped.id)
    return ok
}

public fun MdldRichTextEditor.toggleMdldTaskChecked(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val taskDepth = wrappers.indexOfLast {
        it is BlockWrapper.ListItem && it.kind == BlockListKind.Task
    }
    if (taskDepth < 0) return false
    val taskWrapper = wrappers[taskDepth] as BlockWrapper.ListItem
    val newChecked = !(taskWrapper.checked ?: false)
    val updatedWrapper = taskWrapper.copy(checked = newChecked)
    for (b in blocks) {
        val w = b.attributes.wrappers.toMutableList()
        if (taskDepth in w.indices && w[taskDepth].id == taskWrapper.id) {
            w[taskDepth] = updatedWrapper
            updateBlock(b.id, b.attributes.withWrappers(w))
        }
    }
    return true
}
