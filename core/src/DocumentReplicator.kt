package io.github.ptitjes.lava.core

import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.ext.richtext.ReversibleDeletions
import us.tractat.kuilt.ext.richtext.TextCrdt
import us.tractat.kuilt.ext.richtext.TextGcCoordinator
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Replicates a [DocumentSequence] (TextCrdt) over a [Room] using the dedicated
 * Content Channel `"lava:doc:<docId>:content"`.
 *
 * Uses Kuilt's [RoomReplicator] and [Quilter] to replicate causal CRDT deltas,
 * buffer out-of-order frames, handle gap resends, and reconcile diverging partitions
 * via Merkle anti-entropy digests.
 *
 * Local text mutations produce minimal delta patches transmitted across the channel,
 * and remote delta frames apply directly to the local document sequence.
 */
public class DocumentReplicator(
    public val docId: String = "",
    private val documentSequence: DocumentSequence,
    public val room: Room,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    private val onRemoteMerged: (suspend () -> Unit)? = null,
) {
    public constructor(
        documentSequence: DocumentSequence,
        room: Room,
        scope: CoroutineScope,
        config: QuilterConfig = QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    ) : this(
        docId = "",
        documentSequence = documentSequence,
        room = room,
        scope = scope,
        config = config,
        onRemoteMerged = null,
    )

    public val channelId: String = "lava:doc:$docId:content"

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob

    private val _quilter: Quilter<TextCrdt> = RoomReplicator(
        room = room,
        id = channelId,
        initial = documentSequence.state,
        stateSerializer = TextCrdt.serializer(),
        scope = replicatorScope,
        config = config,
    )

    public val quilter: Quilter<TextCrdt> get() = _quilter

    private val _gcCoordinator: TextGcCoordinator = TextGcCoordinator(
        quilter = _quilter,
        scope = replicatorScope,
    )

    public val gcCoordinator: TextGcCoordinator get() = _gcCoordinator

    private val patchListener: (Patch<TextCrdt>) -> Unit = { patch ->
        if (replicatorJob.isActive) {
            try {
                _quilter.apply(patch)
            } catch (_: IllegalStateException) {
                // Ignored if replicator is closing
            }
        }
    }

    init {
        // Observe Quilter state updates (applied from remote peers or local compaction) and piece into documentSequence
        _quilter.state
            .onEach { remoteTextCrdt ->
                val changed = documentSequence.piece(remoteTextCrdt)
                if (changed) {
                    onRemoteMerged?.invoke()
                }
            }
            .launchIn(replicatorScope)

        // Automatically transmit local mutations as minimal delta patches
        documentSequence.addPatchListener(patchListener)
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
        if (replicatorJob.isActive) {
            try {
                _quilter.apply(Patch(documentSequence.state))
            } catch (_: IllegalStateException) {
                // Ignored if replicator is closing
            }
        }
    }

    /**
     * Broadcast a minimal delta patch to all connected peers.
     */
    public suspend fun broadcastPatch(patch: Patch<TextCrdt>) {
        if (replicatorJob.isActive) {
            try {
                _quilter.apply(patch)
            } catch (_: IllegalStateException) {
                // Ignored if replicator is closing
            }
        }
    }

    /**
     * Broadcast a discrete mutation operation as an incremental delta to all connected peers.
     */
    public suspend fun broadcastOp(op: FugueOp<Char>) {
        if (!replicatorJob.isActive) return
        val delta = when (op) {
            is FugueOp.Insert -> TextCrdt(fullSequence = Fugue.empty<Char>().apply(op))
            is FugueOp.Remove -> {
                val (deletions, patch) = ReversibleDeletions.empty<FugueId>()
                    .delete(ReplicaId(documentSequence.replicaId), documentSequence.lamportClock, op.id)
                TextCrdt(fullSequence = Fugue.empty(), deletions = patch.delta)
            }
            is FugueOp.Compact -> TextCrdt(fullSequence = Fugue.empty<Char>().apply(op))
        }
        try {
            _quilter.apply(Patch(delta))
        } catch (_: IllegalStateException) {
            // Ignored if replicator is closing
        }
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
        documentSequence.removePatchListener(patchListener)
        _gcCoordinator.close()
        replicatorJob.cancel()
        _quilter.close()
    }
}
