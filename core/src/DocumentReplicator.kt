package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.session.Room

/**
 * Replicates a [DocumentSequence] (Fugue<Char>) over a [Room] using the
 * channel namespace `"lava:doc:<docId>:content"`.
 *
 * On construction, the replicator broadcasts the full local state so that late
 * joiners converge immediately.  Subsequent local mutations trigger incremental
 * broadcasts.  Incoming frames from peers are merged into the local CRDT state,
 * ensuring deterministic convergence even after network partitions.
 *
 * Document synchronization paths utilize Kuilt's first-class binary serializers
 * ([DocumentSequence.wireSerializer] and [DocumentSequence.opSerializer]) to exchange
 * complete sequences and discrete mutation operations without data loss.
 */
public class DocumentReplicator(
    private val documentSequence: DocumentSequence,
    private val room: Room,
    scope: CoroutineScope,
) {

    private val incomingJob: Job = room.incoming
        .onEach { frame ->
            try {
                handleIncoming(frame.payload)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        .launchIn(scope)

    private val initJob: Job = scope.launch {
        broadcast()
    }

    private fun handleIncoming(payload: ByteArray) {
        if (payload.isEmpty()) return
        when (payload[0]) {
            TAG_FULL -> {
                val remoteFugue = DocumentSequence.decode(payload.copyOfRange(1, payload.size))
                documentSequence.merge(remoteFugue)
            }
            TAG_OP -> {
                val op = DocumentSequence.decodeOp(payload.copyOfRange(1, payload.size))
                documentSequence.apply(op)
            }
            else -> {
                // Backward-compatibility / untagged fallback: try decoding as full state, then op
                try {
                    val remoteFugue = DocumentSequence.decode(payload)
                    documentSequence.merge(remoteFugue)
                } catch (_: Exception) {
                    val op = DocumentSequence.decodeOp(payload)
                    documentSequence.apply(op)
                }
            }
        }
    }

    /**
     * Broadcast the current full document state to all connected peers.
     */
    public suspend fun broadcast() {
        val state = DocumentSequence.encode(documentSequence.fugue)
        room.broadcast(byteArrayOf(TAG_FULL) + state)
    }

    /**
     * Broadcast a discrete mutation operation to all connected peers.
     */
    public suspend fun broadcastOp(op: FugueOp<Char>) {
        val opBytes = DocumentSequence.encodeOp(op)
        room.broadcast(byteArrayOf(TAG_OP) + opBytes)
    }

    /**
     * Broadcast after a local mutation.
     * If an [op] is provided, broadcasts the discrete mutation; otherwise broadcasts full state.
     */
    public suspend fun broadcastMutation(op: FugueOp<Char>? = null) {
        if (op != null) {
            broadcastOp(op)
        } else {
            broadcast()
        }
    }

    public fun close() {
        incomingJob.cancel()
        initJob.cancel()
    }

    public companion object {
        public const val TAG_FULL: Byte = 0x01
        public const val TAG_OP: Byte = 0x02
    }
}
