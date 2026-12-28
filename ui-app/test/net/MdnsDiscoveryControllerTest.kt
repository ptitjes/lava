package io.github.ptitjes.lava.net

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler

private data class FakeAd(
    val peerId: String,
    val host: String = "192.168.1.10",
    val port: Int = 8443,
    val instanceId: String? = "inst-1",
)

@OptIn(ExperimentalCoroutinesApi::class)
private class FakeDiscoverySource(
    private val scheduler: TestCoroutineScheduler,
) : MdnsDiscoverySource<FakeAd> {
    val ads = MutableSharedFlow<FakeAd>(extraBufferCapacity = 16)
    val left = MutableSharedFlow<String>(extraBufferCapacity = 16)

    var discoveryStartCount = 0
    var discoveryStopCount = 0
    var departureStartCount = 0
    var departureStopCount = 0
    var activeDiscoveries = 0
    var activeDepartures = 0
    var maxConcurrentDiscoveries = 0
    var maxConcurrentDepartures = 0

    private var lockStartMs: Long? = null
    private var accumulatedLockMs: Long = 0L

    val totalActiveDurationMs: Long
        get() = accumulatedLockMs + (lockStartMs?.let { scheduler.currentTime - it } ?: 0L)

    private fun updateLockState() {
        val held = activeDiscoveries > 0 || activeDepartures > 0
        if (held && lockStartMs == null) {
            lockStartMs = scheduler.currentTime
        } else if (!held && lockStartMs != null) {
            accumulatedLockMs += scheduler.currentTime - lockStartMs!!
            lockStartMs = null
        }
    }

    override fun discoveries(): Flow<FakeAd> = callbackFlow {
        discoveryStartCount++
        activeDiscoveries++
        if (activeDiscoveries > maxConcurrentDiscoveries) {
            maxConcurrentDiscoveries = activeDiscoveries
        }
        updateLockState()
        val collector = launch { ads.collect { trySend(it) } }
        awaitClose {
            collector.cancel()
            activeDiscoveries--
            discoveryStopCount++
            updateLockState()
        }
    }

    override fun departures(): Flow<String> = callbackFlow {
        departureStartCount++
        activeDepartures++
        if (activeDepartures > maxConcurrentDepartures) {
            maxConcurrentDepartures = activeDepartures
        }
        updateLockState()
        val collector = launch { left.collect { trySend(it) } }
        awaitClose {
            collector.cancel()
            activeDepartures--
            departureStopCount++
            updateLockState()
        }
    }
}

private class RecordingListener : MdnsDiscoveryListener<FakeAd> {
    val discovered = mutableListOf<FakeAd>()
    val departed = mutableListOf<String>()

    override fun onDiscovered(ad: FakeAd) {
        discovered.add(ad)
    }

    override fun onPeerDeparted(peerId: String) {
        departed.add(peerId)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun createCoordinator(
    scheduler: TestCoroutineScheduler,
    source: FakeDiscoverySource,
    localNetworkAccess: MutableStateFlow<Boolean> = MutableStateFlow(true),
    discoveryEnabled: MutableStateFlow<Boolean> = MutableStateFlow(true),
    schedule: MdnsDiscoverySchedule = MdnsDiscoverySchedule(),
): MdnsDiscoveryCoordinator<FakeAd> =
    MdnsDiscoveryCoordinator(
        source = source,
        adPeerId = { it.peerId },
        adMatchesEndpoint = { ad, host, port, instanceId ->
            ad.host == host && ad.port == port && ad.instanceId == instanceId
        },
        localNetworkAccess = localNetworkAccess,
        discoveryEnabled = discoveryEnabled,
        schedule = schedule,
        dispatcher = StandardTestDispatcher(scheduler),
        timeSource = scheduler.timeSource,
    )

private fun TestCoroutineScheduler.advanceAndRun(duration: Duration) {
    advanceTimeBy(duration)
    runCurrent()
}

val MdnsDiscoveryControllerTest by testSuite {
    testSuite("Bounded idle discovery") {
        @OptIn(ExperimentalCoroutinesApi::class)
        test("bounds active discovery across bursts and stops growing monotonically during idle.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener = RecordingListener()
            try {
                // No seams registered -> no discovery starts.
                scheduler.advanceAndRun(1.minutes)
                assertEquals(0, source.discoveryStartCount)
                assertEquals(0, source.departureStartCount)
                assertEquals(0L, source.totalActiveDurationMs)

                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener)
                scheduler.runCurrent()

                // Burst #1 active: 0s -> 15s
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)
                assertTrue(coordinator.isDiscoveryActive.value)

                scheduler.advanceAndRun(15.seconds)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)
                assertFalse(coordinator.isDiscoveryActive.value)
                assertEquals(15_000L, source.totalActiveDurationMs)

                // Pause #1: 15s -> 45s (lock released)
                scheduler.advanceAndRun(29.seconds)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(15_000L, source.totalActiveDurationMs)

                scheduler.advanceAndRun(1.seconds)
                // Burst #2 starts at 45s
                assertEquals(1, source.activeDiscoveries)
                scheduler.advanceAndRun(15.seconds)
                // Pause #2 starts at 60s
                assertEquals(0, source.activeDiscoveries)
                assertEquals(30_000L, source.totalActiveDurationMs)

                // Pause #2: 60s -> 120s
                scheduler.advanceAndRun(60.seconds)
                // Burst #3 starts at 120s
                assertEquals(1, source.activeDiscoveries)
                scheduler.advanceAndRun(15.seconds)
                // Quiesced at 135s
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)
                assertEquals(45_000L, source.totalActiveDurationMs)

                // Untouched idle for 10 more minutes -> zero additional lock hold time.
                scheduler.advanceAndRun(10.minutes)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)
                assertEquals(3, source.discoveryStartCount)
                assertEquals(3, source.departureStartCount)
                assertEquals(45_000L, source.totalActiveDurationMs)
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("does not reset idle burst budget during brief seam churn for the same rendezvous.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener = RecordingListener()
            try {
                // Simulate LavaNetworkRoomManager leaving and re-weaving every 5s.
                repeat(40) { index ->
                    val seamId = "seam-$index"
                    coordinator.registerSeam(seamId, "lava:user:1", "k1", listener)
                    scheduler.advanceAndRun(5.seconds)
                    coordinator.unregisterSeam(seamId)
                    scheduler.advanceAndRun(50.milliseconds)
                }

                // Across 200s+ of churn, total active time never exceeds the 45s burst cap
                // (50ms no-seam gaps during bursts legitimately reduce held time below 45s).
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)
                val activeAfterChurn = source.totalActiveDurationMs
                assertTrue(activeAfterChurn in 1..45_000L, "expected <= 45000ms, got $activeAfterChurn")

                // Further idle churn stays quiesced with zero additional lock time.
                repeat(10) { index ->
                    val seamId = "seam-idle-$index"
                    coordinator.registerSeam(seamId, "lava:user:1", "k1", listener)
                    scheduler.advanceAndRun(5.seconds)
                    coordinator.unregisterSeam(seamId)
                    scheduler.advanceAndRun(50.milliseconds)
                }
                assertEquals(activeAfterChurn, source.totalActiveDurationMs)
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("rearms discovery when all seams are absent longer than the rearm cooldown.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener = RecordingListener()
            try {
                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener)
                scheduler.advanceAndRun(150.seconds)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(45_000L, source.totalActiveDurationMs)

                coordinator.unregisterSeam("seam-1")
                scheduler.advanceAndRun(10.seconds)

                coordinator.registerSeam("seam-2", "lava:user:1", "k1", listener)
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)
            } finally {
                coordinator.close()
            }
        }
    }

    testSuite("Connected session settling and reconnect") {
        @OptIn(ExperimentalCoroutinesApi::class)
        test("stops discovery after settle grace window once connected and wakes immediately on link loss.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener = RecordingListener()
            try {
                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener)
                scheduler.advanceAndRun(1.seconds)
                assertEquals(1, source.activeDiscoveries)

                // Peer connects at t = 1s -> settles after 10s grace at t = 11s.
                coordinator.onLinkStateChanged("seam-1", hasConnectedLink = true)
                scheduler.advanceAndRun(9.seconds)
                assertEquals(1, source.activeDiscoveries)

                scheduler.advanceAndRun(1.seconds)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)
                assertEquals(11_000L, source.totalActiveDurationMs)

                // Idle connected for 10 minutes -> lock stays released.
                scheduler.advanceAndRun(10.minutes)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(11_000L, source.totalActiveDurationMs)

                // Link drops -> discovery wakes immediately.
                coordinator.onLinkStateChanged("seam-1", hasConnectedLink = false)
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("wakes discovery for an unseen rendezvous even when quiesced or settled.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener = RecordingListener()
            try {
                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener)
                scheduler.advanceAndRun(150.seconds)
                assertEquals(0, source.activeDiscoveries)

                // Brand-new pairing session wakes discovery immediately.
                coordinator.registerSeam("pair-1", "lava:pair:abc", "pair-key", listener)
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)

                // Connect and settle, then open another unseen session.
                coordinator.onLinkStateChanged("pair-1", hasConnectedLink = true)
                scheduler.advanceAndRun(10.seconds)
                assertEquals(0, source.activeDiscoveries)

                coordinator.registerSeam("root-1", "lava:root:xyz", "root-key", listener)
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                scheduler.advanceAndRun(10.seconds)
                assertEquals(0, source.activeDiscoveries)
            } finally {
                coordinator.close()
            }
        }
    }

    testSuite("Foreground, screen-off, and permission gating") {
        @OptIn(ExperimentalCoroutinesApi::class)
        test("pauses immediately on background or screen-off and restarts cleanly on wake.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val discoveryEnabled = MutableStateFlow(true)
            val coordinator =
                createCoordinator(
                    scheduler,
                    source,
                    discoveryEnabled = discoveryEnabled,
                )
            val listener = RecordingListener()
            try {
                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener)
                scheduler.advanceAndRun(3.seconds)
                assertEquals(1, source.activeDiscoveries)
                assertEquals(3_000L, source.totalActiveDurationMs)

                // Background / screen-off pauses immediately.
                discoveryEnabled.value = false
                scheduler.runCurrent()
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)

                // Staying backgrounded holds zero lock time.
                scheduler.advanceAndRun(10.minutes)
                assertEquals(3_000L, source.totalActiveDurationMs)

                // Foreground / screen-on wakes immediately with a fresh burst budget.
                discoveryEnabled.value = true
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)
                scheduler.advanceAndRun(15.seconds)
                assertEquals(0, source.activeDiscoveries)
                assertEquals(18_000L, source.totalActiveDurationMs)
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("stays stopped when local network access is denied and clears cached ads.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val localNetworkAccess = MutableStateFlow(true)
            val coordinator =
                createCoordinator(
                    scheduler,
                    source,
                    localNetworkAccess = localNetworkAccess,
                )
            val listener1 = RecordingListener()
            val listener2 = RecordingListener()
            try {
                coordinator.registerSeam("seam-1", "lava:user:1", "k1", listener1)
                scheduler.runCurrent()
                val ad = FakeAd(peerId = "desktop-1")
                source.ads.tryEmit(ad)
                scheduler.runCurrent()
                assertEquals(listOf(ad), listener1.discovered)

                localNetworkAccess.value = false
                scheduler.runCurrent()
                assertEquals(0, source.activeDiscoveries)
                assertEquals(0, source.activeDepartures)

                // Cached ad was cleared when permission dropped.
                coordinator.registerSeam("seam-2", "lava:user:1", "k1", listener2)
                scheduler.runCurrent()
                assertTrue(listener2.discovered.isEmpty())

                localNetworkAccess.value = true
                scheduler.runCurrent()
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)
            } finally {
                coordinator.close()
            }
        }
    }

    testSuite("Shared fan-out, cache, and departures") {
        @OptIn(ExperimentalCoroutinesApi::class)
        test("shares one discoveries and one departures registration across multiple seams.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener1 = RecordingListener()
            val listener2 = RecordingListener()
            val listener3 = RecordingListener()
            try {
                coordinator.registerSeam("s1", "lava:user:1", "k1", listener1)
                coordinator.registerSeam("s2", "lava:root:1", "k2", listener2)
                scheduler.runCurrent()

                assertEquals(1, source.maxConcurrentDiscoveries)
                assertEquals(1, source.maxConcurrentDepartures)
                assertEquals(1, source.activeDiscoveries)
                assertEquals(1, source.activeDepartures)

                val ad = FakeAd(peerId = "desktop-1")
                source.ads.tryEmit(ad)
                scheduler.runCurrent()
                assertEquals(listOf(ad), listener1.discovered)
                assertEquals(listOf(ad), listener2.discovered)

                // Wait until quiesced; registering a new seam replays cached ad without waking NSD.
                scheduler.advanceAndRun(150.seconds)
                assertEquals(0, source.activeDiscoveries)
                val startsBefore = source.discoveryStartCount

                coordinator.registerSeam("s3", "lava:user:1", "k1", listener3)
                scheduler.runCurrent()
                assertEquals(listOf(ad), listener3.discovered)
                assertEquals(startsBefore, source.discoveryStartCount)
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("forwards departures, removes departed peers from cache, and evicts matching endpoints only.") {
            val scheduler = TestCoroutineScheduler()
            val source = FakeDiscoverySource(scheduler)
            val coordinator = createCoordinator(scheduler, source)
            val listener1 = RecordingListener()
            val listener2 = RecordingListener()
            val listener3 = RecordingListener()
            try {
                coordinator.registerSeam("s1", "lava:user:1", "k1", listener1)
                scheduler.runCurrent()

                val peerA = FakeAd(peerId = "peer-a", host = "192.168.1.2", port = 9001, instanceId = "i1")
                val peerB = FakeAd(peerId = "peer-b", host = "192.168.1.3", port = 9002, instanceId = "i2")
                source.ads.tryEmit(peerA)
                source.ads.tryEmit(peerB)
                scheduler.runCurrent()

                // Departure removes peer-a from cache and notifies active seam.
                source.left.tryEmit("peer-a")
                scheduler.runCurrent()
                assertEquals(listOf("peer-a"), listener1.departed)

                // Evicting non-matching instance keeps peer-b cached.
                coordinator.evictEndpoint("peer-b", "192.168.1.3", 9002, "wrong-inst")
                coordinator.registerSeam("s2", "lava:user:1", "k1", listener2)
                scheduler.runCurrent()
                assertEquals(listOf(peerB), listener2.discovered)

                // Evicting matching endpoint removes peer-b from cache without waking discovery.
                scheduler.advanceAndRun(150.seconds)
                val startsBefore = source.discoveryStartCount
                coordinator.evictEndpoint("peer-b", "192.168.1.3", 9002, "i2")
                scheduler.runCurrent()
                assertEquals(startsBefore, source.discoveryStartCount)

                coordinator.registerSeam("s3", "lava:user:1", "k1", listener3)
                scheduler.runCurrent()
                assertTrue(listener3.discovered.isEmpty())
            } finally {
                coordinator.close()
            }
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        test("tears down sibling departures subscription immediately if discoveries fails.") {
            val scheduler = TestCoroutineScheduler()
            val dispatcher = StandardTestDispatcher(scheduler)
            var activeDepartures = 0
            val failingSource =
                object : MdnsDiscoverySource<FakeAd> {
                    override fun discoveries(): Flow<FakeAd> = flow {
                        throw IllegalStateException("onStartDiscoveryFailed")
                    }

                    override fun departures(): Flow<String> = callbackFlow {
                        activeDepartures++
                        awaitClose { activeDepartures-- }
                    }
                }
            val coordinator =
                MdnsDiscoveryCoordinator(
                    source = failingSource,
                    adPeerId = { it.peerId },
                    adMatchesEndpoint = { ad, host, port, inst ->
                        ad.host == host && ad.port == port && ad.instanceId == inst
                    },
                    dispatcher = dispatcher,
                    timeSource = scheduler.timeSource,
                )
            try {
                coordinator.registerSeam("s1", "lava:user:1", "k1", RecordingListener())
                scheduler.runCurrent()
                assertEquals(0, activeDepartures)
                assertEquals(false, coordinator.isDiscoveryActive.value)
            } finally {
                coordinator.close()
            }
        }
    }
}
