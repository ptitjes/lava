package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.session.Room

/**
 * A [Seam] proxy backed by an admitted [Room] that preserves [us.tractat.kuilt.core.MuxSeam]
 * channels (`0x00` quilt, `0x01` presence) across priority election re-adoptions and preemptive
 * handoffs.
 *
 * When [attachRoom] is called with a newly adopted [Room], incoming frames from the new room are
 * seamlessly forwarded into the proxy's persistent [incoming] channel without closing the
 * [us.tractat.kuilt.core.MuxSeam].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class RoomChannelSeamProxy(
    public val fallbackSelfId: PeerId,
    private val scope: CoroutineScope,
    private val onControlMessage: ((sender: PeerId, payload: ByteArray) -> Boolean)? = null,
) : Seam {
    public constructor(rawSeam: Seam, scope: CoroutineScope) : this(rawSeam.selfId, scope, null)

    private val currentRoom = MutableStateFlow<Room?>(null)
    private val closedFlow = MutableStateFlow(false)
    private val _peers = MutableStateFlow<Set<PeerId>>(emptySet())
    private val _state = MutableStateFlow<SeamState>(SeamState.Weaving)
    private val _messagesSent = MutableStateFlow(0L)
    private val _messagesReceived = MutableStateFlow(0L)
    private val _inFlightSends = MutableStateFlow(0)
    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    private var forwardJob: Job? = null
    private var rosterJob: Job? = null

    public val messagesSent: StateFlow<Long> = _messagesSent.asStateFlow()
    public val messagesReceived: StateFlow<Long> = _messagesReceived.asStateFlow()
    private val isClosed = AtomicBoolean(false)

    override val selfId: PeerId
        get() = currentRoom.value?.selfId ?: fallbackSelfId

    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    override val state: StateFlow<SeamState> = _state.asStateFlow()

    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    override val maxPayloadBytes: Int? = null

    override val capability: StateFlow<TransportCapability> =
        MutableStateFlow(
            TransportCapability(
                roles = setOf(TransportRole.Data),
                availability = FabricAvailability.Available,
            ),
        )

    public fun attachRoom(room: Room) {
        if (isClosed.load()) return
        forwardJob?.cancel()
        rosterJob?.cancel()
        currentRoom.value = room
        _peers.value = room.roster.value.map { it.id }.toSet()
        _state.value = SeamState.Woven
        rosterJob = scope.launch {
            room.roster.collect { roster ->
                _peers.value = roster.map { it.id }.toSet()
            }
        }
        forwardJob = scope.launch {
            room.incoming.collect { frame ->
                if (onControlMessage?.invoke(frame.sender, frame.payload) == true) {
                    return@collect
                }
                _messagesReceived.update { it + 1L }
                incomingChannel.trySend(Swatch(sender = frame.sender, payload = frame.payload))
            }
        }
    }

    public fun detachRoom() {
        forwardJob?.cancel()
        rosterJob?.cancel()
        forwardJob = null
        rosterJob = null
        currentRoom.value = null
        _peers.value = emptySet()
        if (!isClosed.load()) {
            _state.value = SeamState.Weaving
        }
    }

    public suspend fun flush() {
        withTimeoutOrNull(500.milliseconds) {
            _inFlightSends.first { it == 0 }
        }
    }

    private suspend fun awaitActiveRoom(): Room {
        if (isClosed.load()) throw IllegalStateException("Seam is closed")
        return currentRoom.value
            ?: combine(currentRoom, closedFlow) { room, closed ->
                    if (closed) throw IllegalStateException("Seam is closed")
                    room
                }
                .first { it != null }!!
    }

    override suspend fun broadcast(payload: ByteArray) {
        val room = awaitActiveRoom()
        if (isClosed.load()) throw IllegalStateException("Seam is closed")
        _inFlightSends.update { it + 1 }
        try {
            runSuspendCatching { room.broadcast(payload) }
                .onSuccess { _messagesSent.update { it + 1L } }
        } finally {
            _inFlightSends.update { it - 1 }
        }
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        val room = awaitActiveRoom()
        if (isClosed.load()) throw IllegalStateException("Seam is closed")
        _inFlightSends.update { it + 1 }
        try {
            runSuspendCatching { room.sendTo(peer, payload) }
                .onSuccess { _messagesSent.update { it + 1L } }
        } finally {
            _inFlightSends.update { it - 1 }
        }
    }

    override suspend fun close(reason: CloseReason) {
        isClosed.store(true)
        closedFlow.value = true
        detachRoom()
        _state.value = SeamState.Torn(reason)
        incomingChannel.close()
    }
}
