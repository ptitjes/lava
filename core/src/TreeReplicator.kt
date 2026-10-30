package io.github.ptitjes.lava.core

import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.MovableTree
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.TreeState
import us.tractat.kuilt.quilter.MovableTreeGcCoordinator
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
 *
 * Subscribes directly to [ReplicatedTree.patches] to feed minimal delta [Patch]es to
 * [Quilter.apply].
 */
public class TreeReplicator<K, M>(
    private val replicatedTree: ReplicatedTree<K, M>,
    public val room: Room,
    private val rootId: String,
    private val kindSerializer: KSerializer<K>,
    private val metadataSerializer: KSerializer<M>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(antiEntropyInterval = 50.milliseconds, resendRetryInterval = 50.milliseconds),
    private val onTreeUpdated: (suspend () -> Unit)? = null,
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

    private val treeStateFlow = MutableStateFlow<MovableTree<K>>(replicatedTree.tree)

    private val _gcCoordinator: MovableTreeGcCoordinator<K> = MovableTreeGcCoordinator(
        state = treeStateFlow.asStateFlow(),
        cutFrontier = _quilter.cutFrontier,
        delivered = _quilter.deliveredLocal,
        applyCompaction = { patch ->
            val mergedTree = treeStateFlow.value.piece(patch.delta)
            replicatedTree.piece(TreeState(tree = mergedTree))
            treeStateFlow.value = replicatedTree.tree
            if (replicatorJob.isActive) {
                try {
                    _quilter.apply(Patch(TreeState(tree = patch.delta)))
                } catch (_: IllegalStateException) {
                    // Ignore if quilter is closing
                }
            }
        },
        scope = replicatorScope,
    )

    public val gcCoordinator: MovableTreeGcCoordinator<K> get() = _gcCoordinator

    init {
        // Observe Quilter state updates (applied from remote peers) and piece into replicatedTree
        _quilter.state
            .onEach { remoteState ->
                val changed = replicatedTree.piece(remoteState)
                if (changed) {
                    treeStateFlow.value = replicatedTree.tree
                    onTreeUpdated?.invoke()
                } else if (replicatedTree.state.allNodes().size > remoteState.allNodes().size) {
                    try {
                        _quilter.apply(Patch(replicatedTree.state))
                    } catch (_: IllegalStateException) {
                        // Ignore if quilter is closing
                    }
                }
            }
            .launchIn(replicatorScope)

        // Subscribes directly to replicatedTree.patches to feed minimal delta Patches to Quilter.apply(patch)
        replicatedTree.patches
            .onEach { patch ->
                if (replicatorJob.isActive) {
                    try {
                        treeStateFlow.value = replicatedTree.tree
                        _quilter.apply(patch)
                    } catch (_: IllegalStateException) {
                        // Ignore if quilter is closing
                    }
                }
            }
            .launchIn(replicatorScope)
    }

    public suspend fun broadcastMutation(patch: Patch<TreeState<K, M>>) {
        if (replicatorJob.isActive) {
            try {
                treeStateFlow.value = replicatedTree.tree
                _quilter.apply(patch)
            } catch (_: IllegalStateException) {
                // Ignore if quilter is closing
            }
        }
    }

    public suspend fun broadcastMutation() {
        // No-op: replicatedTree.patches is already subscribed and feeds minimal delta Patches
    }

    public suspend fun broadcastFullState() {
        if (replicatorJob.isActive) {
            try {
                treeStateFlow.value = replicatedTree.tree
                _quilter.apply(Patch(replicatedTree.state))
            } catch (_: IllegalStateException) {
                // Ignore if quilter is closing
            }
        }
    }

    public fun close() {
        _gcCoordinator.close()
        _quilter.close()
        replicatorJob.cancel()
    }
}
