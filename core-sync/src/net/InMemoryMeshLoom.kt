package io.github.ptitjes.lava.core.net

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.update
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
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
        private class SeamSnapshot(
            val version: Long,
            val seams: Map<PeerId, InMemoryMeshSeam>,
        )

        private val state = AtomicReference(SeamSnapshot(0L, emptyMap()))

        fun register(selfId: PeerId, policy: DeliveryPolicy): InMemoryMeshSeam {
            val newSeam = InMemoryMeshSeam(selfId, this, policy)
            var displaced: InMemoryMeshSeam? = null
            state.update { current ->
                displaced = current.seams[selfId]?.takeIf { !it.isClosed }
                val cleaned = current.seams.filterValues { !it.isClosed && it !== displaced }
                SeamSnapshot(current.version + 1L, cleaned + (selfId to newSeam))
            }
            displaced?.markTornLocalOnly(CloseReason.Normal)
            publishPeerSets()
            return newSeam
        }

        fun unregister(seam: InMemoryMeshSeam) {
            var removed = false
            var emptyAfter = false
            state.update { current ->
                if (current.seams[seam.selfId] === seam) {
                    removed = true
                    val next = current.seams - seam.selfId
                    emptyAfter = next.values.none { !it.isClosed }
                    SeamSnapshot(current.version + 1L, next)
                } else {
                    removed = false
                    emptyAfter = current.seams.values.none { !it.isClosed }
                    current
                }
            }
            if (removed) {
                publishPeerSets()
            }
            if (emptyAfter) {
                hubs.update { current ->
                    if (current[key] === this && state.load().seams.values.none { !it.isClosed }) {
                        current - key
                    } else {
                        current
                    }
                }
            }
        }

        private fun publishPeerSets() {
            val snapshot = state.load()
            val active = snapshot.seams.values.filter { !it.isClosed }
            val allPeers = active.map { it.selfId }.toSet()
            for (seam in active) {
                seam.updatePeers(snapshot.version, allPeers)
            }
        }

        fun dispatch(sender: PeerId, target: PeerId?, payload: ByteArray) {
            val snapshot = state.load().seams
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
            var previous: SeamSnapshot? = null
            state.update { current ->
                previous = current
                SeamSnapshot(current.version + 1L, emptyMap())
            }
            val snapshot = previous?.seams.orEmpty()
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

        private class VersionedPeers(val version: Long, val peers: Set<PeerId>)

        private val peerState = MutableStateFlow(VersionedPeers(-1L, setOf(selfId)))
        @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
        override val peers: StateFlow<Set<PeerId>> =
            object : StateFlow<Set<PeerId>> {
                override val replayCache: List<Set<PeerId>>
                    get() = listOf(value)

                override val value: Set<PeerId>
                    get() = peerState.value.peers

                override suspend fun collect(collector: FlowCollector<Set<PeerId>>): Nothing {
                    var last: Set<PeerId>? = null
                    peerState.collect { entry ->
                        val next = entry.peers
                        if (next != last) {
                            last = next
                            collector.emit(next)
                        }
                    }
                }
            }

        private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
        override val state: StateFlow<SeamState> = _state.asStateFlow()

        override val incoming: Flow<Swatch> = channel.receiveAsFlow()

        fun updatePeers(version: Long, newPeers: Set<PeerId>) {
            peerState.update { current ->
                if (version > current.version) VersionedPeers(version, newPeers) else current
            }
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
