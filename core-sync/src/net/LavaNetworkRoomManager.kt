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
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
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
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.EphemeralPersona
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.liveness.HeartbeatConfig
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.session.election.ElectionOutcome
import us.tractat.kuilt.session.election.LobbyTornException
import us.tractat.kuilt.session.election.NotElectedHostException

/**
 * Concrete implementation of [NetworkRoomManager].
 *
 * Manages [Loom] room lifecycles, priority-weighted [SeamRoomFactory.electLobby] host election,
 * preemptive host handoff, and entity-scoped [MuxSeam] creation for:
 * - User Channels (`lava:user:<userId>`)
 * - Root Channels (`lava:root:<rootId>`)
 * - Ephemeral Channels (`lava:ephemeral:<channelId>`)
 * - Document Channels (`lava:doc:<docId>`)
 */
@OptIn(ExperimentalAtomicApi::class)
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<NetworkRoomManager>())
@Inject
public class LavaNetworkRoomManager(
    public val loom: Loom,
    public val peerId: String = "peer-default",
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val roomAdmissionPolicy: RoomAdmissionPolicy = RoomAdmissionPolicy.Open,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
    private val config: CoreConfig = CoreConfig(),
    private val actAsProvider: () -> ActAs = { ActAs.Device },
) : NetworkRoomManager, AutoCloseable {

    public val replicaId: ReplicaId = ReplicaId(peerId)

    public val electionPriority: Int = config.electionPriority

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    init {
        lifecycle.registerCloseable { closeSuspending() }
    }

    private val roomJobs = mutableMapOf<String, Job>()
    private val roomRuntimes = mutableMapOf<String, RoomRuntime>()
    private val roomFlows = mutableMapOf<String, MutableStateFlow<Room?>>()
    private val roomSessionExits = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val muxSeams = mutableMapOf<String, MuxSeam>()
    private val channelRoomKeys = mutableMapOf<String, String>()
    private val channelActAs = mutableMapOf<String, ActAs>()

    private val _activeRoomsState = MutableStateFlow<Map<String, Room>>(emptyMap())
    override val activeRooms: StateFlow<Map<String, Room>> = _activeRoomsState.asStateFlow()

    private val _channelTraffic = MutableStateFlow<Map<String, ChannelTrafficStats>>(emptyMap())
    override val channelTraffic: StateFlow<Map<String, ChannelTrafficStats>> =
        _channelTraffic.asStateFlow()

    private fun updateActiveRoomsState() {
        val mapped = roomFlows.mapNotNull { (k, v) -> v.value?.let { k to it } }.toMap()
        _activeRoomsState.value = mapped
    }

    override fun setChannelRoomKey(channelId: String, roomKey: String?) {
        val old =
            if (roomKey != null) {
                channelRoomKeys.put(channelId, roomKey)
            } else {
                channelRoomKeys.remove(channelId)
            }
        val shouldRestart = old != roomKey && roomSessionExits.containsKey(channelId)
        if (shouldRestart) {
            roomSessionExits[channelId]?.complete(Unit)
        }
    }

    private class RoomRuntime(
        val roomJob: Job,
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

    override suspend fun openEphemeralRoom(
        channelId: String,
        roomKey: String?,
        ephemeralPersona: EphemeralPersona?,
    ): RoomHandle {
        val persona = ephemeralPersona ?: EphemeralPersona.mint(Random.Default)
        val actAs = ActAs.Ephemeral(persona)
        mutex.withLock {
            channelActAs[channelId] = actAs
            if (roomKey != null) {
                channelRoomKeys[channelId] = roomKey
            }
        }
        val room = getOrCreateRoom(channelId)
        val muxSeam = getOrCreateMuxSeam(channelId)
        return RoomHandle(channelId = channelId, room = room, muxSeam = muxSeam)
    }

    override suspend fun getOrCreateRoom(channelId: String): Room =
        withContext(dispatcher) {
            val roomFlow = mutex.withLock {
                roomFlows[channelId]
                    ?: MutableStateFlow<Room?>(null).also { flow ->
                        roomFlows[channelId] = flow
                        startRoomLifecycle(channelId, flow)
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
                val activeRoom = flow?.value
                val mux = muxSeams.remove(channelId)
                channelActAs.remove(channelId)
                channelRoomKeys.remove(channelId)
                _channelTraffic.update { it - channelId }
                updateActiveRoomsState()
                ClosedRoomResources(j, rt, activeRoom, mux)
            }
            resources.activeRoom?.let { room ->
                runSuspendCatching { room.leave(LeaveReason.Normal) }
            }
            resources.muxSeam?.let { runSuspendCatching { it.closeBase() } }
            resources.job?.cancel()
            resources.runtime?.let { rt ->
                runSuspendCatching { rt.proxy.close(CloseReason.Normal) }
            }
        }

    private data class ClosedRoomResources(
        val job: Job?,
        val runtime: RoomRuntime?,
        val activeRoom: Room?,
        val muxSeam: MuxSeam?,
    )

    private data class SessionTag(
        override val sessionName: String,
        override val peerKey: String,
        override val roomKey: String? = null,
    ) : Tag

    private fun startRoomLifecycle(channelId: String, roomFlow: MutableStateFlow<Room?>) {
        val sessionName = channelId
        val roomJob = SupervisorJob(scope.coroutineContext[Job])
        @Suppress("ForbiddenUnconfinedDispatcher")
        val roomScope = CoroutineScope(scope.coroutineContext + Dispatchers.Unconfined + roomJob)

        roomJobs[channelId] = roomJob

        val peerPriorities = AtomicReference<Map<PeerId, Int>>(emptyMap())
        val handoffTriggered = AtomicBoolean(false)
        val steppedDownForHandoff = AtomicBoolean(false)
        var lastHandoffAt: TimeSource.Monotonic.ValueTimeMark? = null
        var currentSessionExit: CompletableDeferred<Unit>? = null

        val proxy =
            RoomChannelSeamProxy(
                fallbackSelfId = PeerId(peerId),
                scope = roomScope,
                onControlMessage = { sender: PeerId, payload: ByteArray ->
                    val controlMsg = RoomControlMessage.decode(payload)
                    if (controlMsg != null) {
                        when (controlMsg) {
                            is RoomControlMessage.PriorityAnnouncement -> {
                                peerPriorities.update { it + (sender to controlMsg.priority) }
                                val currentRoom = roomFlow.value
                                if (currentRoom != null) {
                                    val shouldStepDown = controlMsg.priority > electionPriority
                                    if (
                                        currentRoom.role.value == SessionRole.Host && shouldStepDown
                                    ) {
                                        if (
                                            handoffTriggered.compareAndSet(
                                                expectedValue = false,
                                                newValue = true,
                                            )
                                        ) {
                                            roomScope.launch {
                                                lastHandoffAt?.let { mark ->
                                                    val elapsed = mark.elapsedNow()
                                                    if (elapsed < 500.milliseconds) {
                                                        delay(500.milliseconds - elapsed)
                                                    }
                                                }
                                                delay(100.milliseconds)
                                                val activeRoom = roomFlow.value
                                                val targetPriority =
                                                    peerPriorities.load()[sender] ?: 0
                                                val peerStillPresent =
                                                    activeRoom != null &&
                                                        activeRoom === currentRoom &&
                                                        activeRoom.role.value == SessionRole.Host &&
                                                        activeRoom.roster.value.any {
                                                            it.id == sender
                                                        }
                                                val stillShouldStepDown =
                                                    targetPriority > electionPriority
                                                if (peerStillPresent && stillShouldStepDown) {
                                                    lastHandoffAt = TimeSource.Monotonic.markNow()
                                                    steppedDownForHandoff.store(true)
                                                    val activeProxy = roomRuntimes[channelId]?.proxy
                                                    activeProxy?.flush()
                                                    runSuspendCatching {
                                                        activeRoom.broadcast(
                                                            RoomControlMessage.encode(
                                                                RoomControlMessage.HostSteppingDown(
                                                                    targetPriority,
                                                                ),
                                                            ),
                                                        )
                                                    }
                                                    delay(50.milliseconds)
                                                    currentSessionExit?.complete(Unit)
                                                } else {
                                                    handoffTriggered.store(false)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            is RoomControlMessage.HostSteppingDown -> {
                                val currentRoom = roomFlow.value
                                if (
                                    currentRoom != null &&
                                        currentRoom.role.value == SessionRole.Joiner
                                ) {
                                    currentSessionExit?.complete(Unit)
                                }
                            }
                        }
                        true
                    } else {
                        false
                    }
                },
            )

        val mux = MuxSeam(proxy, scope)
        roomRuntimes[channelId] = RoomRuntime(roomJob, proxy)
        muxSeams[channelId] = mux

        roomScope.launch {
            combine(proxy.messagesSent, proxy.messagesReceived) { sent, recv ->
                    ChannelTrafficStats(messagesSent = sent, messagesReceived = recv)
                }
                .collect { stats -> _channelTraffic.update { it + (channelId to stats) } }
        }

        roomScope.launch(start = CoroutineStart.UNDISPATCHED) {
            suspend fun runActiveRoomSession(room: Room) {
                handoffTriggered.store(false)
                steppedDownForHandoff.store(false)
                peerPriorities.store(emptyMap())
                val sessionExit = CompletableDeferred<Unit>()
                currentSessionExit = sessionExit
                roomSessionExits[channelId] = sessionExit
                proxy.attachRoom(room)
                roomFlow.value = room
                updateActiveRoomsState()

                // Announce election priority to peers
                runSuspendCatching {
                    room.broadcast(
                        RoomControlMessage.encode(
                            RoomControlMessage.PriorityAnnouncement(electionPriority),
                        ),
                    )
                }

                val eventsJob = launch {
                    room.events.collect { event ->
                        when (event) {
                            is MembershipEvent.HostLost -> {
                                sessionExit.complete(Unit)
                            }
                            is MembershipEvent.AdmissionFailed -> {
                                sessionExit.complete(Unit)
                            }
                            is MembershipEvent.Joined,
                            is MembershipEvent.Readmitted,
                            is MembershipEvent.Resumed -> {
                                runSuspendCatching {
                                    room.broadcast(
                                        RoomControlMessage.encode(
                                            RoomControlMessage.PriorityAnnouncement(
                                                electionPriority,
                                            ),
                                        ),
                                    )
                                }
                            }
                            is MembershipEvent.Left -> {
                                peerPriorities.update { it - event.peerId }
                            }
                            else -> {}
                        }
                    }
                }

                val rosterAnnouncementJob = launch {
                    room.roster.collect { roster ->
                        if (roster.isNotEmpty()) {
                            runSuspendCatching {
                                room.broadcast(
                                    RoomControlMessage.encode(
                                        RoomControlMessage.PriorityAnnouncement(
                                            electionPriority,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }

                try {
                    sessionExit.await()
                } finally {
                    withContext(NonCancellable) {
                        proxy.flush()
                        eventsJob.cancel()
                        rosterAnnouncementJob.cancel()
                        proxy.detachRoom()
                        roomFlow.value = null
                        updateActiveRoomsState()
                        runSuspendCatching { room.leave(LeaveReason.Normal) }
                    }
                }
            }

            try {
                var justSteppedDown = false
                var silentPeerBackoff = false
                while (isActive) {
                    if (justSteppedDown) {
                        delay(150.milliseconds)
                    } else if (silentPeerBackoff) {
                        delay(Random.nextLong(50L, 150L).milliseconds)
                    }
                    val rKey = channelRoomKeys[channelId]
                    val customActAs = channelActAs[channelId]
                    val pattern =
                        Pattern(
                            sessionName = sessionName,
                            maxPeers = 16,
                            roomKey = rKey,
                        )
                    val tag =
                        SessionTag(sessionName = sessionName, peerKey = sessionName, roomKey = rKey)

                    val resolvedActAs = customActAs ?: actAsProvider()
                    val isEphemeral = resolvedActAs is ActAs.Ephemeral
                    val effectiveMemberName = if (isEphemeral) null else peerId
                    val candidateTimeout = config.joinAttemptTimeoutMs.milliseconds
                    val joinTimeout =
                        when {
                            justSteppedDown -> maxOf(candidateTimeout, 1.seconds)
                            silentPeerBackoff -> Random.nextLong(250L, 600L).milliseconds
                            else -> candidateTimeout
                        }
                    justSteppedDown = false
                    silentPeerBackoff = false
                    val roomFactory =
                        SeamRoomFactory.systemClock(
                            loom = loom,
                            scope = roomScope,
                            deviceKeyStore = deviceKeyStore,
                            actAs = { resolvedActAs },
                            deviceId = { if (isEphemeral) "" else peerId },
                            admitTimeout = joinTimeout,
                            heartbeatConfig =
                                HeartbeatConfig(
                                    interval = 500.milliseconds,
                                    timeout = 1500.milliseconds,
                                    reconnectWindow = 1500.milliseconds,
                                ),
                        )

                    // 1. First, attempt to join an already-hosted active room
                    var joinedRoom: Room? = null
                    try {
                        val candidate = roomFactory.join(tag, memberName = effectiveMemberName)
                        val admitted =
                            withTimeoutOrNull(joinTimeout) {
                                val firstEvent = CompletableDeferred<Boolean>()
                                val job = launch {
                                    candidate.events.collect { event ->
                                        when (event) {
                                            is MembershipEvent.Joined,
                                            is MembershipEvent.Resumed,
                                            is MembershipEvent.Readmitted ->
                                                firstEvent.complete(true)
                                            is MembershipEvent.AdmissionFailed,
                                            is MembershipEvent.HostLost ->
                                                firstEvent.complete(false)
                                            else -> {}
                                        }
                                    }
                                }
                                val rosterJob = launch {
                                    candidate.roster.first { it.isNotEmpty() }
                                    firstEvent.complete(true)
                                }
                                val success = firstEvent.await()
                                job.cancel()
                                rosterJob.cancel()
                                success
                            } ?: false
                        if (admitted) {
                            joinedRoom = candidate
                        } else {
                            runSuspendCatching { candidate.leave(LeaveReason.Normal) }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        joinedRoom = null
                    }

                    if (joinedRoom != null) {
                        runActiveRoomSession(joinedRoom)
                        justSteppedDown = steppedDownForHandoff.exchange(false)
                        continue
                    }

                    // 2. If no host exists, form room via electLobby
                    val lobby =
                        try {
                            roomFactory.electLobby(pattern = pattern, priority = electionPriority)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            delay(100.milliseconds)
                            continue
                        }
                    var adoptedRoom: Room? = null

                    try {
                        delay(50.milliseconds)
                        if (lobby.peers.value.size > 1) {
                            withTimeoutOrNull(300.milliseconds) {
                                combine(lobby.peers, lobby.priorities) { peers, priorities ->
                                        priorities.keys.containsAll(peers)
                                    }
                                    .first { it }
                            }
                        }
                        val peersAfterSettle = lobby.peers.value
                        val prioritiesAfterSettle = lobby.priorities.value
                        if (
                            peersAfterSettle.size > 1 &&
                                !prioritiesAfterSettle.keys.containsAll(peersAfterSettle)
                        ) {
                            silentPeerBackoff = true
                            continue
                        }
                        val hostAdmission = roomAdmissionPolicy.createHostAdmission(channelId)
                        while (isActive && adoptedRoom == null) {
                            if (lobby.host.value == lobby.selfId) {
                                try {
                                    adoptedRoom =
                                        withTimeoutOrNull(
                                            2.seconds,
                                        ) {
                                            lobby.start(
                                                memberName = effectiveMemberName,
                                                admission = hostAdmission,
                                            )
                                        }
                                    if (adoptedRoom == null) {
                                        break
                                    }
                                } catch (_: NotElectedHostException) {
                                    continue
                                } catch (_: LobbyTornException) {
                                    break
                                }
                            } else {
                                val outcome =
                                    withTimeoutOrNull(
                                        2.seconds,
                                    ) {
                                        lobby.awaitRoom(memberName = effectiveMemberName)
                                    } ?: ElectionOutcome.Torn(CloseReason.Normal)
                                when (outcome) {
                                    is ElectionOutcome.Adopted -> {
                                        adoptedRoom = outcome.room
                                    }
                                    is ElectionOutcome.BecameHost -> {
                                        continue
                                    }
                                    is ElectionOutcome.Torn -> {
                                        break
                                    }
                                }
                            }
                        }
                    } finally {
                        if (adoptedRoom == null) {
                            runSuspendCatching { lobby.leave() }
                        }
                    }

                    if (adoptedRoom != null) {
                        runActiveRoomSession(adoptedRoom)
                        justSteppedDown = steppedDownForHandoff.exchange(false)
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    proxy.detachRoom()
                    roomFlow.value = null
                    updateActiveRoomsState()
                    runSuspendCatching { proxy.close(CloseReason.Normal) }
                    roomJob.cancel()
                }
            }
        }
    }

    public suspend fun closeSuspending() {
        val resources = mutex.withLock {
            val jobs = roomJobs.values.toList()
            val muxes = muxSeams.values.toList()
            val rts = roomRuntimes.values.toList()
            muxSeams.clear()
            roomRuntimes.clear()
            roomJobs.clear()
            roomFlows.clear()
            channelActAs.clear()
            channelRoomKeys.clear()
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
                    runSuspendCatching { rt.proxy.close(CloseReason.Normal) }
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
        channelActAs.clear()
        channelRoomKeys.clear()
        updateActiveRoomsState()
        scope.cancel()
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        for (room in roomList) {
            cleanupScope.launch { runSuspendCatching { room.leave(LeaveReason.Normal) } }
        }
        for (mux in muxList) {
            cleanupScope.launch { runSuspendCatching { mux.closeBase() } }
        }
        for (rt in runtimeList) {
            cleanupScope.launch { runSuspendCatching { rt.proxy.close(CloseReason.Normal) } }
        }
    }
}
