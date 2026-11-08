package io.github.ptitjes.lava.core.tree

import us.tractat.kuilt.crdt.Patch

/**
 * Result of a mutating edit operation on [TreeState].
 *
 * Encapsulates the updated [state], a minimal delta [patch] satisfying the Kuilt Delta-Mutator Law
 * (`priorState.piece(patch.delta) == state`), and the operation [value].
 *
 * @param state the new immutable [TreeState] after applying the mutation
 * @param patch the minimal delta patch to broadcast or apply to replica quilters
 * @param value operation-specific result payload (such as minted node ID or success flag)
 */
public data class TreeEditResult<K, M, out R>(
    public val state: TreeState<K, M>,
    public val patch: Patch<TreeState<K, M>>,
    public val value: R,
)
