package io.github.ptitjes.lava.core.net

import de.infix.testBalloon.framework.core.testSuite
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.PlatformPriority
import io.github.ptitjes.lava.core.presence.LocalPresenceEvent
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.sync.CursorPosition
import io.github.ptitjes.lava.core.sync.PeerPresence
import io.github.ptitjes.lava.core.sync.RoomPresenceFrame
import io.github.ptitjes.lava.core.sync.RoomPresenceReplicator
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import io.github.ptitjes.lava.core.foundation.LavaCbor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.crdt.EphemeralMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.liveness.HeartbeatConfig
import us.tractat.kuilt.liveness.HeartbeatPartitionDetector
import us.tractat.kuilt.liveness.PartitionEvent
import us.tractat.kuilt.session.SessionRole
import us.tractat.kuilt.session.test.fakeRoomPair

private class SilentPeerSeam(
    override val selfId: PeerId,
    remoteId: PeerId,
) : Seam {
    private val _peers = MutableStateFlow(setOf(selfId, remoteId))
    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    private val _state = MutableStateFlow<SeamState>(SeamState.Woven)
    override val state: StateFlow<SeamState> = _state.asStateFlow()

    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    var sentPings: Int = 0
        private set

    fun emitInbound(from: PeerId, payload: ByteArray) {
        incomingChannel.trySend(Swatch(sender = from, payload = payload))
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        if (payload.decodeToString().startsWith(HeartbeatPartitionDetector.PING_PREFIX)) {
            sentPings++
        }
    }

    override suspend fun broadcast(payload: ByteArray) = Unit

    override suspend fun close(reason: CloseReason) {
        _state.value = SeamState.Torn(reason)
        incomingChannel.close()
    }
}

@OptIn(ExperimentalAtomicApi::class, ExperimentalCoroutinesApi::class)
val AdaptiveHeartbeatPolicyTest by testSuite {

    testSuite("AdaptiveHeartbeatConfig defaults and validation") {
        test("matches ADR-0003 idle and active heartbeat profiles.") {
            val cfg = AdaptiveHeartbeatConfig()
            assertEquals(15.seconds, cfg.idle.interval)
            assertEquals(45.seconds, cfg.idle.timeout)
            assertEquals(45.seconds, cfg.idle.reconnectWindow)
            assertEquals(1.seconds, cfg.active.interval)
            assertEquals(3.seconds, cfg.active.timeout)
            assertEquals(3.seconds, cfg.active.reconnectWindow)
            assertTrue(cfg.isAdaptive)
            assertFalse(cfg.restartOnModeSwitch)
            assertEquals(cfg.idle, cfg.configFor(RoomLivenessMode.Idle))
            assertEquals(cfg.active, cfg.configFor(RoomLivenessMode.Active))
        }

        test("rejects negative hysteresis and cooldown durations.") {
            assertFailsWith<IllegalArgumentException> {
                AdaptiveHeartbeatConfig(rampDownHysteresis = (-1).seconds)
            }
            assertFailsWith<IllegalArgumentException> {
                AdaptiveHeartbeatConfig(minModeSwitchCooldown = (-1).seconds)
            }
        }

        test("fixed config disables adaptive restarts.") {
            val fixedCfg = HeartbeatConfig(interval = 2.seconds, timeout = 6.seconds, reconnectWindow = 6.seconds)
            val cfg = AdaptiveHeartbeatConfig.fixed(fixedCfg)
            assertFalse(cfg.isAdaptive)
            val controller = AdaptiveHeartbeatController(cfg)
            val update = controller.recordActivity("ch", Instant.fromEpochMilliseconds(0), hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Idle, update.appliedMode)
            assertFalse(update.shouldRestart)
            assertNull(update.nextCheckDelay)
            assertEquals(fixedCfg, controller.heartbeatConfigFor("ch"))
        }
    }

    testSuite("AdaptiveHeartbeatController state machine") {
        test("ramps up immediately on multi-peer activity and respects ramp-down hysteresis.") {
            val cfg =
                AdaptiveHeartbeatConfig(
                    rampDownHysteresis = 30.seconds,
                    minModeSwitchCooldown = 10.seconds,
                    restartOnModeSwitch = true,
                )
            val controller = AdaptiveHeartbeatController(cfg)
            val t0 = Instant.fromEpochMilliseconds(0L)
            assertEquals(RoomLivenessMode.Idle, controller.modeFor("room-1"))
            assertEquals(cfg.idle, controller.heartbeatConfigFor("room-1"))

            // First activity transitions Idle -> Active immediately
            val rampUp = controller.recordActivity("room-1", t0, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Active, rampUp.appliedMode)
            assertTrue(rampUp.shouldRestart)
            assertEquals(30.seconds, rampUp.nextCheckDelay)
            assertEquals(cfg.active, controller.heartbeatConfigFor("room-1"))

            // Continued activity at t=20s stays Active without restart
            val sustained = controller.recordActivity("room-1", t0 + 20.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Active, sustained.appliedMode)
            assertFalse(sustained.shouldRestart)

            // Scheduled check at t=30s (only 10s since last activity) stays Active and reschedules for 20s
            val tooEarly = controller.onScheduledCheck("room-1", t0 + 30.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Active, tooEarly.appliedMode)
            assertFalse(tooEarly.shouldRestart)
            assertEquals(20.seconds, tooEarly.nextCheckDelay)

            // Scheduled check at t=50s (30s since last activity, 50s since last switch) ramps down to Idle
            val rampDown = controller.onScheduledCheck("room-1", t0 + 50.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Idle, rampDown.appliedMode)
            assertTrue(rampDown.shouldRestart)
            assertNull(rampDown.nextCheckDelay)
            assertEquals(cfg.idle, controller.heartbeatConfigFor("room-1"))
        }

        test("enforces cooldown to prevent rapid flapping and drops expired deferred ramp-up.") {
            val cfg =
                AdaptiveHeartbeatConfig(
                    rampDownHysteresis = 5.seconds,
                    minModeSwitchCooldown = 10.seconds,
                    restartOnModeSwitch = true,
                )
            val controller = AdaptiveHeartbeatController(cfg)
            val t0 = Instant.fromEpochMilliseconds(0L)

            // t=0: Idle -> Active
            assertTrue(controller.recordActivity("ch", t0, hasRemotePeers = true).shouldRestart)
            // t=10: Active -> Idle (hysteresis 10s >= 5s, cooldown 10s >= 10s)
            val down = controller.onScheduledCheck("ch", t0 + 10.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Idle, down.appliedMode)
            assertTrue(down.shouldRestart)

            // t=12: Activity arrives during cooldown (remaining = 8s) -> deferred, no immediate restart
            val deferred = controller.recordActivity("ch", t0 + 12.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Idle, deferred.appliedMode)
            assertFalse(deferred.shouldRestart)
            assertEquals(8.seconds, deferred.nextCheckDelay)

            // t=20: Cooldown expired, but last activity was at t=12 (8s ago >= 5s hysteresis) -> stays Idle!
            val expired = controller.onScheduledCheck("ch", t0 + 20.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Idle, expired.appliedMode)
            assertFalse(expired.shouldRestart)
            assertNull(expired.nextCheckDelay)

            // t=21: Sustained activity at t=21..t=31 ramps up once cooldown elapsed
            val again = controller.recordActivity("ch", t0 + 21.seconds, hasRemotePeers = true)
            assertEquals(RoomLivenessMode.Active, again.appliedMode)
            assertTrue(again.shouldRestart)
        }

        test("defers solo room restart until a remote peer joins within hysteresis.") {
            val cfg =
                AdaptiveHeartbeatConfig(
                    rampDownHysteresis = 30.seconds,
                    minModeSwitchCooldown = 10.seconds,
                    restartOnModeSwitch = true,
                )
            val controller = AdaptiveHeartbeatController(cfg)
            val t0 = Instant.fromEpochMilliseconds(0L)

            // Activity while solo does not restart or schedule timers
            val solo = controller.recordActivity("solo", t0, hasRemotePeers = false)
            assertEquals(RoomLivenessMode.Idle, solo.appliedMode)
            assertFalse(solo.shouldRestart)
            assertNull(solo.nextCheckDelay)

            // Peer joins 5s later (still within 30s hysteresis) -> ramps up immediately
            val joined = controller.onRemotePeerJoined("solo", t0 + 5.seconds)
            assertEquals(RoomLivenessMode.Active, joined.appliedMode)
            assertTrue(joined.shouldRestart)
            assertEquals(25.seconds, joined.nextCheckDelay)

            // If solo peer went idle and remote peer joins after hysteresis, stays Idle
            controller.remove("solo")
            controller.recordActivity("solo", t0, hasRemotePeers = false)
            val lateJoin = controller.onRemotePeerJoined("solo", t0 + 35.seconds)
            assertEquals(RoomLivenessMode.Idle, lateJoin.appliedMode)
            assertFalse(lateJoin.shouldRestart)
            assertNull(lateJoin.nextCheckDelay)
        }

        test("onRemotePeerJoined while already Active preserves the remaining hysteresis timer.") {
            val cfg =
                AdaptiveHeartbeatConfig(
                    rampDownHysteresis = 30.seconds,
                    minModeSwitchCooldown = 10.seconds,
                    restartOnModeSwitch = true,
                )
            val controller = AdaptiveHeartbeatController(cfg)
            val t0 = Instant.fromEpochMilliseconds(0L)
            assertTrue(controller.recordActivity("ch", t0, hasRemotePeers = true).shouldRestart)

            val reconnect = controller.onRemotePeerJoined("ch", t0 + 4.seconds)
            assertEquals(RoomLivenessMode.Active, reconnect.appliedMode)
            assertFalse(reconnect.shouldRestart)
            assertEquals(26.seconds, reconnect.nextCheckDelay)
        }

        test("drops Active mode quietly without restart when room becomes solo before idle check.") {
            val cfg =
                AdaptiveHeartbeatConfig(
                    rampDownHysteresis = 5.seconds,
                    minModeSwitchCooldown = 10.seconds,
                    restartOnModeSwitch = true,
                )
            val controller = AdaptiveHeartbeatController(cfg)
            val t0 = Instant.fromEpochMilliseconds(0L)
            assertTrue(controller.recordActivity("ch", t0, hasRemotePeers = true).shouldRestart)

            val dropped = controller.onScheduledCheck("ch", t0 + 10.seconds, hasRemotePeers = false)
            assertEquals(RoomLivenessMode.Idle, dropped.appliedMode)
            assertFalse(dropped.shouldRestart)
            assertNull(dropped.nextCheckDelay)
        }
    }

    testSuite("Kuilt HeartbeatPartitionDetector timing under ADR-0003 profiles") {
        test("idle profile tolerates 1.5s-4s pauses without false PeerUnresponsive or PeerLost.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remoteId = PeerId("peer-remote")
            val link = SilentPeerSeam(selfId, remoteId)
            val baseMs = 1_000_000L
            val detector =
                HeartbeatPartitionDetector(
                    link = link,
                    peerId = remoteId,
                    config = AdaptiveHeartbeatConfig.DEFAULT_IDLE,
                    clock = { Instant.fromEpochMilliseconds(baseMs + scheduler.currentTime) },
                )
            val events = mutableListOf<PartitionEvent>()
            val collectJob = scope.launch { detector.events.collect { events.add(it) } }
            detector.start(scope)
            try {
                // Observed incident silences (1667ms, 3655ms) and 4s quiet pause produce zero warnings
                scheduler.advanceTimeBy(1_667.milliseconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "1667ms silence must not trigger unresponsive under idle profile")

                scheduler.advanceTimeBy((3_655 - 1_667).milliseconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "3655ms silence must not trigger unresponsive under idle profile")

                scheduler.advanceTimeBy((4_000 - 3_655).milliseconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "4000ms silence must not trigger unresponsive under idle profile")

                // Even at 44s with no inbound frames, still healthy
                scheduler.advanceTimeBy(40.seconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "44s silence must not trigger unresponsive under 45s timeout")

                // Frame arrives at 44.5s resetting liveness
                link.emitInbound(remoteId, HeartbeatPartitionDetector.PONG_PREFIX.encodeToByteArray())
                scheduler.advanceTimeBy(1.seconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "inbound frame at 44.5s must keep peer healthy")

                // After 45s of true silence following last frame, detector finally reports Timeout
                scheduler.advanceTimeBy(45.seconds)
                scheduler.runCurrent()
                assertTrue(
                    events.any {
                        it is PartitionEvent.PeerUnresponsive &&
                            it.reason == PartitionEvent.Reason.Timeout
                    },
                    "Expected PeerUnresponsive(Timeout) after 45s silence, got $events",
                )
            } finally {
                val stopJob = scope.launch { detector.stop() }
                scheduler.runCurrent()
                stopJob.cancel()
                collectJob.cancel()
                scope.cancel()
                scheduler.runCurrent()
            }
        }

        test("active profile detects genuine silent disconnect within the 3s timeout window.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val selfId = PeerId("peer-self")
            val remoteId = PeerId("peer-remote")
            val link = SilentPeerSeam(selfId, remoteId)
            val baseMs = 1_000_000L
            val detector =
                HeartbeatPartitionDetector(
                    link = link,
                    peerId = remoteId,
                    config = AdaptiveHeartbeatConfig.DEFAULT_ACTIVE,
                    clock = { Instant.fromEpochMilliseconds(baseMs + scheduler.currentTime) },
                )
            val events = mutableListOf<PartitionEvent>()
            val collectJob = scope.launch { detector.events.collect { events.add(it) } }
            detector.start(scope)
            try {
                // Before 3s: still healthy
                scheduler.advanceTimeBy(2_500.milliseconds)
                scheduler.runCurrent()
                assertTrue(events.isEmpty(), "Should stay healthy before 3s active timeout, got $events")

                // At 3s: PeerUnresponsive(Timeout)
                scheduler.advanceTimeBy(500.milliseconds)
                scheduler.runCurrent()
                assertEquals(
                    1,
                    events.count {
                        it is PartitionEvent.PeerUnresponsive &&
                            it.reason == PartitionEvent.Reason.Timeout
                    },
                    "Expected PeerUnresponsive(Timeout) at 3s active timeout, got $events",
                )

                // After 3s reconnectWindow: PeerLost
                scheduler.advanceTimeBy(3.seconds)
                scheduler.runCurrent()
                assertEquals(
                    1,
                    events.count { it is PartitionEvent.PeerLost },
                    "Expected PeerLost after 3s active reconnectWindow, got $events",
                )
            } finally {
                val stopJob = scope.launch { detector.stop() }
                scheduler.runCurrent()
                stopJob.cancel()
                collectJob.cancel()
                scope.cancel()
                scheduler.runCurrent()
            }
        }
    }

    testSuite("LavaNetworkRoomManager adaptive mode lifecycle") {
        test("starts Idle, ramps to Active on multi-peer activity, preserves MuxSeam, and ramps back down.") {
            InMemoryMeshLoom.reset()
            val fastAdaptive =
                AdaptiveHeartbeatConfig(
                    idle = HeartbeatConfig(interval = 15.seconds, timeout = 45.seconds, reconnectWindow = 45.seconds),
                    active = HeartbeatConfig(interval = 1.seconds, timeout = 3.seconds, reconnectWindow = 3.seconds),
                    rampDownHysteresis = 250.milliseconds,
                    minModeSwitchCooldown = 100.milliseconds,
                    restartOnModeSwitch = true,
                )
            val mgrDesktop =
                LavaNetworkRoomManager(
                    loom = InMemoryMeshLoom(PeerId("peer-adaptive-desktop")),
                    peerId = "peer-adaptive-desktop",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config =
                        CoreConfig(
                            electionPriority = PlatformPriority.DESKTOP,
                            joinAttemptTimeoutMs = 100L,
                        ),
                    heartbeatConfig = fastAdaptive,
                )
            val mgrMobile =
                LavaNetworkRoomManager(
                    loom = InMemoryMeshLoom(PeerId("peer-adaptive-mobile")),
                    peerId = "peer-adaptive-mobile",
                    deviceKeyStore = InMemoryDeviceKeyStore(),
                    config =
                        CoreConfig(
                            electionPriority = PlatformPriority.MOBILE,
                            joinAttemptTimeoutMs = 100L,
                        ),
                    heartbeatConfig = fastAdaptive,
                )
            try {
                val roomKey = "adaptive-lifecycle-key"
                val handleDesktop = mgrDesktop.openUserRoom("alice-adaptive", roomKey)
                val channelId = handleDesktop.channelId
                val initialMuxDesktop = handleDesktop.muxSeam

                // Starts in Idle (absent from map defaults to Idle)
                assertEquals(
                    RoomLivenessMode.Idle,
                    mgrDesktop.channelLivenessModes.value[channelId] ?: RoomLivenessMode.Idle,
                )

                val handleMobile = mgrMobile.openUserRoom("alice-adaptive", roomKey)
                val initialMuxMobile = handleMobile.muxSeam
                until(5.seconds) {
                    mgrDesktop.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true &&
                        mgrMobile.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true
                }

                // Trigger collaboration activity on Joiner (Mobile)
                val initialMobileRoom = mgrMobile.activeRooms.value[channelId]
                mgrMobile.recordChannelCollaborationActivity(channelId)
                assertEquals(RoomLivenessMode.Active, mgrMobile.channelLivenessModes.value[channelId])

                // Wait for Mobile room session to swap onto a fresh SeamRoom with active config
                withClue("Mobile room swaps to a fresh SeamRoom with remote peer after Idle->Active") {
                    until(5.seconds) {
                        val current = mgrMobile.activeRooms.value[channelId]
                        current != null &&
                            current !== initialMobileRoom &&
                            current.roster.value.isNotEmpty()
                    }
                }
                assertSame(initialMuxMobile, mgrMobile.getOrCreateMuxSeam(channelId))
                assertSame(initialMuxDesktop, mgrDesktop.getOrCreateMuxSeam(channelId))
                assertEquals(SessionRole.Host, mgrDesktop.activeRooms.value[channelId]?.role?.value)

                // After hysteresis elapses with no further activity, Mobile ramps back down to Idle
                withClue("Mobile ramps back down to Idle after rampDownHysteresis") {
                    until(5.seconds) {
                        mgrMobile.channelLivenessModes.value[channelId] == RoomLivenessMode.Idle
                    }
                }
                withClue("Mobile reconnects to Desktop after Active->Idle") {
                    until(5.seconds) {
                        val current = mgrMobile.activeRooms.value[channelId]
                        current != null && current.roster.value.isNotEmpty()
                    }
                }
                assertSame(initialMuxMobile, mgrMobile.getOrCreateMuxSeam(channelId))
            } finally {
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
                InMemoryMeshLoom.reset()
            }
        }

        test("Host Idle->Active->Idle transition broadcasts restart without HostLost and ignores unknown channels.") {
            InMemoryMeshLoom.reset()
            val fastAdaptive =
                AdaptiveHeartbeatConfig(
                    idle = HeartbeatConfig(interval = 200.milliseconds, timeout = 1.seconds, reconnectWindow = 1.seconds),
                    active = HeartbeatConfig(interval = 50.milliseconds, timeout = 200.milliseconds, reconnectWindow = 200.milliseconds),
                    rampDownHysteresis = 400.milliseconds,
                    minModeSwitchCooldown = 100.milliseconds,
                    restartOnModeSwitch = true,
                )
            val mgrDesktop =
                LavaNetworkRoomManager(
                    loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-desk-host-adapt")),
                    peerId = "peer-desk-host-adapt",
                    config =
                        CoreConfig(
                            electionPriority = PlatformPriority.DESKTOP,
                            joinAttemptTimeoutMs = 100L,
                        ),
                    heartbeatConfig = fastAdaptive,
                )
            val mgrMobile =
                LavaNetworkRoomManager(
                    loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-mob-host-adapt")),
                    peerId = "peer-mob-host-adapt",
                    config =
                        CoreConfig(
                            electionPriority = PlatformPriority.MOBILE,
                            joinAttemptTimeoutMs = 100L,
                        ),
                    heartbeatConfig = fastAdaptive,
                )
            try {
                // Unknown/closed channel activity must not create a leaked entry
                mgrDesktop.recordChannelCollaborationActivity("lava:user:unknown-channel")
                assertEquals(emptyMap(), mgrDesktop.channelLivenessModes.value)

                val roomKey = "adaptive-host-restart-key"
                val handleDesktop = mgrDesktop.openUserRoom("alice-host-adapt", roomKey)
                val channelId = handleDesktop.channelId
                val initialMuxDesktop = handleDesktop.muxSeam
                val handleMobile = mgrMobile.openUserRoom("alice-host-adapt", roomKey)
                val initialMuxMobile = handleMobile.muxSeam
                until(5.seconds) {
                    mgrDesktop.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true &&
                        mgrMobile.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true &&
                        mgrDesktop.activeRooms.value[channelId]?.role?.value == SessionRole.Host
                }

                // Trigger collaboration activity on the HOST (Desktop) and track Joiner HostLost events
                val initialDesktopRoom = mgrDesktop.activeRooms.value[channelId]
                val mobileHostLostCount = AtomicInt(0)
                val observeJob =
                    CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
                        mgrMobile.activeRooms.value[channelId]?.events?.collect { event ->
                            if (event is us.tractat.kuilt.session.MembershipEvent.HostLost) {
                                val _ = mobileHostLostCount.fetchAndIncrement()
                            }
                        }
                    }
                try {
                    mgrDesktop.recordChannelCollaborationActivity(channelId)
                    assertEquals(RoomLivenessMode.Active, mgrDesktop.channelLivenessModes.value[channelId])

                    withClue("Desktop Host swaps to a fresh SeamRoom and stays connected with Mobile") {
                        until(5.seconds) {
                            val currentDesk = mgrDesktop.activeRooms.value[channelId]
                            val currentMob = mgrMobile.activeRooms.value[channelId]
                            currentDesk != null &&
                                currentDesk !== initialDesktopRoom &&
                                currentDesk.role.value == SessionRole.Host &&
                                currentDesk.roster.value.isNotEmpty() &&
                                currentMob != null &&
                                currentMob.roster.value.isNotEmpty()
                        }
                    }
                    assertEquals(0, mobileHostLostCount.load())
                    assertSame(initialMuxDesktop, mgrDesktop.getOrCreateMuxSeam(channelId))
                    assertSame(initialMuxMobile, mgrMobile.getOrCreateMuxSeam(channelId))

                    withClue("Desktop Host ramps back down to Idle and stays connected") {
                        until(5.seconds) {
                            mgrDesktop.channelLivenessModes.value[channelId] == RoomLivenessMode.Idle &&
                                mgrDesktop.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true &&
                                mgrMobile.activeRooms.value[channelId]?.roster?.value?.isNotEmpty() == true
                        }
                    }
                } finally {
                    observeJob.cancel()
                }
            } finally {
                mgrDesktop.closeSuspending()
                mgrMobile.closeSuspending()
                InMemoryMeshLoom.reset()
            }
        }
    }

    testSuite("RoomPresenceReplicator semantic collaboration activity signal") {
        test("fires on local edits and semantic remote cursor moves, ignoring initial resync and heartbeat-only frames.") {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val (roomA, roomB) = fakeRoomPair(PeerId("peer-sig-a"), PeerId("peer-sig-b"))
            val seamA = roomA.channel("presence")
            val seamB = roomB.channel("presence")
            val relayJob =
                scope.launch {
                    roomB.incoming.collect { frame ->
                        roomB.channelOrNull("presence")?.deliver(frame.sender, frame.payload)
                    }
                }
            val activityCount = AtomicInt(0)
            val localEvents = MutableSharedFlow<LocalPresenceEvent>(extraBufferCapacity = 16)
            val presenceService =
                mock<PresenceService>(MockMode.autofill) {
                    every { this@mock.localEvents } returns localEvents
                    every { currentLocalPresence() } calls { emptyMap() }
                }
            val repB =
                RoomPresenceReplicator(
                    localPeerId = ReplicaId("peer-sig-b"),
                    presenceSeam = seamB,
                    presenceService = presenceService,
                    scope = scope,
                    onCollaborationActivity = { val _ = activityCount.fetchAndIncrement() },
                )
            try {
                val docId = DocId("doc-sig")
                val remoteReplica = ReplicaId("peer-sig-a")

                suspend fun sendRemotePresence(cursorIndex: Int, clock: Long) {
                    val presence =
                        PeerPresence(
                            peerId = remoteReplica,
                            cursor = CursorPosition(index = cursorIndex),
                            updatedAt = clock,
                        )
                    val update = EphemeralMap.empty<PeerPresence>().put(remoteReplica, presence, clock)
                    val bytes = LavaCbor.encodeToByteArray(RoomPresenceFrame.serializer(), RoomPresenceFrame(docId, update))
                    seamA.broadcast(bytes)
                }

                // 1. Initial frame (prev == null, e.g. peer-join resync) must NOT trigger activity
                sendRemotePresence(cursorIndex = 5, clock = 100L)
                kotlinx.coroutines.delay(50.milliseconds)
                assertEquals(0, activityCount.load())

                // 2. Heartbeat-only frame (same cursor & selection, higher clock) must NOT trigger activity
                sendRemotePresence(cursorIndex = 5, clock = 200L)
                kotlinx.coroutines.delay(50.milliseconds)
                assertEquals(0, activityCount.load())

                // 3. Semantic remote cursor movement MUST trigger activity
                sendRemotePresence(cursorIndex = 12, clock = 300L)
                until(2.seconds) { activityCount.load() == 1 }

                // 4. Local presence update MUST trigger activity
                localEvents.emit(
                    LocalPresenceEvent.Updated(
                        docId = docId,
                        presence = PeerPresence(peerId = ReplicaId("peer-sig-b"), cursor = CursorPosition(index = 1)),
                    ),
                )
                until(2.seconds) { activityCount.load() == 2 }
            } finally {
                repB.close()
                relayJob.cancelAndJoin()
                scope.cancel()
            }
        }
    }
}
