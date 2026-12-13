package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.session.Room

/**
 * A [Seam] proxy backed by an admitted [Room] that preserves [us.tractat.kuilt.core.MuxSeam]
 * channels (`0x00` quilt, `0x01` presence) across `min(PeerId)` host-election re-adoptions.
 *
 * When [attachRoom] is called with a newly adopted [Room], incoming frames from the new room are
 * seamlessly forwarded into the proxy's persistent [incoming] channel without closing the
 * [us.tractat.kuilt.core.MuxSeam].
 */
public class RoomChannelSeamProxy(
    private val rawSeam: Seam,
    private val scope: CoroutineScope,
) : Seam {
    private val currentRoom = MutableStateFlow<Room?>(null)
    private val _peers = MutableStateFlow<Set<PeerId>>(emptySet())
    private val _messagesSent = MutableStateFlow(0L)
    private val _messagesReceived = MutableStateFlow(0L)
    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    private var forwardJob: Job? = null
    private var rosterJob: Job? = null

    public val messagesSent: StateFlow<Long> = _messagesSent.asStateFlow()
    public val messagesReceived: StateFlow<Long> = _messagesReceived.asStateFlow()
    private var isClosed = false

    override val selfId: PeerId
        get() = rawSeam.selfId

    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    override val state: StateFlow<SeamState>
        get() = rawSeam.state

    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    override val maxPayloadBytes: Int?
        get() = rawSeam.maxPayloadBytes

    override val capability: StateFlow<TransportCapability>
        get() = rawSeam.capability

    public fun attachRoom(room: Room) {
        if (isClosed) return
        forwardJob?.cancel()
        rosterJob?.cancel()
        currentRoom.value = room
        _peers.value = room.roster.value.map { it.id }.toSet()
        rosterJob = scope.launch {
            room.roster.collect { roster ->
                _peers.value = roster.map { it.id }.toSet()
            }
        }
        forwardJob = scope.launch {
            room.incoming.collect { frame ->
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
    }

    override suspend fun broadcast(payload: ByteArray) {
        if (isClosed) throw IllegalStateException("Seam is closed")
        val room = currentRoom.value ?: currentRoom.first { it != null }!!
        if (isClosed) throw IllegalStateException("Seam is closed")
        runSuspendCatching { room.broadcast(payload) }
            .onSuccess { _messagesSent.update { it + 1L } }
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        if (isClosed) throw IllegalStateException("Seam is closed")
        val room = currentRoom.value ?: currentRoom.first { it != null }!!
        if (isClosed) throw IllegalStateException("Seam is closed")
        runSuspendCatching { room.sendTo(peer, payload) }
            .onSuccess { _messagesSent.update { it + 1L } }
    }

    override suspend fun close(reason: CloseReason) {
        isClosed = true
        detachRoom()
        incomingChannel.close()
    }
}
