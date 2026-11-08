package io.github.ptitjes.lava.core.crdt.block

import io.github.ptitjes.lava.core.crdt.AttributeMap
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.LWWRegister
import io.github.ptitjes.lava.core.crdt.RichBlockRange
import kotlin.jvm.JvmInline
import kotlin.random.Random
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Dot
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

/**
 * Contiguous equivalence-class identifier carried by each [BlockWrapper] entry (`Blockquote`,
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

/** List item flavor for [BlockWrapper.ListItem]. */
@Serializable
public enum class BlockListKind {
    Bullet,
    Ordered,
    Task,
}

/** Callout admonition flavor for [BlockWrapper.Callout]. */
@Serializable
public enum class BlockCalloutKind {
    Note,
    Tip,
    Info,
    Warning,
    Danger,
}

/** Leaf block kind within a rich-text document. */
@Serializable
public sealed interface BlockKind {

    @Serializable public data object Paragraph : BlockKind

    @Serializable
    public data class Heading(public val level: Int = 1) : BlockKind {
        init {
            require(level in 1..6) { "Heading level must be between 1 and 6, got $level" }
        }
    }

    @Serializable public data class CodeBlock(public val language: String = "") : BlockKind

    @Serializable public data object HorizontalRule : BlockKind

    @Serializable public data class TableEmbed(public val tableId: String) : BlockKind

    @Serializable
    public data class Embed(public val embedId: String, public val kind: String = "") : BlockKind
}

/**
 * Ancestor wrapper container around a block, ordered from outermost (`depth = 0`) to innermost.
 *
 * Each wrapper carries a [WrapperId] equivalence-class token so multi-paragraph blockquotes,
 * callouts, and list items group contiguously without orphaned pointers.
 */
@Serializable
public sealed interface BlockWrapper {
    public val id: WrapperId

    /** Return a copy of this wrapper with its equivalence-class [id] replaced by [newId]. */
    public fun withId(newId: WrapperId): BlockWrapper

    @Serializable
    public data class Blockquote(
        override val id: WrapperId = WrapperId.random(),
    ) : BlockWrapper {
        override fun withId(newId: WrapperId): Blockquote = copy(id = newId)
    }

    @Serializable
    public data class Callout(
        override val id: WrapperId = WrapperId.random(),
        public val kind: BlockCalloutKind = BlockCalloutKind.Note,
    ) : BlockWrapper {
        override fun withId(newId: WrapperId): Callout = copy(id = newId)
    }

    @Serializable
    public data class ListItem(
        override val id: WrapperId = WrapperId.random(),
        public val kind: BlockListKind = BlockListKind.Bullet,
        public val checked: Boolean? = null,
        public val ordinal: Int? = null,
    ) : BlockWrapper {
        override fun withId(newId: WrapperId): ListItem = copy(id = newId)

        public val ordered: Boolean
            get() = kind == BlockListKind.Ordered
    }
}

/**
 * Lattice-merged compound block attributes stored in [AttributeMap] per [BlockId].
 *
 * Combines leaf [BlockKind] and ancestor [BlockWrapper] stack (from outermost to innermost) using
 * independent [LWWRegister] registers so concurrent updates to a block's kind and its wrapper
 * indentation merge deterministically via [Quilted.piece].
 */
@Serializable
public data class BlockAttributes(
    public val kindRegister: LWWRegister<BlockKind> = LWWRegister(BlockKind.Paragraph),
    public val wrappersRegister: LWWRegister<List<BlockWrapper>> = LWWRegister(emptyList()),
) : Quilted<BlockAttributes> {

    public constructor(
        kind: BlockKind,
        wrappers: List<BlockWrapper> = emptyList(),
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ) : this(
        kindRegister = LWWRegister(kind, lamport, replicaId),
        wrappersRegister = LWWRegister(wrappers, lamport, replicaId),
    )

    public val kind: BlockKind
        get() = kindRegister.value

    public val wrappers: List<BlockWrapper>
        get() = wrappersRegister.value

    public val lamport: Long
        get() = maxOf(kindRegister.lamport, wrappersRegister.lamport)

    public fun withKind(
        newKind: BlockKind,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = kindRegister.replicaId,
    ): BlockAttributes =
        copy(
            kindRegister = LWWRegister(newKind, lamport, replicaId),
        )

    public fun withWrappers(
        newWrappers: List<BlockWrapper>,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = wrappersRegister.replicaId,
    ): BlockAttributes =
        copy(
            wrappersRegister = LWWRegister(newWrappers, lamport, replicaId),
        )

    /** Replace the [WrapperId] at [depth] with [newId] if [depth] is within [wrappers] bounds. */
    public fun withWrapperIdAt(
        depth: Int,
        newId: WrapperId,
        lamport: Long = this.lamport + 1L,
        replicaId: ReplicaId = wrappersRegister.replicaId,
    ): BlockAttributes {
        require(depth in wrappers.indices) {
            "Wrapper depth $depth out of bounds (0..<${wrappers.size})"
        }
        val updated = wrappers.toMutableList()
        updated[depth] = updated[depth].withId(newId)
        return withWrappers(updated, lamport, replicaId)
    }

    override fun piece(other: BlockAttributes): BlockAttributes =
        BlockAttributes(
            kindRegister = kindRegister.piece(other.kindRegister),
            wrappersRegister = wrappersRegister.piece(other.wrappersRegister),
        )

    override fun causalDots(): Set<Dot> = emptySet()

    override fun causalFloor(): VersionVector = VersionVector()

    public companion object {
        public val DEFAULT: BlockAttributes = BlockAttributes()

        public fun paragraph(
            wrappers: List<BlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): BlockAttributes =
            BlockAttributes(
                kind = BlockKind.Paragraph,
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )

        public fun heading(
            level: Int,
            wrappers: List<BlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): BlockAttributes =
            BlockAttributes(
                kind = BlockKind.Heading(level),
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )

        public fun codeBlock(
            language: String = "",
            wrappers: List<BlockWrapper> = emptyList(),
            lamport: Long = 0L,
            replicaId: ReplicaId = ReplicaId(""),
        ): BlockAttributes =
            BlockAttributes(
                kind = BlockKind.CodeBlock(language),
                wrappers = wrappers,
                lamport = lamport,
                replicaId = replicaId,
            )
    }
}

/**
 * Projection status of a single [BlockWrapper] at a specific nesting [depth] (`0` = outermost).
 *
 * Under the contiguous equivalence-class rule, [continuesPreceding] is `true` if and only if the
 * immediately preceding visible block has a wrapper at [depth] with the exact same [WrapperId]
 * (`wrappers[depth].id`).
 */
@Serializable
public data class WrapperStepProjection(
    public val depth: Int,
    public val wrapper: BlockWrapper,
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
    public val kind: BlockKind,
    public val wrappers: List<BlockWrapper>,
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
 *
 * Because this rule depends solely on adjacent visible blocks' [WrapperId] tokens rather than
 * foreign-key pointers:
 * - Deleting or converting a leading block in a multi-block container automatically promotes the
 *   next block to open the container (`opensNewContainer = true`).
 * - Unwrapping or un-indenting a middle block automatically splits the container into two
 *   independent containers before and after the middle block.
 */
public object WrapperProjection {

    /**
     * Returns `true` if the wrapper at [depth] in [currentWrappers] continues the immediately
     * preceding visible block's wrapper container at [depth] strictly by comparing
     * `wrappers[depth].id`.
     */
    public fun continuesAtDepth(
        previousWrappers: List<BlockWrapper>?,
        currentWrappers: List<BlockWrapper>,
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
        previousWrappers: List<BlockWrapper>?,
        currentWrappers: List<BlockWrapper>,
        depth: Int,
    ): Boolean = !continuesAtDepth(previousWrappers, currentWrappers, depth)

    /**
     * Project a single block's [BlockAttributes] against the immediately preceding visible block's
     * [previousWrappers] (`null` for the first block in the document).
     */
    public fun projectBlock(
        blockIndex: Int,
        attributes: BlockAttributes,
        previousWrappers: List<BlockWrapper>?,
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
     * Project an ordered list of visible [BlockAttributes] into [BlockWrapperProjection]s using the
     * contiguous equivalence-class rule.
     */
    public fun project(blocks: List<BlockAttributes>): List<BlockWrapperProjection> {
        if (blocks.isEmpty()) return emptyList()
        val result = ArrayList<BlockWrapperProjection>(blocks.size)
        var previousWrappers: List<BlockWrapper>? = null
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
     * Project an ordered list of [RichBlockRange]s carrying [BlockAttributes] into
     * `(RichBlockRange<BlockAttributes>, BlockWrapperProjection)` pairs.
     */
    public fun projectRanges(
        ranges: List<RichBlockRange<BlockAttributes>>,
    ): List<Pair<RichBlockRange<BlockAttributes>, BlockWrapperProjection>> {
        if (ranges.isEmpty()) return emptyList()
        val projections = project(ranges.map { it.attributes })
        return ranges.zip(projections)
    }

    /**
     * Identify the contiguous run of trailing blocks starting at [startBlockIndex] whose wrapper at
     * [depth] shares [oldWrapperId], and return their [BlockId]s paired with updated
     * [BlockAttributes] re-parented to [newWrapperId].
     *
     * Used when splitting a multi-block wrapper item (e.g., pressing `Enter` between two paragraphs
     * sharing `ListItem(id = w1)`) so the new block and all contiguous trailing continuation blocks
     * transition atomically from `w1` to `w2`.
     */
    public fun rebindTrailingContiguousWrappers(
        blocks: List<Pair<BlockId, BlockAttributes>>,
        startBlockIndex: Int,
        depth: Int,
        oldWrapperId: WrapperId,
        newWrapperId: WrapperId,
        lamport: Long = 0L,
        replicaId: ReplicaId = ReplicaId(""),
    ): List<Pair<BlockId, BlockAttributes>> {
        if (startBlockIndex !in blocks.indices || oldWrapperId == newWrapperId) return emptyList()
        val updates = mutableListOf<Pair<BlockId, BlockAttributes>>()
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
