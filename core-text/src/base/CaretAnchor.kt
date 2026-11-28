package io.github.ptitjes.lava.core.text.base

import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.FugueId

/**
 * Stable [FugueId]-anchored reference to a logical caret position across remote CRDT merges,
 * undo/redo, and causal compaction.
 */
@Serializable
public data class CaretAnchor(
    public val entityId: FugueId,
    public val bias: CaretBias = CaretBias.Right,
) {
    public companion object {
        public val START: CaretAnchor = CaretAnchor(FugueId.HEAD, CaretBias.Right)
    }
}
