package io.github.ptitjes.lava.core.net

import kotlin.random.Random
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.Overflow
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

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data),
            availability = FabricAvailability.Available,
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val (sessionName, roomKey) =
            when (rendezvous) {
                is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
                is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
            }
        val hubKey = HubKey(sessionName, roomKey)
        val hub = globalMutex.withLock {
            hubs.getOrPut(hubKey) { VirtualMeshHub(hubKey) }
        }
        return hub.register(effectiveSelfId, policy)
    }

    private data class HubKey(val sessionName: String, val roomKey: String?)

    private class VirtualMeshHub(val key: HubKey) {
        val mutex = Mutex()
        val seams = mutableMapOf<PeerId, InMemoryMeshSeam>()

        suspend fun register(selfId: PeerId, policy: DeliveryPolicy): InMemoryMeshSeam =
            mutex.withLock {
                seams.entries.removeAll { it.value.closed }
                val existing = seams[selfId]
                if (existing != null && !existing.closed) {
                    existing.closed = true
                    existing.channel.close()
                }
                val newSeam = InMemoryMeshSeam(selfId, this, policy)
                seams[selfId] = newSeam
                updatePeerSets()
                newSeam
            }

        suspend fun unregister(seam: InMemoryMeshSeam) {
            mutex.withLock {
                if (seams[seam.selfId] === seam) {
                    seams.remove(seam.selfId)
                    updatePeerSets()
                }
            }
            globalMutex.withLock {
                if (seams.values.none { !it.closed }) {
                    hubs.remove(key)
                }
            }
        }

        private fun updatePeerSets() {
            val allPeers = seams.values.filter { !it.closed }.map { it.selfId }.toSet()
            for (seam in seams.values) {
                if (!seam.closed) {
                    seam.updatePeers(allPeers)
                }
            }
        }

        suspend fun dispatch(sender: PeerId, target: PeerId?, payload: ByteArray) {
            val targets = mutex.withLock {
                if (target == null) {
                    seams.filterKeys { it != sender }.values.toList()
                } else {
                    listOfNotNull(seams[target])
                }
            }
            if (target != null && targets.isEmpty()) {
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
        val channel =
            Channel<Swatch>(
                capacity = policy.capacity,
                onBufferOverflow =
                    when (policy.overflow) {
                        Overflow.SUSPEND -> kotlinx.coroutines.channels.BufferOverflow.SUSPEND
                        Overflow.DROP_OLDEST ->
                            kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
                        Overflow.DROP_LATEST,
                        Overflow.FAIL -> kotlinx.coroutines.channels.BufferOverflow.DROP_LATEST
                    },
            )
        private val _peers = MutableStateFlow(setOf(selfId))
        override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

        private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
        override val state: StateFlow<SeamState> = _state.asStateFlow()

        override val incoming: Flow<Swatch> = channel.receiveAsFlow()

        fun updatePeers(newPeers: Set<PeerId>) {
            _peers.value = newPeers
        }

        fun deliver(sender: PeerId, payload: ByteArray) {
            if (closed) return
            val swatch =
                Swatch(
                    sender = sender,
                    payload = payload,
                    sequence = ++seq,
                )
            channel.trySend(swatch)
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
                channel.close()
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
