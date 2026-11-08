package io.github.ptitjes.lava.core.crdt.markdown

import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.block.BlockAttributes
import io.github.ptitjes.lava.core.crdt.block.BlockCalloutKind
import io.github.ptitjes.lava.core.crdt.block.BlockKind
import io.github.ptitjes.lava.core.crdt.block.BlockListKind
import io.github.ptitjes.lava.core.crdt.block.BlockWrapper
import io.github.ptitjes.lava.core.crdt.block.WrapperId
import io.github.ptitjes.lava.core.crdt.block.WrapperProjection
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/** Stage 2 Markdown block attributes CRDT alias (`BlockAttributes`). */
public typealias MdBlock = BlockAttributes

/** Inline formatting style mark for Stage 2 Markdown documents. */
@Serializable
public sealed interface MdSpanStyle {
    @Serializable public data object Bold : MdSpanStyle

    @Serializable public data object Italic : MdSpanStyle

    @Serializable public data object Underline : MdSpanStyle

    @Serializable public data object Strikethrough : MdSpanStyle

    @Serializable public data object InlineCode : MdSpanStyle

    @Serializable
    public data class Link(
        public val url: String,
        public val title: String = "",
    ) : MdSpanStyle

    public val defaultExpandBehavior: ExpandBehavior
        get() =
            when (this) {
                Bold,
                Italic,
                Underline,
                Strikethrough -> ExpandBehavior.Both
                InlineCode,
                is Link -> ExpandBehavior.None
            }

    public fun isSameCategory(other: MdSpanStyle): Boolean = this::class == other::class
}

/** Single-style inline span CRDT wrapping [MdSpanStyle] in an [LWWRegister]. */
@Serializable
public data class MdSpan(
    public val styleRegister: LWWRegister<MdSpanStyle>,
) : Quilted<MdSpan> {
    public constructor(
        style: MdSpanStyle,
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ) : this(LWWRegister(style, lamport, replicaId))

    public val style: MdSpanStyle
        get() = styleRegister.value

    override fun piece(other: MdSpan): MdSpan = MdSpan(styleRegister.piece(other.styleRegister))

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()
}

public typealias MdRichTextCrdt = RichTextCrdt<MdBlock, MdSpan>

public typealias MdRichTextRope = RichTextRope<MdBlock, MdSpan>

public typealias MdRichTextEditor = RichTextEditor<MdBlock, MdSpan>

public typealias MdRichText = RichText<MdBlock, MdSpan>

/** Create a new [MdRichText] document instance with [BlockAttributes.DEFAULT]. */
public fun mdRichText(
    replicaId: ReplicaId,
    initialState: MdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MdRichText =
    RichText(
        replicaId = replicaId,
        initialState = initialState,
        defaultBlockAttributes = BlockAttributes.DEFAULT,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

public fun mdRichText(
    replicaId: String,
    initialState: MdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MdRichText =
    mdRichText(
        replicaId = ReplicaId(replicaId),
        initialState = initialState,
        initialLamportClock = initialLamportClock,
        clock = clock,
    )

// =========================================================================
// Coalesced Inline Span & Block Mutation Helpers on RichTextEditor
// =========================================================================

/**
 * Check whether every character offset in [range] is covered by at least one span in
 * [matchingSpans].
 */
public fun isRangeFullyCoveredBySpans(
    range: IntRange,
    matchingSpans: List<RichSpanRange<*>>,
): Boolean {
    if (range.isEmpty()) return false
    val sorted =
        matchingSpans
            .filter { it.end > range.first && it.start <= range.last }
            .sortedBy { it.start }
    if (sorted.isEmpty()) return false
    var coveredUntil = range.first
    for (span in sorted) {
        if (span.start > coveredUntil) return false
        if (span.end > coveredUntil) {
            coveredUntil = span.end
        }
        if (coveredUntil > range.last) return true
    }
    return coveredUntil > range.last
}

/**
 * Toggle [style] across [range] on [RichTextEditor]`<MdBlock, MdSpan>` inside a single transaction.
 *
 * - If [range] is completely covered by spans of the same category as [style], unformats [range]
 *   (splitting any spans that extend before `range.first` or after `range.last + 1`).
 * - Otherwise, merges all overlapping or adjacent spans of the same category with [range] into a
 *   single unified [SpanId] covering `[unionStart, unionEnd)`.
 */
public fun RichTextEditor<MdBlock, MdSpan>.toggleStyle(
    range: IntRange,
    style: MdSpanStyle,
) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    // Include adjacent spans by querying (range.first - 1)..rangeEndExclusive clamped to 0..length
    val queryStart = (range.first - 1).coerceAtLeast(0)
    val queryEnd = rangeEndExclusive.coerceAtMost(length)
    val candidates =
        spansIn(queryStart..<queryEnd).filter { it.payload.style.isSameCategory(style) }

    val overlapping = candidates.filter { it.end > range.first && it.start < rangeEndExclusive }
    if (isRangeFullyCoveredBySpans(range, overlapping)) {
        // Unformat: remove overlapping spans and re-insert leading/trailing remainders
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
        // Format: merge overlapping or immediately adjacent spans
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
            attributes = MdSpan(style),
            expand = style.defaultExpandBehavior,
        )
    }
}

/**
 * Apply a [MdSpanStyle.Link] over [range], replacing or trimming any existing link spans in
 * [range].
 */
public fun RichTextEditor<MdBlock, MdSpan>.setLink(
    range: IntRange,
    url: String,
    title: String = "",
    spanId: SpanId = SpanId.random(),
): SpanId {
    val rangeEndExclusive = if (range.isEmpty()) range.first else range.last + 1
    val existingLinks = spansIn(range).filter { it.payload.style is MdSpanStyle.Link }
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
        attributes = MdSpan(MdSpanStyle.Link(url, title)),
        expand = ExpandBehavior.None,
        spanId = spanId,
    )
}

/**
 * Update an existing [MdSpanStyle.Link] span's [url] and [title] in place without moving its
 * anchors.
 */
public fun RichTextEditor<MdBlock, MdSpan>.updateLink(
    spanId: SpanId,
    url: String,
    title: String = "",
): Boolean {
    val existing = spanById(spanId) ?: return false
    val nextLamp = existing.payload.styleRegister.lamport + 1L
    return updateSpan(
        spanId = spanId,
        attributes =
            MdSpan(
                style = MdSpanStyle.Link(url, title),
                lamport = nextLamp,
                replicaId = existing.payload.styleRegister.replicaId,
            ),
    )
}

/** Remove a link span by [spanId] while leaving the carrier text intact. */
public fun RichTextEditor<MdBlock, MdSpan>.removeLink(spanId: SpanId): Boolean = removeSpan(spanId)

/**
 * Remove all [MdSpanStyle.Link] spans overlapping [range], trimming partial overlaps outside
 * [range].
 */
public fun RichTextEditor<MdBlock, MdSpan>.removeLink(range: IntRange) {
    if (range.isEmpty()) {
        val linksAtCaret = spansAt(range.first).filter { it.payload.style is MdSpanStyle.Link }
        for (s in linksAtCaret) {
            removeSpan(s.spanId)
        }
        return
    }
    val rangeEndExclusive = range.last + 1
    val links = spansIn(range).filter { it.payload.style is MdSpanStyle.Link }
    for (s in links) {
        removeSpan(s.spanId)
        if (s.start < range.first) {
            addSpan(s.start..<range.first, s.payload, ExpandBehavior.None)
        }
        if (s.end > rangeEndExclusive) {
            addSpan(rangeEndExclusive..<s.end, s.payload, ExpandBehavior.None)
        }
    }
}

/**
 * Clear all inline formatting [MdSpan]s overlapping [range], preserving any leading/trailing
 * segments outside [range].
 */
public fun RichTextEditor<MdBlock, MdSpan>.clearFormatting(range: IntRange) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val overlapping = spansIn(range)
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

/**
 * Return all visible blocks overlapping [range] (or the single block at `range.first` when empty).
 */
public fun <B> RichTextRope<B, *>.blocksInRange(range: IntRange): List<RichBlockRange<B>> {
    if (range.isEmpty()) {
        return listOf(blockAt(range.first.coerceIn(0, length)))
    }
    val startBlock = blockAt(range.first.coerceIn(0, length))
    val endBlock = blockAt(range.last.coerceIn(0, length))
    return (startBlock.blockIndex..endBlock.blockIndex).map { blockByIndex(it) }
}

/**
 * Rebind any contiguous trailing blocks starting at `blockIndex + 1` that shared [oldWrapperId] at
 * [depth] to a freshly minted [WrapperId].
 */
public fun RichTextEditor<MdBlock, *>.rebindTrailingContiguousWrappersAfter(
    blockIndex: Int,
    depth: Int,
    oldWrapperId: WrapperId,
    newWrapperId: WrapperId = WrapperId.random(),
) {
    val startIdx = blockIndex + 1
    val allBlocks = blocks
    if (startIdx >= allBlocks.size) return
    val pairs = allBlocks.map { it.id to it.attributes }
    val rebindings =
        WrapperProjection.rebindTrailingContiguousWrappers(
            blocks = pairs,
            startBlockIndex = startIdx,
            depth = depth,
            oldWrapperId = oldWrapperId,
            newWrapperId = newWrapperId,
        )
    for ((trailingId, updatedAttrs) in rebindings) {
        updateBlock(trailingId, updatedAttrs)
    }
}

/** Set the leaf [BlockKind] of [blockId] to [kind], preserving its wrapper stack. */
public fun RichTextEditor<MdBlock, *>.setBlockKind(blockId: BlockId, kind: BlockKind): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withKind(kind))
}

/** Set the leaf [BlockKind] of all blocks overlapping [range] to [kind]. */
public fun RichTextEditor<MdBlock, *>.setBlockKind(range: IntRange, kind: BlockKind) {
    for (block in blocksInRange(range)) {
        updateBlock(block.id, block.attributes.withKind(kind))
    }
}

/**
 * Toggle [BlockKind.Heading]`(level)` on [blockId] (reverts to [BlockKind.Paragraph] if already at
 * [level]).
 */
public fun RichTextEditor<MdBlock, *>.toggleHeading(blockId: BlockId, level: Int): Boolean {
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

/** Toggle [BlockWrapper.Blockquote] on [blockId]. */
public fun RichTextEditor<MdBlock, *>.toggleQuoteWrapper(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return if (last is BlockWrapper.Blockquote) {
        val droppedId = last.id
        val droppedDepth = wrappers.lastIndex
        val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
        rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, droppedId)
        ok
    } else {
        // Inherit adjacent preceding block's Blockquote WrapperId at the same depth if present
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

/**
 * Wrap or update [blockId] with an innermost [BlockWrapper.Callout] of [kind] (or unwrap if already
 * wrapped in [kind]).
 */
public fun RichTextEditor<MdBlock, *>.wrapInCallout(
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
            rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, droppedId)
            ok
        }
        last is BlockWrapper.Callout -> {
            // Update the callout flavor across all contiguous blocks sharing last.id at
            // wrappers.lastIndex
            val depth = wrappers.lastIndex
            val targetId = last.id
            val updatedWrapper = last.copy(kind = kind)
            updateContiguousWrapperGroup(block.blockIndex, depth, targetId, updatedWrapper)
            true
        }
        else -> {
            val callout = BlockWrapper.Callout(id = WrapperId.random(), kind = kind)
            updateBlock(blockId, block.attributes.withWrappers(wrappers + callout))
        }
    }
}

/** Toggle a [BlockWrapper.ListItem] of [kind] on [blockId]. */
public fun RichTextEditor<MdBlock, *>.toggleListItem(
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
            rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, droppedId)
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
            val newWrappers = wrappers.dropLast(1) + updatedItem
            updateBlock(blockId, block.attributes.withWrappers(newWrappers))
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

/** Indent [blockId] one level deeper into the preceding visible block's `ListItem` container. */
public fun RichTextEditor<MdBlock, *>.indentBlock(blockId: BlockId): Boolean {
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
    rebindTrailingContiguousWrappersAfter(block.blockIndex, depth, oldId)
    return ok
}

/**
 * Outdent [blockId] by removing its innermost wrapper and rebinding any trailing contiguous
 * continuation blocks that shared the removed wrapper's [WrapperId].
 */
public fun RichTextEditor<MdBlock, *>.outdentBlock(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    if (wrappers.isEmpty()) return false
    val dropped = wrappers.last()
    val droppedDepth = wrappers.lastIndex
    val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
    rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, dropped.id)
    return ok
}

/**
 * Toggle the `checked` state of a task list item (`BlockListKind.Task`) on [blockId] (updating all
 * contiguous blocks sharing the same task `WrapperId`).
 */
public fun RichTextEditor<MdBlock, *>.toggleTaskChecked(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val taskDepth = wrappers.indexOfLast {
        it is BlockWrapper.ListItem && it.kind == BlockListKind.Task
    }
    if (taskDepth < 0) return false
    val taskWrapper = wrappers[taskDepth] as BlockWrapper.ListItem
    val newChecked = !(taskWrapper.checked ?: false)
    val updatedWrapper = taskWrapper.copy(checked = newChecked)
    updateContiguousWrapperGroup(block.blockIndex, taskDepth, taskWrapper.id, updatedWrapper)
    return true
}

private fun RichTextEditor<MdBlock, *>.updateContiguousWrapperGroup(
    blockIndex: Int,
    depth: Int,
    targetId: WrapperId,
    updatedWrapper: BlockWrapper,
) {
    val allBlocks = blocks
    var firstIdx = blockIndex
    while (firstIdx > 0) {
        val prevWrappers = allBlocks[firstIdx - 1].attributes.wrappers
        if (depth < prevWrappers.size && prevWrappers[depth].id == targetId) {
            firstIdx--
        } else {
            break
        }
    }
    var lastIdx = blockIndex
    while (lastIdx + 1 < allBlocks.size) {
        val nextWrappers = allBlocks[lastIdx + 1].attributes.wrappers
        if (depth < nextWrappers.size && nextWrappers[depth].id == targetId) {
            lastIdx++
        } else {
            break
        }
    }
    for (i in firstIdx..lastIdx) {
        val b = allBlocks[i]
        val w = b.attributes.wrappers.toMutableList()
        if (depth in w.indices && w[depth].id == targetId) {
            w[depth] = updatedWrapper
            updateBlock(b.id, b.attributes.withWrappers(w))
        }
    }
}
