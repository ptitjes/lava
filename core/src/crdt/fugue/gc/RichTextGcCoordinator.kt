package io.github.ptitjes.lava.core.crdt.fugue.gc

import io.github.ptitjes.lava.core.crdt.RichTextCrdt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.crdt.VersionVector
import us.tractat.kuilt.quilter.CutFrontier
import us.tractat.kuilt.quilter.Quilter

/**
 * Background garbage collection coordinator for [RichTextCrdt] replicated over [Quilter].
 *
 * Observes causal cut frontiers and local delivery vectors from [Quilter], and reactively
 * triggers [RichTextCrdt.compact], emitting minimal delta [Patch]es containing compaction
 * operations to causally prune tombstones and purge span attributes without corrupting
 * uncompacted undoable deletions.
 */
public class RichTextGcCoordinator<T : Quilted<T>>(
    private val state: StateFlow<RichTextCrdt<T>>,
    private val cutFrontier: StateFlow<CutFrontier>,
    private val delivered: StateFlow<VersionVector>,
    private val applyCompaction: (Patch<RichTextCrdt<T>>) -> Unit,
    scope: CoroutineScope,
) {
    public constructor(
        quilter: Quilter<RichTextCrdt<T>>,
        scope: CoroutineScope,
    ) : this(
        state = quilter.state,
        cutFrontier = quilter.cutFrontier,
        delivered = quilter.deliveredLocal,
        applyCompaction = { patch ->
            try {
                quilter.apply(patch)
            } catch (_: IllegalStateException) {
                // Ignored if replicator is closing
            }
        },
        scope = scope,
    )

    private val gcJob = SupervisorJob(scope.coroutineContext[Job])
    private val gcScope = scope + gcJob

    init {
        combine(state, cutFrontier, delivered) { currentState, currentCut, currentDelivered ->
            Triple(currentState, currentCut, currentDelivered)
        }
            .onEach { (currentState, currentCut, currentDelivered) ->
                val (_, patch) = currentState.compact(currentCut.stableCut, currentCut.frontierMax, currentDelivered)
                if (patch != null && gcJob.isActive) {
                    applyCompaction(patch)
                }
            }
            .launchIn(gcScope)
    }

    public fun close() {
        gcJob.cancel()
    }
}
