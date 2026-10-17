package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.TreeState
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Replicates a [ReplicatedTree] (MovableTree + LWWMap metadata + kinds) over a
 * [Room] using the dedicated Content Channel `"lava:root:<rootId>:tree"`.
 *
 * Uses Kuilt's [RoomReplicator] and [Quilter] to replicate causal CRDT deltas,
 * buffer out-of-order frames, handle gap resends, and reconcile diverging partitions
 * via Merkle anti-entropy digests.
 */
public class TreeReplicator<K, M>(
    private val replicatedTree: ReplicatedTree<K, M>,
    private val room: Room,
    private val rootId: String,
    private val kindSerializer: KSerializer<K>,
    private val metadataSerializer: KSerializer<M>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
) {
    public val channelId: String = "lava:root:$rootId:tree"

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob

    private val _quilter: Quilter<TreeState<K, M>> = RoomReplicator(
        room = room,
        id = channelId,
        initial = replicatedTree.state,
        stateSerializer = TreeState.serializer(kindSerializer, metadataSerializer),
        scope = replicatorScope,
        config = config,
    )

    public val quilter: Quilter<TreeState<K, M>> get() = _quilter

    init {
        // Observe Quilter state updates (applied from remote peers) and piece into replicatedTree
        _quilter.state
            .onEach { remoteState ->
                replicatedTree.piece(remoteState)
            }
            .launchIn(replicatorScope)
    }

    public suspend fun broadcastMutation() {
        _quilter.apply(Patch(replicatedTree.state))
    }

    public suspend fun broadcastFullState() {
        _quilter.apply(Patch(replicatedTree.state))
    }

    public fun close() {
        _quilter.close()
        replicatorJob.cancel()
    }
}
