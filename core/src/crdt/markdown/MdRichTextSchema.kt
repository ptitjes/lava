package io.github.ptitjes.lava.core.crdt.markdown

import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.BlockRange
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichSpanRange
import io.github.ptitjes.lava.core.crdt.RichText
import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import io.github.ptitjes.lava.core.crdt.RichTextEditor
import io.github.ptitjes.lava.core.crdt.RichTextRope
import io.github.ptitjes.lava.core.crdt.StampedAttribute
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.crdt.span.SpanId
import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Contiguous equivalence-class identifier carried by each [MdBlockWrapper] entry (`Blockquote`,
 * `Callout`, `ListItem`) in a block's ancestor wrapper stack.
 *
 * Contiguous visible blocks sharing the same [WrapperId] at depth `d` belong to the same container
 * instance without foreign-key pointer dependencies.
 */
@Serializable
@JvmInline
public value class WrapperId(public val value: String) : Comparable<WrapperId> {
    override fun compareTo(other: WrapperId): Int = value.compareTo(other.value)

    override fun toString(): String = value

    public companion object {
        public fun fromFugueId(id: FugueId): WrapperId =
            WrapperId("wrap-${id.replicaId.value}-${id.seq}")

        public fun mint(replicaId: ReplicaId, seq: Long): WrapperId =
            WrapperId("wrap-${replicaId.value}-$seq")

        public fun random(): WrapperId =
            WrapperId("wrap-${Random.nextLong().toULong().toString(16)}")
    }
}

/** List item flavor for [MdBlockWrapper.ListItem]. */
@Serializable
public enum class MdListKind {
    Bullet,
    Ordered,
    Task,
}

/** Callout admonition flavor for [MdBlockWrapper.Callout]. */
@Serializable
public enum class MdCalloutKind {
    Note,
    Tip,
    Info,
    Warning,
    Danger,
}

/** Leaf block kind within a rich-text Markdown document. */
@Serializable
public sealed interface MdBlockKind {

    @Serializable public data object Paragraph : MdBlockKind

    @Serializable
    public data class Heading(public val level: Int = 1) : MdBlockKind {
        init {
            require(level in 1..6) { "Heading level must be between 1 and 6, got $level" }
        }
    }

    @Serializable public data class CodeBlock(public val language: String = "") : MdBlockKind

    @Serializable public data object HorizontalRule : MdBlockKind

    @Serializable public data class TableEmbed(public val tableId: String) : MdBlockKind

    @Serializable
    public data class Embed(public val embedId: String, public val kind: String = "") : MdBlockKind
}

/**
 * Ancestor wrapper container around a block, ordered from outermost (`depth = 0`) to innermost.
 *
 * Each wrapper carries a [WrapperId] equivalence-class token so multi-paragraph blockquotes,
 * callouts, and list items group contiguously without orphaned pointers.
 */
@Serializable
public sealed interface MdBlockWrapper {
    public val id: WrapperId

    /** Return a copy of this wrapper with its equivalence-class [id] replaced by [newId]. */
    public fun withId(newId: WrapperId): MdBlockWrapper

    @Serializable
    public data class Blockquote(
        override val id: WrapperId = WrapperId.random(),
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): Blockquote = copy(id = newId)
    }

    @Serializable
    public data class Callout(
        override val id: WrapperId = WrapperId.random(),
        public val kind: MdCalloutKind = MdCalloutKind.Note,
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): Callout = copy(id = newId)
    }

    @Serializable
    public data class ListItem(
        override val id: WrapperId = WrapperId.random(),
        public val kind: MdListKind = MdListKind.Bullet,
        public val checked: Boolean? = null,
        public val ordinal: Int? = null,
    ) : MdBlockWrapper {
        override fun withId(newId: WrapperId): ListItem = copy(id = newId)

        public val ordered: Boolean
            get() = kind == MdListKind.Ordered
    }
}

/** Common contract for Markdown-capable block attribute types ([MdBlock] and `MdldBlock`). */
public interface MarkdownBlock<out Self> : StampedAttribute<@UnsafeVariance Self> {
    public val markdown: MdBlock

    public val kind: MdBlockKind
        get() = markdown.kind

    public val wrappers: List<MdBlockWrapper>
        get() = markdown.wrappers

    public fun withMarkdown(newMarkdown: MdBlock): Self

    public fun withKind(
        newKind: MdBlockKind,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.kindRegister.replicaId,
    ): Self = withMarkdown(markdown.withKind(newKind, lamport, replicaId))

    public fun withWrappers(
        newWrappers: List<MdBlockWrapper>,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.wrappersRegister.replicaId,
    ): Self = withMarkdown(markdown.withWrappers(newWrappers, lamport, replicaId))

    public fun withWrapperIdAt(
        depth: Int,
        newId: WrapperId,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = markdown.wrappersRegister.replicaId,
    ): Self = withMarkdown(markdown.withWrapperIdAt(depth, newId, lamport, replicaId))

    public fun formattingSpan(span: MdSpan): MarkdownSpan<*>
}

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

    /** Replace the [WrapperId] at [depth] with [newId] if [depth] is within [wrappers] bounds. */
    override fun withWrapperIdAt(
        depth: Int,
        newId: WrapperId,
        lamport: Long,
        replicaId: ReplicaId,
    ): MdBlock {
        require(depth in wrappers.indices) {
            "Wrapper depth $depth out of bounds (0..<${wrappers.size})"
        }
        val updated = wrappers.toMutableList()
        updated[depth] = updated[depth].withId(newId)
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
            level: Int,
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

/**
 * Projection status of a single [MdBlockWrapper] at a specific nesting [depth] (`0` = outermost).
 *
 * Under the contiguous equivalence-class rule, [continuesPreceding] is `true` if and only if the
 * immediately preceding visible block has a wrapper at [depth] with the exact same [WrapperId]
 * (`wrappers[depth].id`).
 */
@Serializable
public data class WrapperStepProjection(
    public val depth: Int,
    public val wrapper: MdBlockWrapper,
    public val opensNewContainer: Boolean,
    public val continuesPreceding: Boolean,
) {
    public val id: WrapperId
        get() = wrapper.id
}

/** Resolved contiguous wrapper projection for a single visible block at [blockIndex]. */
@Serializable
public data class BlockWrapperProjection(
    public val blockIndex: Int,
    public val kind: MdBlockKind,
    public val wrappers: List<MdBlockWrapper>,
    public val steps: List<WrapperStepProjection>,
    public val sharedPrefixDepth: Int,
) {
    /** Returns `true` if the wrapper at [depth] opens a new container instance. */
    public fun opensContainerAt(depth: Int): Boolean = steps[depth].opensNewContainer

    /**
     * Returns `true` if the wrapper at [depth] continues the immediately preceding visible block's
     * container.
     */
    public fun continuesContainerAt(depth: Int): Boolean = steps[depth].continuesPreceding
}

/**
 * Contiguous equivalence-class projection helper for compound block wrappers.
 *
 * Rule (`ADR 0019`): A block's wrapper at depth `d` continues an open container if and only if the
 * immediately preceding visible block has a wrapper at depth `d` with the same `wrappers[d].id`;
 * otherwise it opens a new container.
 */
public object WrapperProjection {

    /**
     * Returns `true` if the wrapper at [depth] in [currentWrappers] continues the immediately
     * preceding visible block's wrapper container at [depth] strictly by comparing
     * `wrappers[depth].id`.
     */
    public fun continuesAtDepth(
        previousWrappers: List<MdBlockWrapper>?,
        currentWrappers: List<MdBlockWrapper>,
        depth: Int,
    ): Boolean {
        require(depth in currentWrappers.indices) {
            "Wrapper depth $depth out of bounds (0..<${currentWrappers.size})"
        }
        if (previousWrappers == null || depth >= previousWrappers.size) return false
        return previousWrappers[depth].id == currentWrappers[depth].id
    }

    /**
     * Returns `true` if the wrapper at [depth] in [currentWrappers] opens a new container instance
     * relative to [previousWrappers].
     */
    public fun opensNewContainerAtDepth(
        previousWrappers: List<MdBlockWrapper>?,
        currentWrappers: List<MdBlockWrapper>,
        depth: Int,
    ): Boolean = !continuesAtDepth(previousWrappers, currentWrappers, depth)

    /**
     * Project a single block's [MarkdownBlock] against the immediately preceding visible block's
     * [previousWrappers] (`null` for the first block in the document).
     */
    public fun projectBlock(
        blockIndex: Int,
        attributes: MarkdownBlock<*>,
        previousWrappers: List<MdBlockWrapper>?,
    ): BlockWrapperProjection {
        val currentWrappers = attributes.wrappers
        var sharedDepth = 0
        if (previousWrappers != null) {
            val minDepth = minOf(previousWrappers.size, currentWrappers.size)
            while (
                sharedDepth < minDepth &&
                    previousWrappers[sharedDepth].id == currentWrappers[sharedDepth].id
            ) {
                sharedDepth++
            }
        }

        val steps = currentWrappers.mapIndexed { depth, wrapper ->
            val continues = continuesAtDepth(previousWrappers, currentWrappers, depth)
            WrapperStepProjection(
                depth = depth,
                wrapper = wrapper,
                opensNewContainer = !continues,
                continuesPreceding = continues,
            )
        }

        return BlockWrapperProjection(
            blockIndex = blockIndex,
            kind = attributes.kind,
            wrappers = currentWrappers,
            steps = steps,
            sharedPrefixDepth = sharedDepth,
        )
    }

    /**
     * Project an ordered list of visible [MarkdownBlock]s into [BlockWrapperProjection]s using the
     * contiguous equivalence-class rule.
     */
    public fun <B : MarkdownBlock<*>> project(blocks: List<B>): List<BlockWrapperProjection> {
        if (blocks.isEmpty()) return emptyList()
        val result = ArrayList<BlockWrapperProjection>(blocks.size)
        var previousWrappers: List<MdBlockWrapper>? = null
        for ((index, attrs) in blocks.withIndex()) {
            val projected =
                projectBlock(
                    blockIndex = index,
                    attributes = attrs,
                    previousWrappers = previousWrappers,
                )
            result.add(projected)
            previousWrappers = attrs.wrappers
        }
        return result
    }

    /**
     * Project an ordered list of [BlockRange]s carrying [MarkdownBlock] into `(BlockRange<B>,
     * BlockWrapperProjection)` pairs.
     */
    public fun <B : MarkdownBlock<*>> projectRanges(
        ranges: List<BlockRange<B>>,
    ): List<Pair<BlockRange<B>, BlockWrapperProjection>> {
        if (ranges.isEmpty()) return emptyList()
        val projections = project(ranges.map { it.attributes })
        return ranges.zip(projections)
    }

    /**
     * Identify the contiguous run of trailing blocks starting at [startBlockIndex] whose wrapper at
     * [depth] shares [oldWrapperId], and return their [BlockId]s paired with updated [B] attributes
     * re-parented to [newWrapperId].
     */
    public fun <B : MarkdownBlock<B>> rebindTrailingContiguousWrappers(
        blocks: List<Pair<BlockId, B>>,
        startBlockIndex: Int,
        depth: Int,
        oldWrapperId: WrapperId,
        newWrapperId: WrapperId,
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ): List<Pair<BlockId, B>> {
        if (startBlockIndex !in blocks.indices || oldWrapperId == newWrapperId) return emptyList()
        val updates = mutableListOf<Pair<BlockId, B>>()
        var currentLamport = lamport
        for (i in startBlockIndex until blocks.size) {
            val (blockId, attrs) = blocks[i]
            val wrappers = attrs.wrappers
            if (depth >= wrappers.size || wrappers[depth].id != oldWrapperId) {
                break
            }
            val nextLamport =
                if (currentLamport > 0L) {
                    currentLamport++
                } else {
                    attrs.lamport + 1L
                }
            val updatedAttrs =
                attrs.withWrapperIdAt(
                    depth = depth,
                    newId = newWrapperId,
                    lamport = nextLamport,
                    replicaId = replicaId,
                )
            updates.add(blockId to updatedAttrs)
        }
        return updates
    }
}

/** Inline formatting style mark for Stage 2 and Stage 3 Markdown documents. */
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

/** Common contract for Markdown-capable inline span attribute types ([MdSpan] and `MdldSpan`). */
public interface MarkdownSpan<out Self> : StampedAttribute<@UnsafeVariance Self> {
    public val mdSpan: MdSpan?

    public val style: MdSpanStyle?
        get() = mdSpan?.style

    public val expandBehavior: ExpandBehavior

    public val defaultExpandBehavior: ExpandBehavior
        get() = expandBehavior

    public fun withMdSpan(newMdSpan: MdSpan): Self
}

/** Single-style inline span CRDT wrapping [MdSpanStyle] in an [LWWRegister]. */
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
}

public typealias MdRichTextCrdt = RichTextCrdt<MdBlock, MdSpan>

public typealias MdRichTextRope = RichTextRope<MdBlock, MdSpan>

public typealias MdRichTextEditor = RichTextEditor<MdBlock, MdSpan>

public typealias MdRichText = RichText<MdBlock, MdSpan>

/** Create a new [MdRichText] document instance with [MdBlock.DEFAULT]. */
public fun mdRichText(
    replicaId: ReplicaId,
    initialState: MdRichTextCrdt = RichTextCrdt.empty(),
    initialLamportClock: Long = 0L,
    clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
): MdRichText =
    RichText(
        replicaId = replicaId,
        initialState = initialState,
        defaultBlockAttributes = MdBlock.DEFAULT,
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
// Coalesced Inline Span & Block Mutation Helpers on RichTextEditor<B, S>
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
 * Return all visible blocks overlapping [range] (or the single block at `range.first` when empty).
 */
public fun <B> RichTextRope<B, *>.blocksInRange(range: IntRange): List<BlockRange<B>> {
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
 * Outdent [blockId] by removing its innermost wrapper and rebinding any trailing contiguous
 * continuation blocks that shared the removed wrapper's [WrapperId].
 */
public fun <B : MarkdownBlock<B>, S> RichTextEditor<B, S>.outdentBlock(blockId: BlockId): Boolean {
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
