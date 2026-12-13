@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.AdoptRole
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.HostAdmission

/**
 * Concrete implementation of [NetworkRoomManager].
 *
 * Manages [CompositeLoom] or direct [Loom] room lifecycles, deterministic `min(PeerId)` host/joiner
 * convergence, and entity-scoped [MuxSeam] creation for:
 * - User Channels (`lava:user:<userId>`)
 * - Root Channels (`lava:root:<rootId>`)
 * - Document Channels (`lava:doc:<docId>`)
 */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<NetworkRoomManager>())
@Inject
public class LavaNetworkRoomManager(
    public val loom: Loom,
    public val peerId: ReplicaId = ReplicaId("peer-default"),
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
) : NetworkRoomManager, AutoCloseable {

    init {
        lifecycle.registerCloseable { closeSuspending() }
    }

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val roomJobs = mutableMapOf<String, Job>()
    private val roomRuntimes = mutableMapOf<String, RoomRuntime>()
    private val roomFlows = mutableMapOf<String, MutableStateFlow<Room?>>()
    private val muxSeams = mutableMapOf<String, MuxSeam>()
    private val channelRoomKeys = mutableMapOf<String, String>()

    private val _activeRoomsState = MutableStateFlow<Map<String, Room>>(emptyMap())
    override val activeRooms: StateFlow<Map<String, Room>> = _activeRoomsState.asStateFlow()

    private val _channelTraffic = MutableStateFlow<Map<String, ChannelTrafficStats>>(emptyMap())
    override val channelTraffic: StateFlow<Map<String, ChannelTrafficStats>> =
        _channelTraffic.asStateFlow()

    private fun updateActiveRoomsState() {
        _activeRoomsState.value =
            roomFlows.mapNotNull { (k, v) -> v.value?.let { k to it } }.toMap()
    }

    override fun setChannelRoomKey(channelId: String, roomKey: String?) {
        if (roomKey != null) {
            channelRoomKeys[channelId] = roomKey
        } else {
            channelRoomKeys.remove(channelId)
        }
    }

    private class RoomRuntime(
        val roomJob: Job,
        val rawSeam: Seam,
        val seamView: NonClosingSeamView,
        val proxy: RoomChannelSeamProxy,
    )

    override suspend fun openUserRoom(userId: String, roomKey: String?): RoomHandle {
        val channelId = NetworkRoomManager.userChannelId(userId)
        if (roomKey != null) {
            setChannelRoomKey(channelId, roomKey)
        }
        val room = getOrCreateRoom(channelId)
        val muxSeam = getOrCreateMuxSeam(channelId)
        return RoomHandle(channelId = channelId, room = room, muxSeam = muxSeam)
    }

    override suspend fun openSharedRootRoom(rootId: RootId, roomKey: String?): RoomHandle {
        val channelId = NetworkRoomManager.rootChannelId(rootId)
        if (roomKey != null) {
            setChannelRoomKey(channelId, roomKey)
        }
        val room = getOrCreateRoom(channelId)
        val muxSeam = getOrCreateMuxSeam(channelId)
        return RoomHandle(channelId = channelId, room = room, muxSeam = muxSeam)
    }

    override suspend fun getOrCreateRoom(channelId: String): Room =
        withContext(dispatcher) {
            val roomFlow = mutex.withLock {
                roomFlows.getOrPut(channelId) {
                    MutableStateFlow<Room?>(null).also { flow ->
                        startRoomLifecycle(channelId, flow)
                    }
                }
            }
            roomFlow.first { it != null }!!
        }

    override suspend fun getOrCreateMuxSeam(channelId: String): MuxSeam =
        withContext(dispatcher) {
            val existing = mutex.withLock { muxSeams[channelId] }
            if (existing != null) return@withContext existing

            getOrCreateRoom(channelId)
            mutex.withLock { muxSeams[channelId] }
                ?: throw kotlinx.coroutines.CancellationException("Room $channelId was closed")
        }

    override suspend fun closeRoom(channelId: String): Unit =
        withContext(dispatcher) {
            val resources = mutex.withLock {
                val j = roomJobs.remove(channelId)
                val rt = roomRuntimes.remove(channelId)
                val flow = roomFlows.remove(channelId)
                val mux = muxSeams.remove(channelId)
                _channelTraffic.update { it - channelId }
                updateActiveRoomsState()
                ClosedRoomResources(j, rt, flow, mux)
            }
            resources.muxSeam?.let { runSuspendCatching { it.closeBase() } }
            resources.job?.cancel()
            resources.runtime?.let { rt ->
                rt.seamView.shutdown()
                runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
            }
            resources.roomFlow?.value?.let { room ->
                runSuspendCatching { room.leave(LeaveReason.Normal) }
            }
        }

    private data class ClosedRoomResources(
        val job: Job?,
        val runtime: RoomRuntime?,
        val roomFlow: MutableStateFlow<Room?>?,
        val muxSeam: MuxSeam?,
    )

    private fun startRoomLifecycle(channelId: String, roomFlow: MutableStateFlow<Room?>) {
        val sessionName = channelId
        val roomJob = SupervisorJob(scope.coroutineContext[Job])
        val roomScope = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined + roomJob)

        roomJobs[channelId] = roomJob

        roomScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val rKey = mutex.withLock { channelRoomKeys[channelId] }
            val pattern =
                Pattern(
                    sessionName = sessionName,
                    maxPeers = 16,
                    roomKey = rKey,
                )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam, roomScope)
            val proxy = RoomChannelSeamProxy(rawSeam, roomScope)

            mutex.withLock {
                roomRuntimes[channelId] = RoomRuntime(roomJob, rawSeam, seamView, proxy)
                muxSeams.getOrPut(channelId) { MuxSeam(proxy, scope) }
            }

            roomScope.launch {
                combine(proxy.messagesSent, proxy.messagesReceived) { sent, recv ->
                        ChannelTrafficStats(messagesSent = sent, messagesReceived = recv)
                    }
                    .collect { stats ->
                        _channelTraffic.update { it + (channelId to stats) }
                    }
            }

            var currentRoom: Room? = null
            var currentRole: SessionRole? = null
            var currentElectedHost: PeerId? = null
            var hostLostJob: Job? = null
            val readoptCounter = MutableStateFlow(0L)
            var lastReadoptCounter = -1L

            val roomFactory =
                SeamRoomFactory.systemClock(
                    loom = loom,
                    scope = roomScope,
                    deviceKeyStore = deviceKeyStore,
                )

            try {
                combine(rawSeam.peers, readoptCounter) { peerSet, counter -> peerSet to counter }
                    .collect { (peerSet, counter) ->
                        val sortedPeers = peerSet.toList().sortedBy { it.value }
                        val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                        val targetRole =
                            if (electedHost == rawSeam.selfId) SessionRole.Host
                            else SessionRole.Joiner
                        val adoptRole =
                            when (targetRole) {
                                SessionRole.Host ->
                                    AdoptRole.Host(
                                        admission =
                                            HostAdmission(
                                                policy = AdmissionPolicy.open(),
                                                revocations = RevocationList.inMemory(),
                                            ),
                                    )
                                SessionRole.Joiner -> AdoptRole.Joiner
                            }
                        val hostChanged =
                            targetRole == SessionRole.Joiner && currentElectedHost != electedHost
                        val forcedReadopt = counter != lastReadoptCounter && currentRoom != null

                        if (
                            currentRoom == null ||
                                currentRole != targetRole ||
                                hostChanged ||
                                forcedReadopt
                        ) {
                            lastReadoptCounter = counter
                            hostLostJob?.cancel()
                            currentRoom?.let { prevRoom ->
                                roomFlow.value = null
                                proxy.detachRoom()
                                seamView.deactivateCurrent()
                                runSuspendCatching { prevRoom.leave(LeaveReason.Normal) }
                            }
                            currentRole = targetRole
                            currentElectedHost = electedHost

                            val room =
                                roomFactory.adopt(
                                    seam = seamView.nextGeneration(),
                                    role = adoptRole,
                                    memberName = peerId.value,
                                    roomKey = rKey,
                                )

                            currentRoom = room
                            if (targetRole == SessionRole.Joiner) {
                                hostLostJob = roomScope.launch {
                                    room.events.collect { event ->
                                        if (event is MembershipEvent.HostLost) {
                                            readoptCounter.update { it + 1L }
                                        }
                                    }
                                }
                            }
                            proxy.attachRoom(room)
                            roomFlow.value = room
                            updateActiveRoomsState()
                        }
                    }
            } finally {
                hostLostJob?.cancel()
                withContext(NonCancellable) {
                    proxy.detachRoom()
                    seamView.shutdown()
                    currentRoom?.let { runSuspendCatching { it.leave(LeaveReason.Normal) } }
                    runSuspendCatching { rawSeam.close(CloseReason.Normal) }
                    roomJob.cancel()
                }
            }
        }
    }

    private suspend fun closeSuspending() {
        val resources = mutex.withLock {
            val jobs = roomJobs.values.toList()
            val muxes = muxSeams.values.toList()
            val rts = roomRuntimes.values.toList()
            muxSeams.clear()
            roomRuntimes.clear()
            roomJobs.clear()
            roomFlows.clear()
            updateActiveRoomsState()
            ClosedAllResources(jobs, muxes, rts)
        }
        withContext(NonCancellable) {
            withTimeoutOrNull(2.seconds) {
                for (mux in resources.muxes) {
                    runSuspendCatching { mux.closeBase() }
                }
                for (job in resources.jobs) {
                    job.cancelAndJoin()
                }
                for (rt in resources.runtimes) {
                    rt.seamView.shutdown()
                    runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) }
                }
            }
        }
        scope.cancel()
    }

    private class ClosedAllResources(
        val jobs: List<Job>,
        val muxes: List<MuxSeam>,
        val runtimes: List<RoomRuntime>,
    )

    override fun close() {
        val muxList = muxSeams.values.toList()
        val runtimeList = roomRuntimes.values.toList()
        val roomList = roomFlows.values.mapNotNull { it.value }
        muxSeams.clear()
        roomRuntimes.clear()
        roomJobs.clear()
        roomFlows.clear()
        updateActiveRoomsState()
        scope.cancel()
        val cleanupScope = CoroutineScope(SupervisorJob() + dispatcher)
        for (room in roomList) {
            cleanupScope.launch { runSuspendCatching { room.leave(LeaveReason.Normal) } }
        }
        for (mux in muxList) {
            cleanupScope.launch { runSuspendCatching { mux.closeBase() } }
        }
        for (rt in runtimeList) {
            rt.seamView.shutdown()
            cleanupScope.launch { runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) } }
        }
    }
}
