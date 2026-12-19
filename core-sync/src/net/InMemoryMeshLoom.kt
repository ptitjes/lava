package io.github.ptitjes.lava.core.net

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.update
import kotlin.random.Random
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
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
@OptIn(ExperimentalAtomicApi::class)
public class InMemoryMeshLoom(
    public val selfPeerId: PeerId = PeerId("mem-${Random.nextLong().toString(16)}"),
    private val policy: DeliveryPolicy = DeliveryPolicy.Reliable,
) : Loom, AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val ownedSeams = AtomicReference<List<InMemoryMeshSeam>>(emptyList())

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data),
            availability =
                if (closed.load()) FabricAvailability.Unavailable("InMemoryMeshLoom is closed")
                else FabricAvailability.Available,
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        check(!closed.load()) { "InMemoryMeshLoom is closed" }
        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val (sessionName, roomKey) =
            when (rendezvous) {
                is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
                is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
            }
        val hubKey = HubKey(sessionName, roomKey)
        val hub = getOrCreateHub(hubKey)
        val seam = hub.register(effectiveSelfId, policy)
        ownedSeams.update { current -> current.filter { !it.isClosed } + seam }
        if (closed.load()) {
            seam.closeNonSuspending(CloseReason.Normal)
            throw IllegalStateException("InMemoryMeshLoom is closed")
        }
        return seam
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        val toClose = ownedSeams.exchange(emptyList())
        for (seam in toClose) {
            seam.closeNonSuspending(CloseReason.Normal)
        }
    }

    private data class HubKey(val sessionName: String, val roomKey: String?)

    private class VirtualMeshHub(val key: HubKey) {
        private val seams = AtomicReference<Map<PeerId, InMemoryMeshSeam>>(emptyMap())

        fun register(selfId: PeerId, policy: DeliveryPolicy): InMemoryMeshSeam {
            val newSeam = InMemoryMeshSeam(selfId, this, policy)
            var displaced: InMemoryMeshSeam? = null
            var snapshot: Map<PeerId, InMemoryMeshSeam> = emptyMap()
            seams.update { current ->
                displaced = current[selfId]?.takeIf { !it.isClosed }
                val cleaned = current.filterValues { !it.isClosed && it !== displaced }
                val next = cleaned + (selfId to newSeam)
                snapshot = next
                next
            }
            displaced?.markTornLocalOnly(CloseReason.Normal)
            updatePeerSets(snapshot)
            return newSeam
        }

        fun unregister(seam: InMemoryMeshSeam) {
            var removed = false
            var snapshot: Map<PeerId, InMemoryMeshSeam> = emptyMap()
            seams.update { current ->
                if (current[seam.selfId] === seam) {
                    removed = true
                    val next = current - seam.selfId
                    snapshot = next
                    next
                } else {
                    snapshot = current
                    current
                }
            }
            if (removed) {
                updatePeerSets(snapshot)
            }
            if (snapshot.values.none { !it.isClosed }) {
                hubs.update { current ->
                    if (current[key] === this && seams.load().values.none { !it.isClosed }) {
                        current - key
                    } else {
                        current
                    }
                }
            }
        }

        private fun updatePeerSets(snapshot: Map<PeerId, InMemoryMeshSeam>) {
            val active = snapshot.values.filter { !it.isClosed }
            val allPeers = active.map { it.selfId }.toSet()
            for (seam in active) {
                seam.updatePeers(allPeers)
            }
        }

        fun dispatch(sender: PeerId, target: PeerId?, payload: ByteArray) {
            val snapshot = seams.load()
            val targets =
                if (target == null) {
                    snapshot.filterKeys { it != sender }.values.filter { !it.isClosed }
                } else {
                    listOfNotNull(snapshot[target]?.takeIf { !it.isClosed })
                }
            if (target != null && targets.isEmpty()) {
                throw PeerNotConnected(target)
            }
            for (dest in targets) {
                dest.deliver(sender, payload)
            }
        }

        fun closeAll() {
            val snapshot = seams.exchange(emptyMap())
            for (seam in snapshot.values) {
                seam.markTornLocalOnly(CloseReason.Normal)
            }
        }
    }

    private class InMemoryMeshSeam(
        override val selfId: PeerId,
        private val hub: VirtualMeshHub,
        private val policy: DeliveryPolicy,
    ) : Seam {
        private val closedFlag = AtomicBoolean(false)
        val isClosed: Boolean
            get() = closedFlag.load()

        private val seq = AtomicLong(0L)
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
            if (isClosed) return
            val swatch =
                Swatch(
                    sender = sender,
                    payload = payload,
                    sequence = seq.fetchAndIncrement() + 1L,
                )
            channel.trySend(swatch)
        }

        override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
            check(!isClosed) { "Seam is closed" }
            hub.dispatch(selfId, peer, payload)
        }

        override suspend fun broadcast(payload: ByteArray) {
            check(!isClosed) { "Seam is closed" }
            hub.dispatch(selfId, null, payload)
        }

        override suspend fun close(reason: CloseReason) {
            closeNonSuspending(reason)
        }

        fun markTornLocalOnly(reason: CloseReason) {
            if (closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
                _state.value = SeamState.Torn(reason)
                channel.close()
            }
        }

        fun closeNonSuspending(reason: CloseReason) {
            if (closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
                _state.value = SeamState.Torn(reason)
                channel.close()
                hub.unregister(this)
            }
        }
    }

    public companion object {
        private val hubs = AtomicReference<Map<HubKey, VirtualMeshHub>>(emptyMap())

        private fun getOrCreateHub(hubKey: HubKey): VirtualMeshHub {
            var resolved: VirtualMeshHub? = null
            hubs.update { current ->
                val existing = current[hubKey]
                if (existing != null) {
                    resolved = existing
                    current
                } else {
                    val created = VirtualMeshHub(hubKey)
                    resolved = created
                    current + (hubKey to created)
                }
            }
            return checkNotNull(resolved)
        }

        public fun reset() {
            val oldHubs = hubs.exchange(emptyMap())
            for (hub in oldHubs.values) {
                hub.closeAll()
            }
        }
    }
}
