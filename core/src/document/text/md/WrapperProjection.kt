package io.github.ptitjes.lava.core.document.text.md

import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.BlockRange
import io.github.ptitjes.lava.core.document.text.base.MarkdownBlock
import us.tractat.kuilt.crdt.ReplicaId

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
     * Project a single block's [io.github.ptitjes.lava.core.document.text.base.MarkdownBlock]
     * against the immediately preceding visible block's [previousWrappers] (`null` for the first
     * block in the document).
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
