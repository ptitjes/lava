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
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.coroutines.coroutineContext
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.EphemeralPersona
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.session.ActAs
import us.tractat.kuilt.session.LeaveReason
import us.tractat.kuilt.session.MembershipEvent
import us.tractat.kuilt.session.Room
import us.tractat.kuilt.session.SeamRoomFactory
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.session.admit.AdmissionPolicy
import us.tractat.kuilt.session.admit.HostAdmission
import us.tractat.kuilt.session.election.ElectionOutcome
import us.tractat.kuilt.session.election.LobbyTornException
import us.tractat.kuilt.session.election.NotElectedHostException

public fun interface ActAsProvider {
    public suspend fun resolve(): ActAs
}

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
public class LavaNetworkRoomManager(
    public val loom: Loom,
    public val peerId: String = "peer-default",
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val roomAdmissionPolicy: RoomAdmissionPolicy = RoomAdmissionPolicy.Open,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
    private val config: CoreConfig = CoreConfig(),
    private val actAsProvider: ActAsProvider = ActAsProvider { ActAs.Device },
    private val heartbeatConfig: AdaptiveHeartbeatConfig = AdaptiveHeartbeatConfig(),
    private val clock: () -> Instant = { Clock.System.now() },
) : NetworkRoomManager, AutoCloseable {

    @Inject
    public constructor(
        loom: Loom,
        peerId: String,
        deviceKeyStore: DeviceKeyStore,
        roomAdmissionPolicy: RoomAdmissionPolicy,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle,
        config: CoreConfig,
        actAsProvider: ActAsProvider,
    ) : this(
        loom = loom,
        peerId = peerId,
        deviceKeyStore = deviceKeyStore,
        roomAdmissionPolicy = roomAdmissionPolicy,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        config = config,
        actAsProvider = actAsProvider,
        heartbeatConfig = AdaptiveHeartbeatConfig(),
        clock = { Clock.System.now() },
    )

    public val replicaId: ReplicaId = ReplicaId(peerId)

    public val electionPriority: Int = config.electionPriority

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()

    init {
        lifecycle.registerCloseable { closeSuspending() }
    }

    private val roomJobs = AtomicReference<Map<String, Job>>(emptyMap())
    private val roomRuntimes = AtomicReference<Map<String, RoomRuntime>>(emptyMap())
    private val roomFlows = AtomicReference<Map<String, MutableStateFlow<Room?>>>(emptyMap())
    private val roomSessionExits =
        AtomicReference<Map<String, CompletableDeferred<Unit>>>(emptyMap())
    private val roomKeyFlows = AtomicReference<Map<String, MutableStateFlow<String?>>>(emptyMap())
    private val muxSeams = AtomicReference<Map<String, MuxSeam>>(emptyMap())
    private val channelRoomKeys = AtomicReference<Map<String, String>>(emptyMap())
    private val channelActAs = AtomicReference<Map<String, ActAs>>(emptyMap())

    private data class LivenessCheckEntry(val job: Job, val pendingDelay: Duration? = null)

    private val livenessController = AdaptiveHeartbeatController(heartbeatConfig)
    private val livenessCheckJobs = AtomicReference<Map<String, LivenessCheckEntry>>(emptyMap())
    private val livenessRestartHandlers = AtomicReference<Map<String, () -> Unit>>(emptyMap())

    private val _activeRoomsState = MutableStateFlow<Map<String, Room>>(emptyMap())
    override val activeRooms: StateFlow<Map<String, Room>> = _activeRoomsState.asStateFlow()

    private val _channelTraffic = MutableStateFlow<Map<String, ChannelTrafficStats>>(emptyMap())
    override val channelTraffic: StateFlow<Map<String, ChannelTrafficStats>> =
        _channelTraffic.asStateFlow()

    private val _channelLivenessModes = MutableStateFlow<Map<String, RoomLivenessMode>>(emptyMap())
    override val channelLivenessModes: StateFlow<Map<String, RoomLivenessMode>> =
        _channelLivenessModes.asStateFlow()

    private fun updateActiveRoomsState() {
        val mapped = roomFlows.load().mapNotNull { (k, v) -> v.value?.let { k to it } }.toMap()
        _activeRoomsState.value = mapped
    }

    override fun setChannelRoomKey(channelId: String, roomKey: String?) {
        var old: String? = null
        channelRoomKeys.update { current ->
            old = current[channelId]
            if (roomKey != null) current + (channelId to roomKey) else current - channelId
        }
        if (old != roomKey) {
            roomKeyFlows.load()[channelId]?.value = roomKey
            roomSessionExits.load()[channelId]?.complete(Unit)
        }
    }

    override fun recordChannelCollaborationActivity(channelId: String) {
        val roomFlow = roomFlows.load()[channelId] ?: return
        val activeRoom = roomFlow.value
        val hasRemotePeers = activeRoom != null && activeRoom.roster.value.isNotEmpty()
        val update =
            livenessController.recordActivity(
                channelId = channelId,
                now = clock(),
                hasRemotePeers = hasRemotePeers,
            )
        applyLivenessUpdate(channelId, update)
    }

    private fun applyLivenessUpdate(channelId: String, update: ChannelLivenessUpdate) {
        _channelLivenessModes.value = livenessController.allModes()
        val nextDelay = update.nextCheckDelay
        if (nextDelay == null) {
            cancelLivenessCheck(channelId)
        } else {
            ensureLivenessCheckScheduled(channelId, nextDelay)
        }
        if (update.shouldRestart) {
            triggerLivenessRestart(channelId)
        }
    }

    private fun triggerLivenessRestart(channelId: String) {
        livenessRestartHandlers.load()[channelId]?.invoke()
            ?: roomSessionExits.load()[channelId]?.complete(Unit)
    }

    private fun ensureLivenessCheckScheduled(channelId: String, initialDelay: Duration) {
        while (true) {
            val snapshot = livenessCheckJobs.load()
            val existing = snapshot[channelId]
            if (existing != null && existing.job.isActive) {
                val updated = existing.copy(pendingDelay = initialDelay)
                if (livenessCheckJobs.compareAndSet(snapshot, snapshot + (channelId to updated))) {
                    return
                }
                continue
            }
            val newJob =
                scope.launch(start = CoroutineStart.LAZY) {
                    runLivenessCheckLoop(channelId, initialDelay)
                }
            val entry = LivenessCheckEntry(job = newJob, pendingDelay = null)
            if (livenessCheckJobs.compareAndSet(snapshot, snapshot + (channelId to entry))) {
                newJob.start()
                return
            }
            newJob.cancel()
        }
    }

    private suspend fun runLivenessCheckLoop(channelId: String, initialDelay: Duration) {
        val self = coroutineContext[Job] ?: return
        var delayDuration: Duration? = initialDelay
        try {
            while (currentCoroutineContext().isActive && delayDuration != null) {
                delay(delayDuration)
                val activeRoom = roomFlows.load()[channelId]?.value
                val hasRemotePeers = activeRoom != null && activeRoom.roster.value.isNotEmpty()
                val nextUpdate =
                    livenessController.onScheduledCheck(
                        channelId = channelId,
                        now = clock(),
                        hasRemotePeers = hasRemotePeers,
                    )
                _channelLivenessModes.value = livenessController.allModes()
                if (nextUpdate.shouldRestart) {
                    triggerLivenessRestart(channelId)
                }
                delayDuration =
                    nextUpdate.nextCheckDelay ?: consumePendingLivenessDelay(channelId, self)
            }
        } finally {
            livenessCheckJobs.update { current ->
                if (current[channelId]?.job === self) current - channelId else current
            }
        }
    }

    private fun consumePendingLivenessDelay(channelId: String, self: Job): Duration? {
        while (true) {
            val snapshot = livenessCheckJobs.load()
            val entry = snapshot[channelId] ?: return null
            if (entry.job !== self) return null
            val pending = entry.pendingDelay
            if (pending != null) {
                val cleared = entry.copy(pendingDelay = null)
                if (livenessCheckJobs.compareAndSet(snapshot, snapshot + (channelId to cleared))) {
                    return pending
                }
            } else {
                if (livenessCheckJobs.compareAndSet(snapshot, snapshot - channelId)) {
                    return null
                }
            }
        }
    }

    private fun cancelLivenessCheck(channelId: String) {
        while (true) {
            val snapshot = livenessCheckJobs.load()
            val entry = snapshot[channelId] ?: return
            if (livenessCheckJobs.compareAndSet(snapshot, snapshot - channelId)) {
                entry.job.cancel()
                return
            }
        }
    }

    /**
     * Restarts active solo-host room sessions so newly available LAN transports can probe peers.
     */
    public fun restartSoloHostRooms() {
        for ((channelId, room) in activeRooms.value) {
            if (room.role.value == SessionRole.Host && room.roster.value.isEmpty()) {
                roomSessionExits.load()[channelId]?.complete(Unit)
            }
        }
    }

    private class RoomRuntime(
        val roomJob: Job,
        val proxy: RoomChannelSeamProxy,
    )

    private class SeamObservingLoom(
        private val delegate: Loom,
        private val onSeamWoven: (Seam) -> Unit,
    ) : Loom by delegate {
        override suspend fun weave(rendezvous: Rendezvous): Seam =
            delegate.weave(rendezvous).also(onSeamWoven)
    }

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
            channelActAs.update { it + (channelId to actAs) }
            if (roomKey != null) {
                channelRoomKeys.update { it + (channelId to roomKey) }
            }
        }
        val room = getOrCreateRoom(channelId)
        val muxSeam = getOrCreateMuxSeam(channelId)
        return RoomHandle(channelId = channelId, room = room, muxSeam = muxSeam)
    }

    override suspend fun getOrCreateRoom(channelId: String): Room =
        withContext(dispatcher) {
            val roomFlow = mutex.withLock {
                roomFlows.load()[channelId]
                    ?: MutableStateFlow<Room?>(null).also { flow ->
                        roomFlows.update { it + (channelId to flow) }
                        startRoomLifecycle(channelId, flow)
                    }
            }
            roomFlow.first { it != null }!!
        }

    override suspend fun getOrCreateMuxSeam(channelId: String): MuxSeam =
        withContext(dispatcher) {
            val existing = mutex.withLock { muxSeams.load()[channelId] }
            if (existing != null) return@withContext existing

            getOrCreateRoom(channelId)
            mutex.withLock { muxSeams.load()[channelId] }
                ?: throw kotlinx.coroutines.CancellationException("Room $channelId was closed")
        }

    override suspend fun closeRoom(channelId: String): Unit =
        withContext(dispatcher) {
            val resources = mutex.withLock {
                val j = roomJobs.load()[channelId]
                roomJobs.update { it - channelId }
                val rt = roomRuntimes.load()[channelId]
                roomRuntimes.update { it - channelId }
                val flow = roomFlows.load()[channelId]
                roomFlows.update { it - channelId }
                roomSessionExits.update { it - channelId }
                roomKeyFlows.update { it - channelId }
                val activeRoom = flow?.value
                val mux = muxSeams.load()[channelId]
                muxSeams.update { it - channelId }
                channelActAs.update { it - channelId }
                channelRoomKeys.update { it - channelId }
                _channelTraffic.update { it - channelId }
                cancelLivenessCheck(channelId)
                livenessRestartHandlers.update { it - channelId }
                livenessController.remove(channelId)
                _channelLivenessModes.value = livenessController.allModes()
                updateActiveRoomsState()
                ClosedRoomResources(j, rt, activeRoom, mux)
            }
            withContext(NonCancellable) {
                resources.activeRoom?.let { room ->
                    leaveRoomGracefully(room)
                }
                resources.job?.cancel()
                resources.muxSeam?.let { runSuspendCatching { it.closeBase() } }
                resources.job?.let { runSuspendCatching { it.cancelAndJoin() } }
                resources.runtime?.let { rt ->
                    runSuspendCatching { rt.proxy.close(CloseReason.Normal) }
                }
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
        val roomScope = CoroutineScope(scope.coroutineContext + roomJob)

        roomJobs.update { it + (channelId to roomJob) }

        val peerPriorities = AtomicReference<Map<PeerId, Int>>(emptyMap())
        val handoffTriggered = AtomicBoolean(false)
        val steppedDownForHandoff = AtomicBoolean(false)
        val fastReelectForHandoff = AtomicBoolean(false)
        val hostLivenessRestartForSession = AtomicBoolean(false)
        val joinerLivenessRestartForSession = AtomicBoolean(false)
        val hostRestartNoticeReceived = AtomicBoolean(false)
        val lostHostForSession = AtomicBoolean(false)
        val admissionFailedForSession = AtomicBoolean(false)
        val soloHostUnadmittedExitForSession = AtomicBoolean(false)
        val unadmittedPeerRejoinBackoffMs = AtomicLong(0L)
        var lastHandoffAt: TimeSource.Monotonic.ValueTimeMark? = null
        var currentSessionExit: CompletableDeferred<Unit>? = null
        val roomKeyFlow = MutableStateFlow(channelRoomKeys.load()[channelId])
        roomKeyFlows.update { it + (channelId to roomKeyFlow) }
        roomKeyFlow.value = channelRoomKeys.load()[channelId]

        val fixedActAs = channelActAs.load()[channelId]
        val initialFallbackId =
            if (fixedActAs is ActAs.Ephemeral) {
                PeerId("ephemeral-pending")
            } else {
                PeerId(peerId)
            }

        val proxy =
            RoomChannelSeamProxy(
                fallbackSelfId = initialFallbackId,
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
                                                    val activeProxy =
                                                        roomRuntimes.load()[channelId]?.proxy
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
                                    if (controlMsg.higherPriority >= electionPriority) {
                                        fastReelectForHandoff.store(true)
                                    }
                                    currentSessionExit?.complete(Unit)
                                }
                            }
                            is RoomControlMessage.HostRestartingForLiveness -> {
                                val currentRoom = roomFlow.value
                                if (
                                    currentRoom != null &&
                                        currentRoom.role.value == SessionRole.Joiner
                                ) {
                                    hostRestartNoticeReceived.store(true)
                                    joinerLivenessRestartForSession.store(true)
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
        roomRuntimes.update { it + (channelId to RoomRuntime(roomJob, proxy)) }
        muxSeams.update { it + (channelId to mux) }

        roomScope.launch {
            combine(proxy.messagesSent, proxy.messagesReceived) { sent, recv ->
                    ChannelTrafficStats(messagesSent = sent, messagesReceived = recv)
                }
                .collect { stats -> _channelTraffic.update { it + (channelId to stats) } }
        }

        roomScope.launch(start = CoroutineStart.UNDISPATCHED) {
            suspend fun runActiveRoomSession(
                room: Room,
                expectedRoomKey: String?,
                adoptedSeam: Seam? = null,
            ) {
                handoffTriggered.store(false)
                steppedDownForHandoff.store(false)
                fastReelectForHandoff.store(false)
                hostLivenessRestartForSession.store(false)
                joinerLivenessRestartForSession.store(false)
                hostRestartNoticeReceived.store(false)
                lostHostForSession.store(false)
                admissionFailedForSession.store(false)
                soloHostUnadmittedExitForSession.store(false)
                peerPriorities.store(emptyMap())
                val sessionExit = CompletableDeferred<Unit>()
                currentSessionExit = sessionExit
                roomSessionExits.update { it + (channelId to sessionExit) }
                val livenessRestartTriggered = AtomicBoolean(false)
                val livenessRestartHandler: () -> Unit = {
                    if (room.role.value == SessionRole.Host) {
                        if (
                            livenessRestartTriggered.compareAndSet(
                                expectedValue = false,
                                newValue = true,
                            )
                        ) {
                            roomScope.launch {
                                proxy.flush()
                                runSuspendCatching {
                                    room.broadcast(
                                        RoomControlMessage.encode(
                                            RoomControlMessage.HostRestartingForLiveness(
                                                electionPriority,
                                            ),
                                        ),
                                    )
                                }
                                delay(50.milliseconds)
                                hostLivenessRestartForSession.store(true)
                                sessionExit.complete(Unit)
                            }
                        }
                    } else {
                        joinerLivenessRestartForSession.store(true)
                        sessionExit.complete(Unit)
                    }
                }
                livenessRestartHandlers.update { it + (channelId to livenessRestartHandler) }
                if (channelRoomKeys.load()[channelId] != expectedRoomKey) {
                    sessionExit.complete(Unit)
                }
                try {
                    roomFlow.value = room
                    updateActiveRoomsState()
                    proxy.attachRoom(room)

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
                                    lostHostForSession.store(true)
                                    sessionExit.complete(Unit)
                                }
                                is MembershipEvent.AdmissionFailed -> {
                                    admissionFailedForSession.store(true)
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
                        var hadRemotePeers = false
                        room.roster.collect { roster ->
                            if (roster.isNotEmpty()) {
                                if (!hadRemotePeers) {
                                    hadRemotePeers = true
                                    val update =
                                        livenessController.onRemotePeerJoined(
                                            channelId = channelId,
                                            now = clock(),
                                        )
                                    applyLivenessUpdate(channelId, update)
                                }
                                runSuspendCatching {
                                    room.broadcast(
                                        RoomControlMessage.encode(
                                            RoomControlMessage.PriorityAnnouncement(
                                                electionPriority,
                                            ),
                                        ),
                                    )
                                }
                            } else {
                                hadRemotePeers = false
                            }
                        }
                    }

                    val soloHostRejoinJob =
                        if (
                            adoptedSeam != null &&
                                TransportRole.WifiLan in loom.capability().roles &&
                                electionPriority < PlatformPriority.DESKTOP
                        ) {
                            launch {
                                var sawRemoteUnadmitted = false
                                combine(room.roster, adoptedSeam.peers) { roster, seamPeers ->
                                        roster to seamPeers
                                    }
                                    .collectLatest { (roster, seamPeers) ->
                                        val remoteUnadmitted = seamPeers - room.selfId
                                        if (
                                            room.role.value != SessionRole.Host ||
                                                roster.isNotEmpty()
                                        ) {
                                            sawRemoteUnadmitted = false
                                            unadmittedPeerRejoinBackoffMs.store(0L)
                                            return@collectLatest
                                        }
                                        if (remoteUnadmitted.isEmpty()) {
                                            if (sawRemoteUnadmitted) {
                                                sawRemoteUnadmitted = false
                                                unadmittedPeerRejoinBackoffMs.store(0L)
                                            }
                                            return@collectLatest
                                        }
                                        sawRemoteUnadmitted = true
                                        val currentBackoff = unadmittedPeerRejoinBackoffMs.load()
                                        val baseDelay =
                                            if (currentBackoff > 0L) {
                                                currentBackoff.milliseconds
                                            } else {
                                                soloHostUnadmittedPeerGrace(
                                                    config.joinAttemptTimeoutMs,
                                                )
                                            }
                                        val minRemote = remoteUnadmitted.minByOrNull { it.value }
                                        val waitDuration =
                                            if (
                                                minRemote != null &&
                                                    room.selfId.value < minRemote.value
                                            ) {
                                                baseDelay * 2
                                            } else {
                                                baseDelay
                                            }
                                        delay(waitDuration)
                                        if (
                                            room.role.value == SessionRole.Host &&
                                                room.roster.value.isEmpty() &&
                                                (adoptedSeam.peers.value - room.selfId).isNotEmpty()
                                        ) {
                                            soloHostUnadmittedExitForSession.store(true)
                                            sessionExit.complete(Unit)
                                        }
                                    }
                            }
                        } else {
                            null
                        }

                    try {
                        sessionExit.await()
                    } finally {
                        eventsJob.cancel()
                        rosterAnnouncementJob.cancel()
                        soloHostRejoinJob?.cancel()
                    }
                } finally {
                    withContext(NonCancellable) {
                        livenessRestartHandlers.update { current ->
                            if (current[channelId] === livenessRestartHandler) {
                                current - channelId
                            } else {
                                current
                            }
                        }
                        proxy.flush()
                        proxy.detachRoom()
                        roomFlow.value = null
                        updateActiveRoomsState()
                        runSuspendCatching { room.leave(LeaveReason.Normal) }
                    }
                }
            }

            try {
                var justSteppedDown = false
                var justFastReelect = false
                var justHostLivenessRestart = false
                var justJoinerHostLivenessRestart = false
                var justLostHost = false
                var silentPeerBackoffMs: Long? = null
                var silentPeerBackoffCount = 0
                var failedAttemptBackoffMs = 0L
                var rapidHostLossCount = 0
                while (isActive) {
                    val rKey = roomKeyFlow.value
                    val pendingSilentBackoffMs = silentPeerBackoffMs
                    val preAttemptDelay =
                        when {
                            justSteppedDown || justJoinerHostLivenessRestart -> 150.milliseconds
                            pendingSilentBackoffMs != null -> pendingSilentBackoffMs.milliseconds
                            failedAttemptBackoffMs > 0L -> failedAttemptBackoffMs.milliseconds
                            else -> null
                        }
                    if (preAttemptDelay != null) {
                        val completed = runWithRoomKey(roomKeyFlow, rKey) { delay(preAttemptDelay) }
                        if (!completed) {
                            justSteppedDown = false
                            justFastReelect = false
                            justHostLivenessRestart = false
                            justJoinerHostLivenessRestart = false
                            justLostHost = false
                            silentPeerBackoffMs = null
                            silentPeerBackoffCount = 0
                            failedAttemptBackoffMs = 0L
                            rapidHostLossCount = 0
                            unadmittedPeerRejoinBackoffMs.store(0L)
                            continue
                        }
                    }
                    val pattern =
                        Pattern(
                            sessionName = sessionName,
                            maxPeers = 16,
                            roomKey = rKey,
                        )
                    val tag =
                        SessionTag(sessionName = sessionName, peerKey = sessionName, roomKey = rKey)

                    val resolvedActAs = fixedActAs ?: actAsProvider.resolve()
                    val isEphemeral = resolvedActAs is ActAs.Ephemeral
                    val effectiveMemberName = if (isEphemeral) null else peerId
                    val candidateTimeout = config.joinAttemptTimeoutMs.milliseconds
                    val skipInitialJoinForHostLiveness = justHostLivenessRestart
                    val joinTimeout =
                        when {
                            justSteppedDown || justJoinerHostLivenessRestart -> candidateTimeout
                            silentPeerBackoffMs != null ->
                                minOf(maxOf(candidateTimeout, 500.milliseconds), 1.seconds)
                            justFastReelect -> minOf(candidateTimeout, 100.milliseconds)
                            justLostHost ->
                                if (TransportRole.WifiLan in loom.capability().roles) {
                                    candidateTimeout
                                } else {
                                    minOf(candidateTimeout, 300.milliseconds)
                                }
                            else -> candidateTimeout
                        }
                    justSteppedDown = false
                    justFastReelect = false
                    justHostLivenessRestart = false
                    justJoinerHostLivenessRestart = false
                    justLostHost = false
                    silentPeerBackoffMs = null
                    fun createAttemptRoomFactory(targetLoom: Loom = loom): SeamRoomFactory =
                        SeamRoomFactory(
                            loom = targetLoom,
                            scope = roomScope,
                            clock = clock,
                            deviceKeyStore = deviceKeyStore,
                            actAs = { resolvedActAs },
                            deviceId = { if (isEphemeral) "" else peerId },
                            admitTimeout = joinTimeout,
                            heartbeatConfig = livenessController.heartbeatConfigFor(channelId),
                            instance = Random.nextBytes(8).toHexString(),
                        )

                    // 1. First, attempt to join an already-hosted active room
                    val joinRoomFactory = createAttemptRoomFactory()
                    var joinedRoom: Room? = null
                    var candidate: Room? = null
                    val joinCompleted =
                        if (skipInitialJoinForHostLiveness) {
                            true
                        } else {
                            runWithRoomKey(roomKeyFlow, rKey) {
                                try {
                                    val admittedRoom =
                                        withTimeoutOrNull(joinTimeout) {
                                            val activeCandidate =
                                                joinRoomFactory.join(
                                                    tag,
                                                    memberName = effectiveMemberName,
                                                )
                                            candidate = activeCandidate
                                            val firstEvent = CompletableDeferred<Boolean>()
                                            val job = launch {
                                                activeCandidate.events.collect { event ->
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
                                                activeCandidate.roster.first { it.isNotEmpty() }
                                                firstEvent.complete(true)
                                            }
                                            val success = firstEvent.await()
                                            job.cancel()
                                            rosterJob.cancel()
                                            if (success) activeCandidate else null
                                        }
                                    if (admittedRoom != null) {
                                        joinedRoom = admittedRoom
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    joinedRoom = null
                                } finally {
                                    val unjoinedCandidate = candidate
                                    if (joinedRoom == null && unjoinedCandidate != null) {
                                        withContext(NonCancellable) {
                                            runSuspendCatching {
                                                unjoinedCandidate.leave(LeaveReason.Normal)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                    if (!joinCompleted || roomKeyFlow.value != rKey) {
                        val staleJoined = joinedRoom
                        joinedRoom = null
                        if (staleJoined != null) {
                            withContext(NonCancellable) {
                                runSuspendCatching { staleJoined.leave(LeaveReason.Normal) }
                            }
                        }
                        silentPeerBackoffCount = 0
                        failedAttemptBackoffMs = 0L
                        rapidHostLossCount = 0
                        unadmittedPeerRejoinBackoffMs.store(0L)
                        continue
                    }

                    val activeJoined = joinedRoom
                    if (activeJoined != null) {
                        silentPeerBackoffCount = 0
                        failedAttemptBackoffMs = 0L
                        val sessionStartedAt = TimeSource.Monotonic.markNow()
                        runActiveRoomSession(activeJoined, rKey)
                        val sessionElapsed = sessionStartedAt.elapsedNow()
                        val steppedDown = steppedDownForHandoff.exchange(false)
                        val fastReelect = fastReelectForHandoff.exchange(false)
                        val hostLivenessRestart = hostLivenessRestartForSession.exchange(false)
                        val joinerLivenessRestart = joinerLivenessRestartForSession.exchange(false)
                        val gotHostRestartNotice = hostRestartNoticeReceived.exchange(false)
                        val livenessRestart = hostLivenessRestart || joinerLivenessRestart
                        val lostHost = lostHostForSession.exchange(false) && !livenessRestart
                        val admissionFailed = admissionFailedForSession.exchange(false)
                        val _ = soloHostUnadmittedExitForSession.exchange(false)
                        if (roomKeyFlow.value == rKey) {
                            justSteppedDown = steppedDown
                            justFastReelect = fastReelect
                            justHostLivenessRestart = hostLivenessRestart
                            justJoinerHostLivenessRestart = gotHostRestartNotice
                            justLostHost = lostHost
                            if (steppedDown || fastReelect || livenessRestart) {
                                rapidHostLossCount = 0
                                unadmittedPeerRejoinBackoffMs.store(0L)
                            } else if (admissionFailed) {
                                rapidHostLossCount = 0
                                failedAttemptBackoffMs =
                                    nextFailedAttemptBackoffMs(failedAttemptBackoffMs)
                            } else if (lostHost && sessionElapsed < STABLE_SESSION_THRESHOLD) {
                                rapidHostLossCount++
                                if (rapidHostLossCount >= 2) {
                                    failedAttemptBackoffMs =
                                        nextFailedAttemptBackoffMs(failedAttemptBackoffMs)
                                }
                            } else {
                                rapidHostLossCount = 0
                            }
                        } else {
                            rapidHostLossCount = 0
                            unadmittedPeerRejoinBackoffMs.store(0L)
                        }
                        continue
                    }

                    // 2. If no host exists, form room via electLobby
                    var wovenElectSeam: Seam? = null
                    val electRoomFactory =
                        createAttemptRoomFactory(
                            targetLoom = SeamObservingLoom(loom) { wovenElectSeam = it },
                        )
                    var adoptedRoom: Room? = null
                    val lobbyCompleted =
                        runWithRoomKey(roomKeyFlow, rKey) {
                            val lobby =
                                try {
                                    electRoomFactory.electLobby(
                                        pattern = pattern,
                                        priority = electionPriority,
                                    )
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    return@runWithRoomKey
                                }

                            try {
                                if (TransportRole.WifiLan in loom.capability().roles) {
                                    withTimeoutOrNull(600.milliseconds) {
                                        lobby.peers.first { it.size > 1 }
                                    }
                                }
                                delay(50.milliseconds)
                                if (lobby.peers.value.size > 1) {
                                    withTimeoutOrNull(1500.milliseconds) {
                                        combine(lobby.peers, lobby.priorities) { peers, priorities
                                                ->
                                                priorities.keys.containsAll(peers)
                                            }
                                            .first { it }
                                    }
                                }
                                val peersAfterSettle = lobby.peers.value
                                val prioritiesAfterSettle = lobby.priorities.value
                                if (
                                    peersAfterSettle.size > 1 &&
                                        !prioritiesAfterSettle.keys.containsAll(peersAfterSettle) &&
                                        silentPeerBackoffCount == 0
                                ) {
                                    val minPeer = peersAfterSettle.minByOrNull { it.value }
                                    silentPeerBackoffMs =
                                        if (lobby.selfId == minPeer) 150L else 450L
                                    silentPeerBackoffCount++
                                    return@runWithRoomKey
                                }
                                val hostAdmission =
                                    if (isEphemeral) {
                                        HostAdmission(
                                            policy = AdmissionPolicy.open(),
                                            revocations = RevocationList.inMemory(),
                                            personas =
                                                PersonaCache.inMemory(
                                                    bound = 1024,
                                                    keys = deviceKeyStore,
                                                ),
                                        )
                                    } else {
                                        roomAdmissionPolicy.createHostAdmission(channelId)
                                    }
                                var tryAsHost = lobby.host.value == lobby.selfId
                                while (isActive && adoptedRoom == null) {
                                    if (tryAsHost) {
                                        try {
                                            adoptedRoom =
                                                withTimeoutOrNull(
                                                    5000.milliseconds,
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
                                            tryAsHost = false
                                            yield()
                                            continue
                                        } catch (_: LobbyTornException) {
                                            break
                                        }
                                    } else {
                                        val outcome =
                                            withTimeoutOrNull(
                                                5000.milliseconds,
                                            ) {
                                                lobby.awaitRoom(memberName = effectiveMemberName)
                                            } ?: ElectionOutcome.Torn(CloseReason.Normal)
                                        when (outcome) {
                                            is ElectionOutcome.Adopted -> {
                                                adoptedRoom = outcome.room
                                            }
                                            is ElectionOutcome.BecameHost -> {
                                                tryAsHost = true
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
                                    withContext(NonCancellable) {
                                        runSuspendCatching { lobby.leave() }
                                    }
                                }
                            }
                        }

                    if (!lobbyCompleted || roomKeyFlow.value != rKey) {
                        val staleAdopted = adoptedRoom
                        adoptedRoom = null
                        if (staleAdopted != null) {
                            withContext(NonCancellable) {
                                runSuspendCatching { staleAdopted.leave(LeaveReason.Normal) }
                            }
                        }
                        silentPeerBackoffCount = 0
                        failedAttemptBackoffMs = 0L
                        rapidHostLossCount = 0
                        unadmittedPeerRejoinBackoffMs.store(0L)
                        continue
                    }

                    val activeAdopted = adoptedRoom
                    if (activeAdopted != null) {
                        silentPeerBackoffCount = 0
                        failedAttemptBackoffMs = 0L
                        val sessionStartedAt = TimeSource.Monotonic.markNow()
                        runActiveRoomSession(activeAdopted, rKey, wovenElectSeam)
                        val sessionElapsed = sessionStartedAt.elapsedNow()
                        val steppedDown = steppedDownForHandoff.exchange(false)
                        val fastReelect = fastReelectForHandoff.exchange(false)
                        val hostLivenessRestart = hostLivenessRestartForSession.exchange(false)
                        val joinerLivenessRestart = joinerLivenessRestartForSession.exchange(false)
                        val gotHostRestartNotice = hostRestartNoticeReceived.exchange(false)
                        val livenessRestart = hostLivenessRestart || joinerLivenessRestart
                        val lostHost = lostHostForSession.exchange(false) && !livenessRestart
                        val admissionFailed = admissionFailedForSession.exchange(false)
                        val soloHostUnadmittedExit =
                            soloHostUnadmittedExitForSession.exchange(false)
                        if (roomKeyFlow.value == rKey) {
                            justSteppedDown = steppedDown
                            justFastReelect = fastReelect
                            justHostLivenessRestart = hostLivenessRestart
                            justJoinerHostLivenessRestart = gotHostRestartNotice
                            justLostHost = lostHost
                            if (steppedDown || fastReelect || livenessRestart) {
                                rapidHostLossCount = 0
                                unadmittedPeerRejoinBackoffMs.store(0L)
                            } else if (soloHostUnadmittedExit) {
                                rapidHostLossCount = 0
                                unadmittedPeerRejoinBackoffMs.store(
                                    nextSoloHostRejoinBackoffMs(
                                        unadmittedPeerRejoinBackoffMs.load(),
                                        config.joinAttemptTimeoutMs,
                                    ),
                                )
                            } else if (admissionFailed) {
                                rapidHostLossCount = 0
                                failedAttemptBackoffMs =
                                    nextFailedAttemptBackoffMs(failedAttemptBackoffMs)
                            } else if (lostHost && sessionElapsed < STABLE_SESSION_THRESHOLD) {
                                rapidHostLossCount++
                                if (rapidHostLossCount >= 2) {
                                    failedAttemptBackoffMs =
                                        nextFailedAttemptBackoffMs(failedAttemptBackoffMs)
                                }
                            } else {
                                rapidHostLossCount = 0
                            }
                        } else {
                            rapidHostLossCount = 0
                            unadmittedPeerRejoinBackoffMs.store(0L)
                        }
                    } else if (silentPeerBackoffMs == null) {
                        failedAttemptBackoffMs = nextFailedAttemptBackoffMs(failedAttemptBackoffMs)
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
            val jobs = roomJobs.exchange(emptyMap()).values.toList()
            val muxes = muxSeams.exchange(emptyMap()).values.toList()
            val rts = roomRuntimes.exchange(emptyMap()).values.toList()
            val rooms = roomFlows.exchange(emptyMap()).values.mapNotNull { it.value }
            roomSessionExits.store(emptyMap())
            roomKeyFlows.store(emptyMap())
            channelActAs.store(emptyMap())
            channelRoomKeys.store(emptyMap())
            livenessRestartHandlers.store(emptyMap())
            livenessCheckJobs.exchange(emptyMap()).values.forEach { it.job.cancel() }
            livenessController.clear()
            _channelLivenessModes.value = emptyMap()
            updateActiveRoomsState()
            ClosedAllResources(jobs, muxes, rts, rooms)
        }
        withContext(NonCancellable) {
            withTimeoutOrNull(2.seconds) {
                // Leave while roomJobs (parents of SeamRoom scopes) are still active so control
                // frames flush.
                for (room in resources.rooms) {
                    leaveRoomGracefully(room)
                }
                for (job in resources.jobs) {
                    job.cancel()
                }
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

    private suspend fun leaveRoomGracefully(room: Room) {
        if (room.role.value == SessionRole.Host && room.roster.value.isNotEmpty()) {
            withTimeoutOrNull(250.milliseconds) {
                runSuspendCatching {
                    room.broadcast(
                        RoomControlMessage.encode(
                            RoomControlMessage.HostSteppingDown(higherPriority = -1),
                        ),
                    )
                }
            }
            delay(50.milliseconds)
        }
        withTimeoutOrNull(500.milliseconds) {
            runSuspendCatching { room.leave(LeaveReason.Normal) }
        }
    }

    private class ClosedAllResources(
        val jobs: List<Job>,
        val muxes: List<MuxSeam>,
        val runtimes: List<RoomRuntime>,
        val rooms: List<Room>,
    )

    override fun close() {
        val muxList = muxSeams.exchange(emptyMap()).values.toList()
        val runtimeList = roomRuntimes.exchange(emptyMap()).values.toList()
        val roomList = roomFlows.exchange(emptyMap()).values.mapNotNull { it.value }
        roomJobs.store(emptyMap())
        roomSessionExits.store(emptyMap())
        roomKeyFlows.store(emptyMap())
        channelActAs.store(emptyMap())
        channelRoomKeys.store(emptyMap())
        livenessRestartHandlers.store(emptyMap())
        livenessCheckJobs.exchange(emptyMap()).values.forEach { it.job.cancel() }
        livenessController.clear()
        _channelLivenessModes.value = emptyMap()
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
            cleanupScope.launch { runSuspendCatching { rt.proxy.close(CloseReason.Normal) } }
        }
    }

    private suspend fun runWithRoomKey(
        roomKeyFlow: StateFlow<String?>,
        expectedKey: String?,
        block: suspend CoroutineScope.() -> Unit,
    ): Boolean {
        if (roomKeyFlow.value != expectedKey) return false
        return coroutineScope {
            val workJob = launch(block = block)
            val keyWatcher =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    roomKeyFlow.first { it != expectedKey }
                    workJob.cancel()
                }
            try {
                workJob.join()
            } finally {
                keyWatcher.cancel()
            }
            !workJob.isCancelled && roomKeyFlow.value == expectedKey
        }
    }

    private companion object {
        const val MIN_SOLO_HOST_UNADMITTED_GRACE_MS = 300L
        const val MAX_SOLO_HOST_REJOIN_BACKOFF_MS = 30_000L
        val STABLE_SESSION_THRESHOLD = 1.seconds
        const val INITIAL_FAILED_ATTEMPT_BACKOFF_MS = 50L
        const val MAX_FAILED_ATTEMPT_BACKOFF_MS = 1_000L

        fun soloHostUnadmittedPeerGrace(joinAttemptTimeoutMs: Long) =
            maxOf(joinAttemptTimeoutMs, MIN_SOLO_HOST_UNADMITTED_GRACE_MS).milliseconds

        fun nextSoloHostRejoinBackoffMs(currentMs: Long, joinAttemptTimeoutMs: Long): Long {
            val baseMs = maxOf(joinAttemptTimeoutMs, MIN_SOLO_HOST_UNADMITTED_GRACE_MS)
            return minOf(maxOf(currentMs, baseMs) * 2L, MAX_SOLO_HOST_REJOIN_BACKOFF_MS)
        }

        fun nextFailedAttemptBackoffMs(currentMs: Long): Long =
            if (currentMs <= 0L) {
                INITIAL_FAILED_ATTEMPT_BACKOFF_MS
            } else {
                minOf(currentMs * 2L, MAX_FAILED_ATTEMPT_BACKOFF_MS)
            }
    }
}
