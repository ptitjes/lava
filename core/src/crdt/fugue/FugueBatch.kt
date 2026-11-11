package io.github.ptitjes.lava.core.crdt.fugue

import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.FugueSide
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Result of a batch insertion containing the resulting [Fugue] state, the list of generated
 * [FugueOp.Insert] operations, and the combined delta [Fugue].
 */
public data class FugueBatchResult<V>(
    public val state: Fugue<V>,
    public val ops: List<FugueOp.Insert<V>>,
    public val delta: Fugue<V>,
)

/**
 * Converts a list of [FugueOp]s into a delta [Fugue] CRDT state using a balanced divide-and-conquer
 * reduction tree to avoid quadratic set-copying overhead.
 */
public fun <V> List<FugueOp<V>>.toFugue(from: Int = 0, to: Int = size): Fugue<V> {
    val count = to - from
    return when (count) {
        0 -> Fugue.empty()
        1 -> Fugue.empty<V>().apply(this[from])
        2 -> Fugue.empty<V>().apply(this[from]).apply(this[from + 1])
        else -> {
            val mid = (from + to) ushr 1
            toFugue(from, mid).piece(toFugue(mid, to))
        }
    }
}

/** Generates contiguous [FugueOp.Insert] operations for a batch insertion. */
private inline fun <V> Fugue<V>.generateBatchOps(
    replicaId: ReplicaId,
    entityIndex: Int,
    size: Int,
    getValue: (Int) -> V,
): FugueBatchResult<V> {
    if (size == 0) return FugueBatchResult(this, emptyList(), Fugue.empty())
    if (size == 1) {
        val (newFugue, op) = insertAt(replicaId, entityIndex, getValue(0))
        val delta = Fugue.empty<V>().apply(op)
        return FugueBatchResult(newFugue, listOf(op), delta)
    }

    val (f1, op0) = insertAt(replicaId, entityIndex, getValue(0))
    val ops = ArrayList<FugueOp.Insert<V>>(size)
    ops.add(op0)

    val startIndex: Int
    val commonRightOrigin: FugueId?
    var prevId: FugueId

    if (op0.side == FugueSide.Right) {
        commonRightOrigin = op0.rightOrigin
        prevId = op0.id
        startIndex = 1
    } else {
        val (_, op1) = f1.insertAt(replicaId, entityIndex + 1, getValue(1))
        ops.add(op1)
        commonRightOrigin = op1.rightOrigin
        prevId = op1.id
        startIndex = 2
    }

    for (i in startIndex until size) {
        val nextId =
            FugueId(
                lamport = op0.id.lamport + i,
                replicaId = replicaId,
                seq = op0.id.seq + i,
            )
        val op =
            FugueOp.Insert(
                id = nextId,
                value = getValue(i),
                parent = prevId,
                side = FugueSide.Right,
                rightOrigin = commonRightOrigin,
            )
        ops.add(op)
        prevId = nextId
    }

    val delta = ops.toFugue()
    val newState = piece(delta)
    return FugueBatchResult(newState, ops, delta)
}

/**
 * Inserts a contiguous batch of [values] at [entityIndex] in a single vectorized operation,
 * generating contiguous [FugueId] allocations without character-by-character tree rebuilding.
 *
 * @return A [FugueBatchResult] with the new [Fugue] state, generated [FugueOp.Insert] operations,
 *   and delta [Fugue].
 */
public fun <V> Fugue<V>.insertAllAt(
    replicaId: ReplicaId,
    entityIndex: Int,
    values: List<V>,
): FugueBatchResult<V> {
    require(entityIndex in 0..size) {
        "Entity index $entityIndex out of bounds for Fugue size $size"
    }
    return generateBatchOps(replicaId, entityIndex, values.size) { values[it] }
}

/** Inserts a contiguous [CharSequence] at [entityIndex] in a single vectorized operation. */
public fun Fugue<Char>.insertCharsAt(
    replicaId: ReplicaId,
    entityIndex: Int,
    text: CharSequence,
): FugueBatchResult<Char> {
    require(entityIndex in 0..size) {
        "Entity index $entityIndex out of bounds for Fugue size $size"
    }
    return generateBatchOps(replicaId, entityIndex, text.length) { text[it] }
}
