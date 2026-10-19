package us.tractat.kuilt.ext.richtext

import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted

/**
 * The structured result of a mutating operation on [RichTextCrdt].
 *
 * Contains the updated [state], a minimal delta [patch] satisfying
 * `priorState.piece(patch.delta) == state`, and the operation-specific [value].
 */
public data class RichTextEditResult<T : Quilted<T>, out R>(
    public val state: RichTextCrdt<T>,
    public val patch: Patch<RichTextCrdt<T>>,
    public val value: R,
)
