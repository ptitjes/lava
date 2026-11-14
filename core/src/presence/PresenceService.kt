package io.github.ptitjes.lava.core.presence

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.coalescing.framePaced
import io.github.ptitjes.lava.core.editor.model.CaretAnchor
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

/**
 * Zero-dependency ephemeral awareness service managing per-document collaborator presence.
 *
 * Ephemeral peer presence (cursor positions and selection ranges with drift-free [CaretAnchor]s)
 * streams exclusively in volatile memory and is never persisted to durable storage or SQLite.
 */
public interface PresenceService : AutoCloseable {
    public val localPeerId: String

    override fun close() {}

    /** Observe the reactive presence map of collaborating peers for [docId]. */
    public fun observePresence(docId: String): StateFlow<Map<String, PeerPresence>>

    /** Observe frame-paced (16ms throttled) collaborator presence for [docId]. */
    public fun observePresenceFramePaced(
        docId: String,
        frameDurationMs: Long = 16L,
    ): Flow<Map<String, PeerPresence>> = observePresence(docId).framePaced(frameDurationMs)

    /** Observe the high-level [PresenceState] for [docId]. */
    public fun observePresenceState(docId: String): StateFlow<PresenceState>

    /** Observe frame-paced (16ms throttled) [PresenceState] for [docId]. */
    public fun observePresenceStateFramePaced(
        docId: String,
        frameDurationMs: Long = 16L,
    ): Flow<PresenceState> = observePresenceState(docId).framePaced(frameDurationMs)

    /** Update the local peer's cursor position and optional selection range for [docId]. */
    public suspend fun updateLocalCaret(
        docId: String,
        offset: Int,
        anchor: CaretAnchor? = null,
        selectionStart: Int? = null,
        selectionEnd: Int? = null,
        selectionStartAnchor: CaretAnchor? = null,
        selectionEndAnchor: CaretAnchor? = null,
    )

    /** Update or merge remote peer presence for [docId]. */
    public suspend fun updateRemotePresence(docId: String, presence: PeerPresence)

    /** Remove presence for a peer from [docId] (e.g. on peer departure). */
    public suspend fun removePeerPresence(docId: String, peerId: String)

    /** Clear all presence state for [docId]. */
    public suspend fun clearPresence(docId: String)

    /** Register an active [PresenceChannel] for [docId] to bridge network presence. */
    public fun bindPresenceChannel(docId: String, channel: PresenceChannel): AutoCloseable =
        AutoCloseable {}
}

@OptIn(ExperimentalAtomicApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PresenceService>())
@Inject
public class LavaPresenceService(
    override val localPeerId: String = "peer-default",
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PresenceService {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val presenceFlows =
        AtomicReference<Map<String, MutableStateFlow<Map<String, PeerPresence>>>>(emptyMap())
    private val presenceStateFlows =
        AtomicReference<Map<String, MutableStateFlow<PresenceState>>>(emptyMap())
    private val activeChannels = AtomicReference<Map<String, List<PresenceChannel>>>(emptyMap())

    override fun observePresence(docId: String): StateFlow<Map<String, PeerPresence>> {
        return getOrCreateFlow(docId).asStateFlow()
    }

    override fun observePresenceState(docId: String): StateFlow<PresenceState> {
        return getOrCreateStateFlow(docId).asStateFlow()
    }

    private fun getOrCreateFlow(docId: String): MutableStateFlow<Map<String, PeerPresence>> {
        var flow = presenceFlows.load()[docId]
        if (flow != null) return flow
        val newFlow = MutableStateFlow<Map<String, PeerPresence>>(emptyMap())
        presenceFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceFlows.load().getValue(docId)
    }

    private fun getOrCreateStateFlow(docId: String): MutableStateFlow<PresenceState> {
        var flow = presenceStateFlows.load()[docId]
        if (flow != null) return flow
        val newFlow =
            MutableStateFlow(PresenceState(docId = docId.toDocId(), localPeerId = localPeerId))
        presenceStateFlows.update { current ->
            if (current.containsKey(docId)) current else current + (docId to newFlow)
        }
        return presenceStateFlows.load().getValue(docId)
    }

    private fun updateStateFlow(docId: String, currentMap: Map<String, PeerPresence>) {
        val remoteCarets =
            currentMap.values
                .filter { it.peerId != localPeerId }
                .map { p ->
                    PresenceCaret(
                        peerId = p.peerId,
                        displayName = p.peerId,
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
                docId = docId.toDocId(),
                localPeerId = localPeerId,
                remoteCarets = remoteCarets,
            )
        if (flow.value != nextState) {
            flow.value = nextState
        }
    }

    override suspend fun updateLocalCaret(
        docId: String,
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

    override suspend fun updateRemotePresence(docId: String, presence: PeerPresence) {
        getOrCreateFlow(docId).update { current ->
            val next = current + (presence.peerId to presence)
            updateStateFlow(docId, next)
            next
        }
    }

    override suspend fun removePeerPresence(docId: String, peerId: String) {
        getOrCreateFlow(docId).update { current ->
            val next = current - peerId
            updateStateFlow(docId, next)
            next
        }
    }

    override suspend fun clearPresence(docId: String) {
        getOrCreateFlow(docId).update {
            updateStateFlow(docId, emptyMap())
            emptyMap()
        }
    }

    override fun bindPresenceChannel(docId: String, channel: PresenceChannel): AutoCloseable {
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
