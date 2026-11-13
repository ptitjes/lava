package io.github.ptitjes.lava.core.document.text.md

import kotlinx.serialization.Serializable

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
