package io.github.ptitjes.lava.core.net

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PeerNotConnected
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole

/**
 * Symmetric in-memory mesh [Loom] for virtual multi-peer testing and local mesh simulations.
 *
 * Calling [weave] with [Rendezvous.New] or [Rendezvous.Existing] keyed by `(sessionName, roomKey)`
 * joins a shared virtual mesh [Seam] whose [peers] flow dynamically reflects all currently
 * connected peers as instances weave in and close.
 */
public class InMemoryMeshLoom(
    public val selfPeerId: PeerId = PeerId("mem-${Random.nextLong().toString(16)}"),
    private val policy: DeliveryPolicy = DeliveryPolicy.Reliable,
) : Loom {

    override fun capability(): TransportCapability = TransportCapability(
        roles = setOf(TransportRole.Discovery, TransportRole.Data),
        availability = FabricAvailability.Available,
    )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val (sessionName, roomKey) = when (rendezvous) {
            is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
            is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
        }
        val hubKey = HubKey(sessionName, roomKey)
        val hub = globalMutex.withLock {
            hubs.getOrPut(hubKey) { VirtualMeshHub(hubKey) }
        }
        return hub.register(selfPeerId, policy)
    }

    private data class HubKey(val sessionName: String, val roomKey: String?)

    private class VirtualMeshHub(val key: HubKey) {
        val mutex = Mutex()
        val seams = mutableMapOf<PeerId, InMemoryMeshSeam>()
        val pendingBroadcasts = mutableListOf<Pair<PeerId, ByteArray>>()

        suspend fun register(selfId: PeerId, policy: DeliveryPolicy): InMemoryMeshSeam = mutex.withLock {
            val existing = seams[selfId]
            if (existing != null && !existing.closed) {
                existing.closed = true
            }
            val newSeam = InMemoryMeshSeam(selfId, this, policy)
            seams[selfId] = newSeam
            updatePeerSets()

            val toDeliver = pendingBroadcasts.filter { it.first != selfId }
            pendingBroadcasts.removeAll(toDeliver.toSet())
            for ((sender, payload) in toDeliver) {
                newSeam.deliver(sender, payload)
            }
            newSeam
        }

        suspend fun unregister(seam: InMemoryMeshSeam) = mutex.withLock {
            if (seams[seam.selfId] === seam) {
                seams.remove(seam.selfId)
                updatePeerSets()
            }
        }

        private fun updatePeerSets() {
            val allPeers = seams.keys.toSet()
            for (seam in seams.values) {
                seam.updatePeers(allPeers)
            }
        }

        suspend fun dispatch(sender: PeerId, target: PeerId?, payload: ByteArray) {
            val isWildcard = target == null || target.value.isEmpty() || target.value == "null" || target.value == "*"
            val targets = mutex.withLock {
                val found = if (isWildcard) {
                    seams.filterKeys { it != sender }.values.toList()
                } else {
                    listOfNotNull(seams[target])
                }
                if (found.isEmpty() && isWildcard) {
                    pendingBroadcasts.add(sender to payload)
                }
                found
            }
            if (!isWildcard && targets.isEmpty()) {
                throw PeerNotConnected(target)
            }
            for (dest in targets) {
                dest.deliver(sender, payload)
            }
        }
    }

    private class InMemoryMeshSeam(
        override val selfId: PeerId,
        private val hub: VirtualMeshHub,
        private val policy: DeliveryPolicy,
    ) : Seam {
        private val mutex = Mutex()
        var closed: Boolean = false
        private var seq: Long = 0L
        private val _incoming = MutableSharedFlow<Swatch>(replay = 16, extraBufferCapacity = 2048, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val _peers = MutableStateFlow(setOf(selfId))
        override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

        private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
        override val state: StateFlow<SeamState> = _state.asStateFlow()

        override val incoming: Flow<Swatch> = _incoming.asSharedFlow()

        fun updatePeers(newPeers: Set<PeerId>) {
            _peers.value = newPeers
        }

        fun deliver(sender: PeerId, payload: ByteArray) {
            if (closed) return
            val swatch = Swatch(
                sender = sender,
                payload = payload,
                sequence = ++seq,
            )
            _incoming.tryEmit(swatch)
        }

        override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
            check(!closed) { "Seam is closed" }
            hub.dispatch(selfId, peer, payload)
        }

        override suspend fun broadcast(payload: ByteArray) {
            check(!closed) { "Seam is closed" }
            hub.dispatch(selfId, null, payload)
        }

        override suspend fun close(reason: CloseReason) {
            closeInternal(reason)
        }

        suspend fun closeInternal(reason: CloseReason) {
            val shouldClose = mutex.withLock {
                if (!closed) {
                    closed = true
                    true
                } else {
                    false
                }
            }
            if (shouldClose) {
                _state.value = SeamState.Torn(reason)
                hub.unregister(this)
            }
        }
    }

    public companion object {
        private val globalMutex = Mutex()
        private val hubs = mutableMapOf<HubKey, VirtualMeshHub>()

        public suspend fun reset() {
            globalMutex.withLock {
                hubs.clear()
            }
        }
    }
}
