package io.github.ptitjes.lava.core.document.util.crdt

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp

/**
 * Result of a batch insertion containing the resulting [Fugue] state, the list of generated
 * [FugueOp.Insert] operations, and the combined delta [Fugue].
 */
public data class FugueBatchResult<V>(
    public val state: Fugue<V>,
    public val ops: List<FugueOp.Insert<V>>,
    public val delta: Fugue<V>,
)
