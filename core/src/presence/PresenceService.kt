package io.github.ptitjes.lava.core.presence

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.core.repository.PresenceState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.PresenceChannel
import io.github.ptitjes.lava.core.sync.SelectionRange
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Zero-dependency ephemeral awareness service managing per-document collaborator presence.
 *
 * Ephemeral peer presence (cursor positions and selection ranges with drift-free [CaretAnchor]s)
 * streams exclusively in volatile memory and is never persisted to durable storage or SQLite.
 */
public interface PresenceService : AutoCloseable {
    public val localPeerId: ReplicaId

    override fun close() {}

    /** Observe the reactive presence map of collaborating peers for [docId]. */
    public fun observePresence(docId: DocId): StateFlow<Map<ReplicaId, PeerPresence>>

    public fun observePresence(docId: String): StateFlow<Map<ReplicaId, PeerPresence>> =
        observePresence(docId.toDocId())

    /** Observe frame-paced (16ms throttled) collaborator presence for [docId]. */
    public fun observePresenceFramePaced(
        docId: DocId,
        frameDurationMs: Long = 16L,
    ): Flow<Map<ReplicaId, PeerPresence>> = observePresence(docId).framePaced(frameDurationMs)

    public fun observePresenceFramePaced(
        docId: String,
        frameDurationMs: Long = 16L,
    ): Flow<Map<ReplicaId, PeerPresence>> =
        observePresenceFramePaced(docId.toDocId(), frameDurationMs)

    /** Observe the high-level [PresenceState] for [docId]. */
    public fun observePresenceState(docId: DocId): StateFlow<PresenceState>

    public fun observePresenceState(docId: String): StateFlow<PresenceState> =
        observePresenceState(docId.toDocId())

    /** Observe frame-paced (16ms throttled) [PresenceState] for [docId]. */
    public fun observePresenceStateFramePaced(
        docId: DocId,
        frameDurationMs: Long = 16L,
    ): Flow<PresenceState> = observePresenceState(docId).framePaced(frameDurationMs)

    public fun observePresenceStateFramePaced(
        docId: String,
        frameDurationMs: Long = 16L,
    ): Flow<PresenceState> = observePresenceStateFramePaced(docId.toDocId(), frameDurationMs)

    /** Update the local peer's cursor position and optional selection range for [docId]. */
    public suspend fun updateLocalCaret(
        docId: DocId,
        offset: Int,
        anchor: CaretAnchor? = null,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    )

    public suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        anchor: CaretAnchor? = null,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    ): Unit =
        updateLocalCaret(
            docId = docId.toDocId(),
            offset = offset,
            anchor = anchor,
            selectionStart = selectionStart,
            selectionEnd = selectionEnd,
            selectionStartAnchor = selectionStartAnchor,
            selectionEndAnchor = selectionEndAnchor,
        )

    /** Update or merge remote peer presence for [docId]. */
    public suspend fun updateRemotePresence(docId: DocId, presence: PeerPresence)

    public suspend fun updateRemotePresence(docId: String, presence: PeerPresence): Unit =
        updateRemotePresence(docId.toDocId(), presence)

    /** Remove presence for a peer from [docId] (e.g. on peer departure). */
    public suspend fun removePeerPresence(docId: DocId, peerId: ReplicaId)

    public suspend fun removePeerPresence(docId: String, peerId: String): Unit =
        removePeerPresence(docId.toDocId(), ReplicaId(peerId))

    public suspend fun removePeerPresence(docId: DocId, peerId: String): Unit =
        removePeerPresence(docId, ReplicaId(peerId))

    public suspend fun removePeerPresence(docId: String, peerId: ReplicaId): Unit =
        removePeerPresence(docId.toDocId(), peerId)

    /** Clear all presence state for [docId]. */
    public suspend fun clearPresence(docId: DocId)

    public suspend fun clearPresence(docId: String): Unit = clearPresence(docId.toDocId())

    /** Register an active [PresenceChannel] for [docId] to bridge network presence. */
    public fun bindPresenceChannel(docId: DocId, channel: PresenceChannel): AutoCloseable =
        AutoCloseable {}

    public fun bindPresenceChannel(docId: String, channel: PresenceChannel): AutoCloseable =
        bindPresenceChannel(docId.toDocId(), channel)
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PresenceService>())
@Inject
public class LavaPresenceService(
    peerId: String = "peer-default",
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PresenceService {

    override val localPeerId: ReplicaId = ReplicaId(peerId)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val presenceFlows =
        AtomicReference<Map<DocId, MutableStateFlow<Map<ReplicaId, PeerPresence>>>>(emptyMap())
    private val presenceStateFlows =
        AtomicReference<Map<DocId, MutableStateFlow<PresenceState>>>(emptyMap())
    private val activeChannels = AtomicReference<Map<DocId, List<PresenceChannel>>>(emptyMap())

    override fun observePresence(docId: DocId): StateFlow<Map<ReplicaId, PeerPresence>> {
        return getOrCreateFlow(docId).asStateFlow()
    }

    override fun observePresenceState(docId: DocId): StateFlow<PresenceState> {
        return getOrCreateStateFlow(docId).asStateFlow()
    }

    private fun getOrCreateFlow(docId: DocId): MutableStateFlow<Map<ReplicaId, PeerPresence>> {
        var flow = presenceFlows.load()[docId]
        if (flow != null) return flow
        val newFlow = MutableStateFlow<Map<ReplicaId, PeerPresence>>(emptyMap())
        presenceFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceFlows.load().getValue(docId)
    }

    private fun getOrCreateStateFlow(docId: DocId): MutableStateFlow<PresenceState> {
        var flow = presenceStateFlows.load()[docId]
        if (flow != null) return flow
        val newFlow = MutableStateFlow(PresenceState(docId = docId, localPeerId = localPeerId))
        presenceStateFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceStateFlows.load().getValue(docId)
    }

    private fun updateStateFlow(docId: DocId, currentMap: Map<ReplicaId, PeerPresence>) {
        val remoteCarets =
            currentMap.values
                .filter { it.peerId != localPeerId }
                .map { p ->
                    PresenceCaret(
                        peerId = p.peerId,
                        displayName = p.peerId.value,
                        offset = p.cursor.index,
                        selectionStart = p.selection?.start,
                        selectionEnd = p.selection?.end,
                        colorIndex = 0,
                        lastActiveTimestamp = p.updatedAt,
                        caretAnchor = p.cursor.anchor,
                        selectionStartAnchor = p.selection?.startAnchor,
                        selectionEndAnchor = p.selection?.endAnchor,
                    )
                }
        val flow = getOrCreateStateFlow(docId)
        val nextState =
            PresenceState(
                docId = docId,
                localPeerId = localPeerId,
                remoteCarets = remoteCarets,
            )
        if (flow.value != nextState) {
            flow.value = nextState
        }
    }

    override suspend fun updateLocalCaret(
        docId: DocId,
        offset: Int,
        anchor: CaretAnchor?,
        selectionStart: Int?,
        selectionEnd: Int?,
        selectionStartAnchor: CaretAnchor?,
        selectionEndAnchor: CaretAnchor?,
    ) {
        val now = Clock.System.now().toEpochMilliseconds()
        val cursor = CursorPosition(index = offset, anchor = anchor)
        val selection =
            if (selectionStart != null && selectionEnd != null) {
                SelectionRange(
                    start = selectionStart,
                    end = selectionEnd,
                    startAnchor = selectionStartAnchor,
                    endAnchor = selectionEndAnchor,
                )
            } else null

        val localPresence =
            PeerPresence(
                peerId = localPeerId,
                cursor = cursor,
                selection = selection,
                updatedAt = now,
            )

        val flow = getOrCreateFlow(docId)
        flow.update { current ->
            val next = current + (localPeerId to localPresence)
            updateStateFlow(docId, next)
            next
        }

        val channels = activeChannels.load()[docId].orEmpty()
        for (ch in channels) {
            ch.setCursor(offset, anchor)
            if (selectionStart != null && selectionEnd != null) {
                ch.setSelection(
                    selectionStart,
                    selectionEnd,
                    selectionStartAnchor,
                    selectionEndAnchor,
                )
            }
        }
    }

    override suspend fun updateRemotePresence(docId: DocId, presence: PeerPresence) {
        getOrCreateFlow(docId).update { current ->
            val next = current + (presence.peerId to presence)
            updateStateFlow(docId, next)
            next
        }
    }

    override suspend fun removePeerPresence(docId: DocId, peerId: ReplicaId) {
        getOrCreateFlow(docId).update { current ->
            val next = current - peerId
            updateStateFlow(docId, next)
            next
        }
    }

    override suspend fun clearPresence(docId: DocId) {
        getOrCreateFlow(docId).update {
            updateStateFlow(docId, emptyMap())
            emptyMap()
        }
    }

    override fun bindPresenceChannel(docId: DocId, channel: PresenceChannel): AutoCloseable {
        activeChannels.update { current ->
            val list = current[docId].orEmpty() + channel
            current + (docId to list)
        }
        val job = scope.launch {
            channel.presence.collect { presenceMap ->
                getOrCreateFlow(docId).update { current ->
                    val next = LinkedHashMap(current)
                    for ((peer, p) in presenceMap) {
                        if (peer != localPeerId) {
                            val prev = next[peer]
                            if (prev == null || p.updatedAt >= prev.updatedAt) {
                                next[peer] = p
                            }
                        }
                    }
                    updateStateFlow(docId, next)
                    next
                }
            }
        }
        return AutoCloseable {
            job.cancel()
            activeChannels.update { current ->
                val list = current[docId].orEmpty() - channel
                if (list.isEmpty()) current - docId else current + (docId to list)
            }
        }
    }

    override fun close() {
        scope.cancel()
        activeChannels.store(emptyMap())
    }
}
