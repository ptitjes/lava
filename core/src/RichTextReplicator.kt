package io.github.ptitjes.lava.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.Quilted
import us.tractat.kuilt.ext.richtext.RichText
import us.tractat.kuilt.ext.richtext.RichTextCrdt
import us.tractat.kuilt.ext.richtext.RichTextGcCoordinator
import us.tractat.kuilt.quilter.Quilter
import us.tractat.kuilt.quilter.QuilterConfig
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.RoomReplicator

/**
 * Backward-compatible adapter for [RichText] replication.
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

    private val _gcCoordinator: RichTextGcCoordinator<T> = RichTextGcCoordinator(
        quilter = _quilter,
        scope = replicatorScope,
    )

    public val gcCoordinator: RichTextGcCoordinator<T> get() = _gcCoordinator

    init {
        // Observe Quilter state updates (applied from remote peers or local compaction) and piece into richText
        _quilter.state
            .onEach { remoteState ->
                richText.piece(remoteState)
            }
            .launchIn(replicatorScope)
    }

    public suspend fun broadcastFullState() {
        _quilter.apply(Patch(richText.state))
    }

    public suspend fun broadcastMutation(patch: Patch<RichTextCrdt<T>>) {
        _quilter.apply(patch)
    }

    public suspend fun broadcastMutation() {
        _quilter.apply(Patch(richText.state))
    }

    public fun close() {
        _gcCoordinator.close()
        _quilter.close()
        replicatorJob.cancel()
    }
}
