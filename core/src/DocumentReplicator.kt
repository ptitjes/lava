package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.quilter.FugueGcCoordinator
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Replicates a [DocumentSequence] (Fugue<Char>) over a [Room] using the dedicated
 * Content Channel `"lava:doc:<docId>:content"`.
 *
 * Uses Kuilt's [RoomReplicator] and [Quilter] to replicate causal CRDT deltas,
 * buffer out-of-order frames, handle gap resends, and reconcile diverging partitions
 * via Merkle anti-entropy digests.
 *
 * Local text mutations produce incremental delta operations transmitted across the channel,
 * and remote delta frames apply directly to the local Fugue sequence.
 */
public class DocumentReplicator(
    public val docId: String = "",
    private val documentSequence: DocumentSequence,
    private val room: Room,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
) {
    public constructor(
        documentSequence: DocumentSequence,
        room: Room,
        scope: CoroutineScope,
        config: QuilterConfig = QuilterConfig(),
    ) : this(
        docId = "",
        documentSequence = documentSequence,
        room = room,
        scope = scope,
        config = config,
    )

    public val channelId: String = "lava:doc:$docId:content"

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob

    private val _quilter: Quilter<Fugue<Char>> = RoomReplicator(
        room = room,
        id = channelId,
        initial = documentSequence.fugue,
        stateSerializer = DocumentSequence.wireSerializer(),
        scope = replicatorScope,
        config = config,
    )

    public val quilter: Quilter<Fugue<Char>> get() = _quilter

    private val _gcCoordinator: FugueGcCoordinator<Char> = FugueGcCoordinator(
        state = _quilter.state,
        cutFrontier = _quilter.cutFrontier,
        delivered = _quilter.deliveredLocal,
        applyCompaction = { patch ->
            if (replicatorJob.isActive) {
                try {
                    _quilter.apply(patch)
                } catch (_: IllegalStateException) {
                    // Ignored if replicator is closing
                }
            }
        },
        scope = replicatorScope,
    )

    public val gcCoordinator: FugueGcCoordinator<Char> get() = _gcCoordinator

    private val mutationListener: (FugueOp<Char>) -> Unit = { op ->
        val delta = Fugue.empty<Char>().apply(op)
        _quilter.apply(Patch(delta))
    }

    init {
        // Observe Quilter state updates (applied from remote peers or local compaction) and merge into documentSequence
        _quilter.state
            .onEach { remoteFugue ->
                documentSequence.merge(remoteFugue)
            }
            .launchIn(replicatorScope)

        // Automatically transmit local mutations as incremental delta operations
        documentSequence.addMutationListener(mutationListener)
    }

    /**
     * Broadcast the current full document state to all connected peers.
     */
    public suspend fun broadcast() {
        broadcastFullState()
    }

    /**
     * Broadcast the full document state to all connected peers via [Quilter].
     */
    public suspend fun broadcastFullState() {
        _quilter.apply(Patch(documentSequence.fugue))
    }

    /**
     * Broadcast a discrete mutation operation as an incremental delta to all connected peers.
     */
    public suspend fun broadcastOp(op: FugueOp<Char>) {
        val delta = Fugue.empty<Char>().apply(op)
        _quilter.apply(Patch(delta))
    }

    /**
     * Broadcast after a local mutation.
     * If an [op] is provided, broadcasts the incremental delta; otherwise broadcasts full state.
     */
    public suspend fun broadcastMutation(op: FugueOp<Char>? = null) {
        if (op != null) {
            broadcastOp(op)
        } else {
            broadcastFullState()
        }
    }

    public fun close() {
        _gcCoordinator.close()
        documentSequence.removeMutationListener(mutationListener)
        _quilter.close()
        replicatorJob.cancel()
    }
}
