package io.github.ptitjes.lava.core.document.util.crdt

import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted

/**
 * Structured result of a mutating operation on a [Quilted] CRDT state [S].
 *
 * Contains the updated [state], a minimal delta [patch] satisfying `priorState.piece(patch.delta)
 * == state`, and the operation-specific [value].
 */
public data class MutationResult<S : Quilted<S>, out R>(
    public val state: S,
    public val patch: Patch<S>,
    public val value: R,
)
