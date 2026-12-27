package io.github.ptitjes.lava.core.text.md

import io.github.ptitjes.lava.core.text.RichTextEditor
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.BlockRange
import io.github.ptitjes.lava.core.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.text.base.MarkdownBlock
import io.github.ptitjes.lava.core.text.base.MarkdownSpan
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.base.SpanRange

// =========================================================================
// Coalesced Inline Span & Block Mutation Helpers on RichTextEditor<B, S>
// =========================================================================

/**
 * Check whether every character offset in [range] is covered by at least one span in
 * [matchingSpans].
 */
private fun isRangeFullyCoveredBySpans(
    range: IntRange,
    matchingSpans: List<SpanRange<*>>,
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
 * Toggle [style] across [range] on [RichTextEditor]`<B, S>` inside a single transaction while
 * leaving any non-formatting spans untouched.
 *
 * - If [range] is completely covered by spans of the same category as [style], unformats [range]
 *   (splitting any spans that extend before `range.first` or after `range.last + 1`).
 * - Otherwise, merges all overlapping or adjacent spans of the same category with [range] into a
 *   single unified [SpanId] covering `[unionStart, unionEnd)`.
 */
@Suppress("UNCHECKED_CAST")
public fun <B : MarkdownBlock<B>, S : MarkdownSpan<S>> RichTextEditor<B, S>.toggleStyle(
    range: IntRange,
    style: MdSpanStyle,
) {
    if (range.isEmpty()) return
    if (style is MdSpanStyle.Highlight) {
        toggleHighlight(range, style.color)
        return
    }
    val rangeEndExclusive = range.last + 1
    // Include adjacent spans by querying (range.first - 1)..rangeEndExclusive clamped to 0..length
    val queryStart = (range.first - 1).coerceAtLeast(0)
    val queryEnd = rangeEndExclusive.coerceAtMost(length)
    val candidates =
        spansIn(queryStart..<queryEnd).filter { s ->
            val spanStyle = s.payload.style
            spanStyle != null && spanStyle.isSameCategory(style)
        }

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
        val spanAttr = blockByIndex(0).attributes.formattingSpan(MdSpan(style)) as S
        addSpan(
            range = unionStart..<unionEnd,
            attributes = spanAttr,
            expand = style.defaultExpandBehavior,
        )
    }
}

private fun <B : MarkdownBlock<B>, S : MarkdownSpan<S>> RichTextEditor<B, S>.toggleHighlight(
    range: IntRange,
    color: MdHighlightColor,
) {
    val style = MdSpanStyle.Highlight(color)
    val overlapping = spansIn(range).filter { it.payload.style is MdSpanStyle.Highlight }
    val shouldUnformat =
        overlapping.all { it.payload.style == style } &&
            isRangeFullyCoveredBySpans(range, overlapping)
    if (shouldUnformat) {
        removeHighlight(range)
    } else {
        setHighlight(range, color)
    }
}

/**
 * Apply [MdSpanStyle.Highlight] with [color] over [range], replacing/trimming any existing
 * highlight spans overlapping [range] and coalescing adjacent spans of the same [color].
 */
@Suppress("UNCHECKED_CAST")
public fun <B : MarkdownBlock<B>, S : MarkdownSpan<S>> RichTextEditor<B, S>.setHighlight(
    range: IntRange,
    color: MdHighlightColor,
) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val queryStart = (range.first - 1).coerceAtLeast(0)
    val queryEnd = rangeEndExclusive.coerceAtMost(length)
    val candidates =
        spansIn(queryStart..<queryEnd).filter { it.payload.style is MdSpanStyle.Highlight }

    var unionStart = range.first
    var unionEnd = rangeEndExclusive
    for (s in candidates) {
        val existingColor = (s.payload.style as MdSpanStyle.Highlight).color
        val overlaps = s.end > range.first && s.start < rangeEndExclusive
        val adjacentSameColor =
            existingColor == color && s.end >= range.first && s.start <= rangeEndExclusive
        if (!overlaps && !adjacentSameColor) continue

        removeSpan(s.spanId)
        if (existingColor == color) {
            if (s.start < unionStart) unionStart = s.start
            if (s.end > unionEnd) unionEnd = s.end
        } else {
            if (s.start < range.first) {
                addSpan(s.start..<range.first, s.payload, s.expand)
            }
            if (s.end > rangeEndExclusive) {
                addSpan(rangeEndExclusive..<s.end, s.payload, s.expand)
            }
        }
    }
    val style = MdSpanStyle.Highlight(color)
    val spanAttr = blockByIndex(0).attributes.formattingSpan(MdSpan(style)) as S
    addSpan(
        range = unionStart..<unionEnd,
        attributes = spanAttr,
        expand = style.defaultExpandBehavior,
    )
}

/**
 * Remove all [MdSpanStyle.Highlight] spans overlapping [range], trimming partial overlaps outside
 * [range].
 */
public fun <B, S : MarkdownSpan<S>> RichTextEditor<B, S>.removeHighlight(range: IntRange) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val highlights = spansIn(range).filter { it.payload.style is MdSpanStyle.Highlight }
    for (s in highlights) {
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
 * Apply a [MdSpanStyle.Link] over [range], replacing or trimming any existing link spans in
 * [range].
 */
@Suppress("UNCHECKED_CAST")
public fun <B : MarkdownBlock<B>, S : MarkdownSpan<S>> RichTextEditor<B, S>.setLink(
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
    val spanAttr =
        blockByIndex(0).attributes.formattingSpan(MdSpan(MdSpanStyle.Link(url, title))) as S
    return addSpan(
        range = range,
        attributes = spanAttr,
        expand = ExpandBehavior.None,
        spanId = spanId,
    )
}

/**
 * Update an existing [MdSpanStyle.Link] span's [url] and [title] in place without moving its
 * anchors.
 */
public fun <B, S : MarkdownSpan<S>> RichTextEditor<B, S>.updateLink(
    spanId: SpanId,
    url: String,
    title: String = "",
): Boolean {
    val existing = spanById(spanId) ?: return false
    val existingMd = existing.payload.mdSpan ?: return false
    val nextLamp = existingMd.lamport + 1L
    return updateSpan(
        spanId = spanId,
        attributes =
            existing.payload.withMdSpan(
                MdSpan(
                    style = MdSpanStyle.Link(url, title),
                    lamport = nextLamp,
                    replicaId = existingMd.styleRegister.replicaId,
                ),
            ),
    )
}

/** Remove a link span by [spanId] while leaving the carrier text intact. */
public fun <B, S : MarkdownSpan<S>> RichTextEditor<B, S>.removeLink(spanId: SpanId): Boolean =
    removeSpan(spanId)

/**
 * Remove all [MdSpanStyle.Link] spans overlapping [range], trimming partial overlaps outside
 * [range].
 */
public fun <B, S : MarkdownSpan<S>> RichTextEditor<B, S>.removeLink(range: IntRange) {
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
 * Clear all inline formatting spans overlapping [range] (leaving any non-formatting semantic spans
 * intact) and preserving any leading/trailing segments outside [range].
 */
public fun <B, S : MarkdownSpan<S>> RichTextEditor<B, S>.clearFormatting(range: IntRange) {
    if (range.isEmpty()) return
    val rangeEndExclusive = range.last + 1
    val overlapping = spansIn(range).filter { it.payload.mdSpan != null }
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
 * Rebind any contiguous trailing blocks starting at `blockIndex + 1` that shared [oldWrapperId] at
 * [depth] to a freshly minted [WrapperId].
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.rebindTrailingContiguousWrappersAfter(
    blockIndex: Int,
    depth: Int,
    oldWrapperId: WrapperId,
    newWrapperId: WrapperId = WrapperId.random(),
) {
    val startIdx = blockIndex + 1
    val totalBlocks = blockCount
    if (startIdx >= totalBlocks || oldWrapperId == newWrapperId) return
    for (i in startIdx until totalBlocks) {
        val block = blockByIndex(i)
        val wrappers = block.attributes.wrappers
        if (depth >= wrappers.size || wrappers[depth].id != oldWrapperId) {
            break
        }
        val updatedAttrs = block.attributes.withWrapperIdAt(depth, newWrapperId)
        updateBlock(block.id, updatedAttrs)
    }
}

/** Set the leaf [MdBlockKind] of [blockId] to [kind], preserving its wrapper stack. */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.setBlockKind(
    blockId: BlockId,
    kind: MdBlockKind,
): Boolean {
    val block = blockById(blockId) ?: return false
    return updateBlock(blockId, block.attributes.withKind(kind))
}

/** Set the leaf [MdBlockKind] of all blocks overlapping [range] to [kind]. */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.setBlockKind(
    range: IntRange,
    kind: MdBlockKind,
) {
    for (block in blocksInRange(range)) {
        updateBlock(block.id, block.attributes.withKind(kind))
    }
}

/**
 * Toggle [MdBlockKind.Heading]`(level)` on [blockId] (reverts to [MdBlockKind.Paragraph] if already
 * at [level]).
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.toggleHeading(
    blockId: BlockId,
    level: Int,
): Boolean {
    val block = blockById(blockId) ?: return false
    val currentKind = block.attributes.kind
    val targetKind =
        if (currentKind is MdBlockKind.Heading && currentKind.level == level) {
            MdBlockKind.Paragraph
        } else {
            MdBlockKind.Heading(level)
        }
    return updateBlock(blockId, block.attributes.withKind(targetKind))
}

/** Toggle [MdBlockWrapper.Blockquote] on [blockId]. */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.toggleQuoteWrapper(
    blockId: BlockId,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return if (last is MdBlockWrapper.Blockquote) {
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
            prevBlock?.attributes?.wrappers?.getOrNull(depth) as? MdBlockWrapper.Blockquote
        val quoteId = prevQuote?.id ?: WrapperId.random()
        updateBlock(
            blockId,
            block.attributes.withWrappers(wrappers + MdBlockWrapper.Blockquote(quoteId)),
        )
    }
}

/**
 * Wrap or update [blockId] with an innermost [MdBlockWrapper.Callout] of [kind] (or unwrap if
 * already wrapped in [kind]).
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.wrapInCallout(
    blockId: BlockId,
    kind: MdCalloutKind,
    toggleIfSame: Boolean = false,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return when {
        last is MdBlockWrapper.Callout && last.kind == kind && toggleIfSame -> {
            val droppedId = last.id
            val droppedDepth = wrappers.lastIndex
            val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
            rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, droppedId)
            ok
        }
        last is MdBlockWrapper.Callout -> {
            // Update the callout flavor across all contiguous blocks sharing last.id at
            // wrappers.lastIndex
            val depth = wrappers.lastIndex
            val targetId = last.id
            val updatedWrapper = last.copy(kind = kind)
            updateContiguousWrapperGroup(block.blockIndex, depth, targetId, updatedWrapper)
            true
        }
        else -> {
            val callout = MdBlockWrapper.Callout(id = WrapperId.random(), kind = kind)
            updateBlock(blockId, block.attributes.withWrappers(wrappers + callout))
        }
    }
}

/** Toggle a [MdBlockWrapper.ListItem] of [kind] on [blockId]. */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.toggleListItem(
    blockId: BlockId,
    kind: MdListKind,
    checked: Boolean? = if (kind == MdListKind.Task) false else null,
    ordinal: Int? = null,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val last = wrappers.lastOrNull()
    return when {
        last is MdBlockWrapper.ListItem && last.kind == kind -> {
            val droppedId = last.id
            val droppedDepth = wrappers.lastIndex
            val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
            rebindTrailingContiguousWrappersAfter(block.blockIndex, droppedDepth, droppedId)
            ok
        }
        last is MdBlockWrapper.ListItem -> {
            val updatedItem =
                MdBlockWrapper.ListItem(
                    id = last.id,
                    kind = kind,
                    checked = if (kind == MdListKind.Task) (checked ?: false) else null,
                    ordinal = if (kind == MdListKind.Ordered) ordinal else null,
                )
            val newWrappers = wrappers.dropLast(1) + updatedItem
            updateBlock(blockId, block.attributes.withWrappers(newWrappers))
        }
        else -> {
            val listItem =
                MdBlockWrapper.ListItem(
                    id = WrapperId.random(),
                    kind = kind,
                    checked = if (kind == MdListKind.Task) (checked ?: false) else null,
                    ordinal = if (kind == MdListKind.Ordered) ordinal else null,
                )
            updateBlock(blockId, block.attributes.withWrappers(wrappers + listItem))
        }
    }
}

/** Indent [blockId] one level deeper into the preceding visible block's `ListItem` container. */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.indentBlock(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    if (block.blockIndex == 0) return false
    val wrappers = block.attributes.wrappers
    val currentList = wrappers.lastOrNull() as? MdBlockWrapper.ListItem ?: return false
    val depth = wrappers.lastIndex
    val prevBlock = blockByIndex(block.blockIndex - 1)
    val prevWrappers = prevBlock.attributes.wrappers
    if (depth >= prevWrappers.size) return false
    val parentWrapper = prevWrappers[depth] as? MdBlockWrapper.ListItem ?: return false

    val nestedWrapper =
        MdBlockWrapper.ListItem(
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
 * Outdent [blockId] by one structural level:
 * - When [blockId] opens a nested [MdBlockWrapper.ListItem] directly inside a parent
 *   [MdBlockWrapper.ListItem], promotes it up one list level (preserving its own list kind and
 *   checked state), moves any contiguous continuation/descendant blocks of that item out one level,
 *   and reparents any trailing contiguous siblings under the promoted item.
 * - Otherwise, removes its innermost wrapper and rebinds (or promotes, for directly nested list
 *   children) any trailing contiguous blocks that shared the removed wrapper's [WrapperId].
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.outdentBlock(blockId: BlockId): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    if (wrappers.isEmpty()) return false
    val depth = wrappers.lastIndex
    val last = wrappers[depth]
    val prevWrappers =
        if (block.blockIndex > 0) blockByIndex(block.blockIndex - 1).attributes.wrappers else null

    if (opensNestedListItem(prevWrappers, wrappers)) {
        return outdentNestedListItem(
            block = block,
            prevWrappers = prevWrappers,
            wrappers = wrappers,
            last = last as MdBlockWrapper.ListItem,
        )
    }

    val ok = updateBlock(blockId, block.attributes.withWrappers(wrappers.dropLast(1)))
    if (
        last is MdBlockWrapper.ListItem &&
            hasDirectlyNestedTrailingListChild(block.blockIndex, depth, last.id)
    ) {
        promoteTrailingNestedChildrenAfterListUnwrap(
            startIdx = block.blockIndex + 1,
            droppedDepth = depth,
            droppedId = last.id,
        )
    } else {
        rebindTrailingContiguousWrappersAfter(block.blockIndex, depth, last.id)
    }
    return ok
}

private fun opensNestedListItem(
    prevWrappers: List<MdBlockWrapper>?,
    wrappers: List<MdBlockWrapper>,
): Boolean {
    val depth = wrappers.lastIndex
    return depth >= 1 &&
        wrappers[depth] is MdBlockWrapper.ListItem &&
        wrappers[depth - 1] is MdBlockWrapper.ListItem &&
        WrapperProjection.opensNewContainerAtDepth(prevWrappers, wrappers, depth)
}

private fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.outdentNestedListItem(
    block: BlockRange<B>,
    prevWrappers: List<MdBlockWrapper>?,
    wrappers: List<MdBlockWrapper>,
    last: MdBlockWrapper.ListItem,
): Boolean {
    val depth = wrappers.lastIndex
    val parentDepth = depth - 1
    val parent = wrappers[parentDepth]
    val promotedId =
        if (prevWrappers?.getOrNull(parentDepth)?.id == last.id) {
            WrapperId.random()
        } else {
            last.id
        }
    val promoted = last.copy(id = promotedId, ordinal = null)
    val newWrappers = wrappers.subList(0, parentDepth) + promoted
    val ok = updateBlock(block.id, block.attributes.withWrappers(newWrappers))
    reparentTrailingBlocksAfterNestedListOutdent(
        blockIndex = block.blockIndex,
        parentDepth = parentDepth,
        parentId = parent.id,
        childDepth = depth,
        childId = last.id,
        promoted = promoted,
    )
    return ok
}

private fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.hasDirectlyNestedTrailingListChild(
    blockIndex: Int,
    droppedDepth: Int,
    droppedId: WrapperId,
): Boolean {
    val startIdx = blockIndex + 1
    if (startIdx >= blockCount) return false
    val firstNextWrappers = blockByIndex(startIdx).attributes.wrappers
    return droppedDepth < firstNextWrappers.size &&
        firstNextWrappers[droppedDepth].id == droppedId &&
        firstNextWrappers.size > droppedDepth + 1 &&
        firstNextWrappers[droppedDepth + 1] is MdBlockWrapper.ListItem
}

private fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>
    .reparentTrailingBlocksAfterNestedListOutdent(
    blockIndex: Int,
    parentDepth: Int,
    parentId: WrapperId,
    childDepth: Int,
    childId: WrapperId,
    promoted: MdBlockWrapper.ListItem,
) {
    val startIdx = blockIndex + 1
    val totalBlocks = blockCount
    if (startIdx >= totalBlocks) return
    var inChildSubtree = true
    for (i in startIdx until totalBlocks) {
        val trailing = blockByIndex(i)
        val w = trailing.attributes.wrappers
        if (parentDepth >= w.size || w[parentDepth].id != parentId) {
            break
        }
        val updatedWrappers =
            if (inChildSubtree && childDepth < w.size && w[childDepth].id == childId) {
                w.subList(0, parentDepth) + promoted + w.subList(childDepth + 1, w.size)
            } else {
                inChildSubtree = false
                w.subList(0, parentDepth) + promoted + w.subList(parentDepth + 1, w.size)
            }
        updateBlock(trailing.id, trailing.attributes.withWrappers(updatedWrappers))
    }
}

private fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>
    .promoteTrailingNestedChildrenAfterListUnwrap(
    startIdx: Int,
    droppedDepth: Int,
    droppedId: WrapperId,
) {
    val totalBlocks = blockCount
    for (i in startIdx until totalBlocks) {
        val trailing = blockByIndex(i)
        val w = trailing.attributes.wrappers
        if (droppedDepth >= w.size || w[droppedDepth].id != droppedId) {
            break
        }
        val updatedWrappers = w.subList(0, droppedDepth) + w.subList(droppedDepth + 1, w.size)
        updateBlock(trailing.id, trailing.attributes.withWrappers(updatedWrappers))
    }
}

/**
 * Toggle the `checked` state of a task list item (`MdListKind.Task`) on [blockId] (updating all
 * contiguous blocks sharing the same task `WrapperId`).
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.toggleTaskChecked(
    blockId: BlockId,
): Boolean {
    val block = blockById(blockId) ?: return false
    val wrappers = block.attributes.wrappers
    val taskDepth = wrappers.indexOfLast {
        it is MdBlockWrapper.ListItem && it.kind == MdListKind.Task
    }
    if (taskDepth < 0) return false
    val taskWrapper = wrappers[taskDepth] as MdBlockWrapper.ListItem
    val newChecked = !(taskWrapper.checked ?: false)
    val updatedWrapper = taskWrapper.copy(checked = newChecked)
    updateContiguousWrapperGroup(block.blockIndex, taskDepth, taskWrapper.id, updatedWrapper)
    return true
}

private fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.updateContiguousWrapperGroup(
    blockIndex: Int,
    depth: Int,
    targetId: WrapperId,
    updatedWrapper: MdBlockWrapper,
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
