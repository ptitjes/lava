package io.github.ptitjes.lava.core.document.text.md

import kotlinx.serialization.Serializable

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
