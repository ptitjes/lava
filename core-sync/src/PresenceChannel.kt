@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.coalescing.framePaced
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.text.TextRope
import io.github.ptitjes.lava.core.text.base.CaretAnchor
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.EphemeralMapTracker
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.store.DurableStore

/**
 * A cursor position in a document, represented as a Unicode caret index and an optional
 * [CaretAnchor] for drift-free $O(\log N)$ resolution against a [TextRope].
 *
 * @param index the zero-based Unicode caret position
 * @param anchor optional [CaretAnchor] pinning the caret to a logical
 *   [us.tractat.kuilt.crdt.FugueId]
 */
@Serializable
public data class CursorPosition(
    val index: Int,
    val anchor: CaretAnchor? = null,
) {
    public fun resolveIndex(rope: TextRope<Unit>): Int =
        anchor?.let { rope.resolveCaretAnchor(it) } ?: index.coerceIn(0, rope.length)
}

/**
 * A text selection range in a document, represented as Unicode caret indices and optional
 * [CaretAnchor]s for drift-free $O(\log N)$ resolution against a [TextRope].
 *
 * @param start the zero-based start index (inclusive)
 * @param end the zero-based end index (exclusive)
 * @param startAnchor optional [CaretAnchor] pinning the selection start
 * @param endAnchor optional [CaretAnchor] pinning the selection end
 */
@Serializable
public data class SelectionRange(
    val start: Int,
    val end: Int,
    val startAnchor: CaretAnchor? = null,
    val endAnchor: CaretAnchor? = null,
) {
    public fun resolveStart(rope: TextRope<Unit>): Int =
        startAnchor?.let { rope.resolveCaretAnchor(it) } ?: start.coerceIn(0, rope.length)

    public fun resolveEnd(rope: TextRope<Unit>): Int =
        endAnchor?.let { rope.resolveCaretAnchor(it) } ?: end.coerceIn(0, rope.length)
}

/**
 * Volatile presence state for a single peer in a document collaboration session.
 *
 * This data is ephemeral — it is never persisted to [DurableStore] or projected to SQLite. It
 * streams exclusively over the Presence Channel (`"lava:doc:<docId>:presence"`) and is lost when a
 * peer disconnects.
 *
 * @param peerId the unique identifier of the collaborating peer
 * @param cursor the current cursor (caret) position
 * @param selection the current text selection, or null if no text is selected
 * @param updatedAt the lamport timestamp when this presence was last updated
 */
@Serializable
public data class PeerPresence(
    val peerId: ReplicaId,
    val cursor: CursorPosition,
    val selection: SelectionRange? = null,
    val updatedAt: Long = 0L,
    val personaId: String? = null,
    val displayName: String? = null,
    val actingForPersonaId: String? = null,
    val actingForDisplayName: String? = null,
)

/**
 * Ephemeral presence channel for a single document.
 *
 * Streams volatile collaborator awareness (cursor positions, selection ranges) over a dedicated
 * [Room] sub-channel backed by Kuilt's [EphemeralMap] and [EphemeralMapTracker]. Presence data is
 * **never** written to durable storage — it exists only in volatile memory and is lost when peers
 * disconnect.
 *
 * The channel key follows the namespace convention `"lava:doc:<docId>:presence"`.
 *
 * Presence heartbeats adapt to user activity:
 * - **Active mode** (100ms interval): During active editing, presence updates stream at high
 *   frequency for smooth cursor rendering.
 * - **Idle mode** (15s interval): After a period of inactivity, the heartbeat interval ramps down
 *   to conserve battery life on mobile devices.
 *
 * @param docId the document identifier for this presence channel
 * @param localPeerId the local peer's identifier
 * @param room the admitted [Room] instance for peer communication
 * @param scope the coroutine scope for background heartbeat tasks
 * @param ttlMs the time-to-live duration in milliseconds for remote peer presence
 * @param clock provider for monotonic timestamp in milliseconds
 */
@OptIn(ExperimentalSerializationApi::class)
public class PresenceChannel(
    public val docId: DocId,
    public val localPeerId: ReplicaId,
    public val room: Room,
    scope: CoroutineScope,
    public val ttlMs: Long = DEFAULT_TTL_MS,
    clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    public val channelId: String = channelKey(docId)

    private val serializer = EphemeralMap.serializer(PeerPresence.serializer())
    private val localReplica = localPeerId

    private val channelJob = SupervisorJob(scope.coroutineContext[Job])
    private val channelScope = scope + channelJob

    private val channelSeam: Seam = room.channel(channelId)

    private val tracker: EphemeralMapTracker<PeerPresence> =
        EphemeralMapTracker(
            ttlMs = ttlMs,
            clock = clock,
        )
    private var localClock: Long = 0L

    /** The current presence state of all peers, including self. */
    private val presenceState = MutableStateFlow<Map<ReplicaId, PeerPresence>>(emptyMap())

    /** Exposes the current presence state as a read-only [StateFlow]. */
    public val presence: StateFlow<Map<ReplicaId, PeerPresence>> = presenceState.asStateFlow()

    /** Exposes a 16ms frame-paced stream of presence updates matching 60fps refresh rate. */
    public val framePacedPresence: Flow<Map<ReplicaId, PeerPresence>> = presence.framePaced(16L)

    /** Observe presence updates conflated to a custom frame duration. */
    public fun observeFramePaced(frameDurationMs: Long = 16L): Flow<Map<ReplicaId, PeerPresence>> =
        presence.framePaced(frameDurationMs)

    /** The current heartbeat interval in milliseconds. */
    private var heartbeatIntervalMs = ACTIVE_HEARTBEAT_MS

    /** Whether the channel is still active. */
    private var isActive = true

    init {
        channelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            channelSeam.incoming.collect { swatch ->
                try {
                    val update = LavaCbor.decodeFromByteArray(serializer, swatch.toByteArray())
                    val prevKeys = presenceState.value.keys
                    tracker.received(update)
                    updatePresenceState()
                    val hasNewRemotePeer =
                        presenceState.value.keys.any { it != localPeerId && it !in prevKeys }
                    if (hasNewRemotePeer) {
                        val localPresence = tracker.live()[localReplica]
                        if (localPresence != null) {
                            broadcastPresence(
                                EphemeralMap.empty<PeerPresence>()
                                    .put(localReplica, localPresence, localClock),
                            )
                        }
                    }
                } catch (_: Exception) {
                    // Dropped or corrupted presence packets are silently ignored
                    // to avoid blocking document editing or sequence replication.
                }
            }
        }

        channelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            channelSeam.peers.collect {
                val localPresence = tracker.live()[localReplica]
                if (localPresence != null) {
                    broadcastPresence(
                        EphemeralMap.empty<PeerPresence>()
                            .put(localReplica, localPresence, localClock),
                    )
                }
            }
        }

        channelScope.launch {
            heartbeatLoop()
        }
    }

    private fun updatePresenceState() {
        presenceState.value = tracker.live()
    }

    /**
     * Set the local peer's cursor position. This triggers an immediate presence broadcast.
     *
     * @param index the zero-based Unicode caret position
     */
    public fun setCursor(index: Int, anchor: CaretAnchor? = null) {
        markActive()
        localClock++
        val current = tracker.live()[localReplica]
        val updated =
            if (current != null) {
                current.copy(
                    cursor = CursorPosition(index, anchor),
                    updatedAt = Clock.System.now().epochSeconds,
                )
            } else {
                PeerPresence(
                    peerId = localPeerId,
                    cursor = CursorPosition(index, anchor),
                    updatedAt = Clock.System.now().epochSeconds,
                )
            }
        val update = EphemeralMap.empty<PeerPresence>().put(localReplica, updated, localClock)
        tracker.received(update)
        updatePresenceState()
        broadcastPresence(update)
    }

    /**
     * Set the local peer's text selection range.
     *
     * @param start the zero-based start index (inclusive)
     * @param end the zero-based end index (exclusive)
     * @param startAnchor optional [CaretAnchor] pinning the selection start
     * @param endAnchor optional [CaretAnchor] pinning the selection end
     */
    public fun setSelection(
        start: Int,
        end: Int,
        startAnchor: CaretAnchor? = null,
        endAnchor: CaretAnchor? = null,
    ) {
        markActive()
        localClock++
        val current = tracker.live()[localReplica]
        val updated =
            if (current != null) {
                current.copy(
                    selection = SelectionRange(start, end, startAnchor, endAnchor),
                    updatedAt = Clock.System.now().epochSeconds,
                )
            } else {
                PeerPresence(
                    peerId = localPeerId,
                    cursor = CursorPosition(start, startAnchor),
                    selection = SelectionRange(start, end, startAnchor, endAnchor),
                    updatedAt = Clock.System.now().epochSeconds,
                )
            }
        val update = EphemeralMap.empty<PeerPresence>().put(localReplica, updated, localClock)
        tracker.received(update)
        updatePresenceState()
        broadcastPresence(update)
    }

    /** Clear the local peer's text selection. */
    public fun clearSelection() {
        val current = tracker.live()[localReplica]
        if (current != null && current.selection != null) {
            localClock++
            val updated =
                current.copy(
                    selection = null,
                    updatedAt = Clock.System.now().epochSeconds,
                )
            val update = EphemeralMap.empty<PeerPresence>().put(localReplica, updated, localClock)
            tracker.received(update)
            updatePresenceState()
            broadcastPresence(update)
        }
    }

    /**
     * Get the presence state of a specific peer.
     *
     * @param peerId the peer to look up
     * @return the peer's presence, or null if not present
     */
    public fun getPeerPresence(peerId: ReplicaId): PeerPresence? {
        return tracker.live()[peerId]
    }

    public fun getPeerPresence(peerId: String): PeerPresence? {
        return getPeerPresence(ReplicaId(peerId))
    }

    /** Get the presence states of all remote peers (excluding self). */
    public fun getRemotePeers(): Map<ReplicaId, PeerPresence> {
        return tracker.live().filterKeys { it != localReplica }
    }

    /** Get the list of all peer IDs currently present in this channel. */
    public fun getPeerIds(): List<ReplicaId> {
        return tracker.live().keys.toList()
    }

    /**
     * Remove the local peer's presence from the channel. Called when the peer disconnects or closes
     * the document.
     */
    public fun removeLocalPresence() {
        localClock++
        val leaveUpdate = EphemeralMap.empty<PeerPresence>().leave(localReplica, localClock)
        tracker.received(leaveUpdate)
        updatePresenceState()
        broadcastPresence(leaveUpdate)
    }

    /**
     * Mark the channel as active, resetting the heartbeat interval to the active (high-frequency)
     * rate.
     */
    public fun markActive() {
        heartbeatIntervalMs = ACTIVE_HEARTBEAT_MS
    }

    /** Close the presence channel and stop the heartbeat loop. */
    public fun close() {
        isActive = false
        removeLocalPresence()
        channelJob.cancel()
    }

    /** Broadcast a presence update to all connected peers. */
    private fun broadcastPresence(update: EphemeralMap<PeerPresence>) {
        val payload = LavaCbor.encodeToByteArray(serializer, update)
        channelScope.launch {
            runSuspendCatching {
                channelSeam.broadcast(payload)
            }
        }
    }

    // -- Adaptive heartbeat --

    private suspend fun heartbeatLoop() {
        while (isActive) {
            delay(heartbeatIntervalMs)
            val current = tracker.live()[localReplica]
            if (current != null) {
                localClock++
                val refreshed = current.copy(updatedAt = Clock.System.now().epochSeconds)
                val update =
                    EphemeralMap.empty<PeerPresence>().put(localReplica, refreshed, localClock)
                tracker.received(update)
                broadcastPresence(update)
            }
            updatePresenceState()
            // Ramp down to idle interval if no activity
            if (heartbeatIntervalMs == ACTIVE_HEARTBEAT_MS) {
                heartbeatIntervalMs = IDLE_HEARTBEAT_MS
            }
        }
    }

    public companion object {
        /** High-frequency heartbeat interval during active editing (100ms). */
        public const val ACTIVE_HEARTBEAT_MS: Long = 100L

        /** Battery-efficient idle heartbeat interval (15s). */
        public const val IDLE_HEARTBEAT_MS: Long = 15_000L

        /** Default TTL expiration interval for peer presence (45s). */
        public const val DEFAULT_TTL_MS: Long = 45_000L

        /**
         * Generate the channel key for a document's presence channel.
         *
         * @param docId the document identifier
         * @return the channel key in the format `"lava:doc:<docId>:presence"`
         */
        public fun channelKey(docId: DocId): String {
            return "lava:doc:${docId.value}:presence"
        }

        public fun channelKey(docId: String): String {
            return "lava:doc:$docId:presence"
        }
    }
}
