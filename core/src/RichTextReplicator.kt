package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Fugue
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.ext.richtext.ReversibleDeletions
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.RichTextCrdt
import us.tractat.kuilt.ext.richtext.RichTextItem
import us.tractat.kuilt.ext.richtext.SpanAttributeMap
import us.tractat.kuilt.quilter.FugueGcCoordinator
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Replicates a [RichText] composite document state (Fugue sequence topology + companion
 * [SpanAttributeMap] span attributes) over a [Room] using the dedicated Content Channel
 * `"lava:doc:<docId>:content"`.
 *
 * Uses Kuilt's [RoomReplicator] and [Quilter] to replicate causal CRDT deltas,
 * buffer out-of-order frames, handle gap resends, and reconcile diverging partitions
 * via Merkle anti-entropy digests.
 */
public class RichTextReplicator<T : Quilted<T>>(
    public val docId: String = "",
    private val richText: RichText<T>,
    private val room: Room,
    private val payloadSerializer: KSerializer<T>,
    scope: CoroutineScope,
    config: QuilterConfig = QuilterConfig(),
) {
    public constructor(
        richText: RichText<T>,
        room: Room,
        payloadSerializer: KSerializer<T>,
        scope: CoroutineScope,
        config: QuilterConfig = QuilterConfig(),
    ) : this(
        docId = "",
        richText = richText,
        room = room,
        payloadSerializer = payloadSerializer,
        scope = scope,
        config = config,
    )

    public val channelId: String = "lava:doc:$docId:content"

    private val replicatorJob = SupervisorJob(scope.coroutineContext[Job])
    private val replicatorScope = scope + replicatorJob

    private val _quilter: Quilter<RichTextCrdt<T>> = RoomReplicator(
        room = room,
        id = channelId,
        initial = richText.state,
        stateSerializer = RichTextCrdt.serializer(payloadSerializer),
        scope = replicatorScope,
        config = config,
    )

    public val quilter: Quilter<RichTextCrdt<T>> get() = _quilter

    private val sequenceStateFlow: StateFlow<Fugue<RichTextItem>> = _quilter.state
        .map { it.sequence }
        .stateIn(replicatorScope, SharingStarted.Eagerly, _quilter.state.value.sequence)

    private val _gcCoordinator: FugueGcCoordinator<RichTextItem> = FugueGcCoordinator(
        state = sequenceStateFlow,
        cutFrontier = _quilter.cutFrontier,
        delivered = _quilter.deliveredLocal,
        applyCompaction = { patch ->
            if (replicatorJob.isActive) {
                try {
                    _quilter.apply(
                        Patch(
                            RichTextCrdt(
                                fullSequence = patch.delta,
                                attributes = SpanAttributeMap.empty(),
                                deletions = ReversibleDeletions.empty(),
                            )
                        )
                    )
                } catch (_: IllegalStateException) {
                    // Ignored if replicator is closing
                }
            }
        },
        scope = replicatorScope,
    )

    public val gcCoordinator: FugueGcCoordinator<RichTextItem> get() = _gcCoordinator

    init {
        // Observe Quilter state updates (applied from remote peers or local compaction) and piece into richText
        _quilter.state
            .onEach { remoteState ->
                richText.piece(remoteState)
            }
            .launchIn(replicatorScope)
    }

    /**
     * Broadcast the full composite rich text state to all connected peers via [Quilter].
     */
    public suspend fun broadcastFullState() {
        _quilter.apply(Patch(richText.state))
    }

    /**
     * Broadcast a minimal delta patch after a local mutation.
     */
    public suspend fun broadcastMutation(patch: Patch<RichTextCrdt<T>>) {
        _quilter.apply(patch)
    }

    /**
     * Broadcast the current composite rich text state after a local mutation.
     */
    public suspend fun broadcastMutation() {
        _quilter.apply(Patch(richText.state))
    }

    public fun close() {
        _gcCoordinator.close()
        _quilter.close()
        replicatorJob.cancel()
    }
}
