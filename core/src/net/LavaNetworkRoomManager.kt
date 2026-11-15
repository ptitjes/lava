package io.github.ptitjes.lava.core.net

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.util.runSuspendCatching
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory

/**
 * Concrete implementation of [NetworkRoomManager].
 *
 * Manages [CompositeLoom] or direct [Loom] room lifecycles, deterministic `min(PeerId)` host/joiner
 * convergence, and entity-scoped [MuxSeam] creation for:
 * - User Channels (`lava:user:<userId>`)
 * - Root Channels (`lava:root:<rootId>`)
 * - Document Channels (`lava:doc:<docId>`)
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<NetworkRoomManager>())
@Inject
public class LavaNetworkRoomManager(
    public val loom: Loom,
    peerId: String = "peer-default",
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : NetworkRoomManager, AutoCloseable {

    public val peerId: ReplicaId = ReplicaId(peerId)

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    private val roomJobs = mutableMapOf<String, Job>()
    private val roomRuntimes = mutableMapOf<String, RoomRuntime>()
    private val roomFlows = mutableMapOf<String, MutableStateFlow<Room?>>()
    private val muxSeams = mutableMapOf<String, MuxSeam>()
    private val channelRoomKeys = mutableMapOf<String, String>()

    private val _activeRoomsState = MutableStateFlow<Map<String, Room>>(emptyMap())
    override val activeRooms: StateFlow<Map<String, Room>> = _activeRoomsState.asStateFlow()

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
    )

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

            val rKey = mutex.withLock { channelRoomKeys[channelId] }
            val pattern =
                Pattern(
                    sessionName = channelId,
                    maxPeers = 16,
                    roomKey = rKey,
                )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            mutex.withLock {
                muxSeams.getOrPut(channelId) {
                    MuxSeam(rawSeam, scope)
                }
            }
        }

    override suspend fun closeRoom(channelId: String): Unit =
        withContext(dispatcher) {
            val resources = mutex.withLock {
                val j = roomJobs.remove(channelId)
                val rt = roomRuntimes.remove(channelId)
                val flow = roomFlows.remove(channelId)
                val mux = muxSeams.remove(channelId)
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
            val pattern =
                Pattern(
                    sessionName = sessionName,
                    maxPeers = 16,
                    roomKey = null,
                )
            val rawSeam = loom.weave(Rendezvous.New(pattern))
            val seamView = NonClosingSeamView(rawSeam, roomScope)

            mutex.withLock {
                roomRuntimes[channelId] = RoomRuntime(roomJob, rawSeam, seamView)
            }

            var currentRoom: Room? = null
            var currentRole: String? = null

            val singleLoom =
                object : Loom {
                    override fun capability() = rawSeam.capability.value

                    override suspend fun weave(rendezvous: Rendezvous) = seamView.nextGeneration()
                }
            val roomFactory = SeamRoomFactory.systemClock(loom = singleLoom, scope = roomScope)

            try {
                rawSeam.peers.collect { peerSet ->
                    val sortedPeers = peerSet.toList().sortedBy { it.value }
                    val electedHost = sortedPeers.firstOrNull() ?: rawSeam.selfId
                    val targetRole = if (electedHost == rawSeam.selfId) "HOST" else "JOINER"

                    if (currentRoom == null || currentRole != targetRole) {
                        currentRoom?.let { prevRoom ->
                            roomFlow.value = null
                            seamView.deactivateCurrent()
                            runSuspendCatching { prevRoom.leave(LeaveReason.Normal) }
                        }
                        currentRole = targetRole

                        val room =
                            if (targetRole == "HOST") {
                                roomFactory.host(pattern = pattern, memberName = peerId.value)
                            } else {
                                val tag =
                                    LavaTag(
                                        sessionName = pattern.sessionName,
                                        peerKey = electedHost.value,
                                        roomKey = "",
                                    )
                                roomFactory.join(tag = tag, memberName = peerId.value)
                            }

                        currentRoom = room
                        roomFlow.value = room
                        updateActiveRoomsState()
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    seamView.shutdown()
                    currentRoom?.let { runSuspendCatching { it.leave(LeaveReason.Normal) } }
                    runSuspendCatching { rawSeam.close(CloseReason.Normal) }
                    roomJob.cancel()
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        for ((_, mux) in muxSeams) {
            scope.launch { runSuspendCatching { mux.closeBase() } }
        }
        for ((_, rt) in roomRuntimes) {
            rt.seamView.shutdown()
            scope.launch { runSuspendCatching { rt.rawSeam.close(CloseReason.Normal) } }
        }
        for ((_, flow) in roomFlows) {
            flow.value?.let { room ->
                scope.launch { runSuspendCatching { room.leave(LeaveReason.Normal) } }
            }
        }
        muxSeams.clear()
        roomRuntimes.clear()
        roomJobs.clear()
        roomFlows.clear()
        updateActiveRoomsState()
    }
}
