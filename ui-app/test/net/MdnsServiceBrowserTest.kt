package io.github.ptitjes.lava.net

import de.infix.testBalloon.framework.core.testSuite
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher

private class FakeNsdService(override val name: String) : NsdServiceHandle

private class FakeNsdPlatform(
    override val supportsServiceInfoCallback: Boolean,
) : NsdPlatformBackend {
    var discoverCalls = 0
    var discoverStops = 0
    var lastDiscoveryCallbacks: NsdPlatformBackend.DiscoveryCallbacks? = null

    val infoCallbacks = LinkedHashMap<String, NsdPlatformBackend.InfoCallbacks>()
    val infoUnregisters = mutableListOf<String>()

    val legacyAttempts = mutableListOf<Pair<String, NsdPlatformBackend.ResolveCallbacks>>()
    var onDiscover: (() -> Unit)? = null
    var onRegisterInfo: ((NsdServiceHandle, NsdPlatformBackend.InfoCallbacks) -> Unit)? = null
    var onResolveLegacy: ((NsdServiceHandle, NsdPlatformBackend.ResolveCallbacks) -> Unit)? = null

    override fun discover(
        serviceType: String,
        listener: NsdPlatformBackend.DiscoveryCallbacks,
    ): NsdStopHandle {
        discoverCalls++
        lastDiscoveryCallbacks = listener
        onDiscover?.invoke()
        return NsdStopHandle { discoverStops++ }
    }

    override fun registerInfoCallback(
        service: NsdServiceHandle,
        listener: NsdPlatformBackend.InfoCallbacks,
    ): NsdStopHandle {
        onRegisterInfo?.invoke(service, listener)
        infoCallbacks[service.name] = listener
        return NsdStopHandle { infoUnregisters.add(service.name) }
    }

    override fun resolveLegacy(
        service: NsdServiceHandle,
        listener: NsdPlatformBackend.ResolveCallbacks,
    ) {
        legacyAttempts.add(service.name to listener)
        onResolveLegacy?.invoke(service, listener)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private inline fun withBrowserTestScope(
    block: (CoroutineScope, TestCoroutineScheduler, TestDispatcher) -> Unit,
) {
    val scheduler = TestCoroutineScheduler()
    val dispatcher = StandardTestDispatcher(scheduler)
    val scope = CoroutineScope(SupervisorJob() + dispatcher)
    try {
        block(scope, scheduler, dispatcher)
    } finally {
        scope.cancel()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
val MdnsServiceBrowserTest by testSuite {
    testSuite("Shared discovery registration") {
        test("opens a single platform discovery listener for concurrent discoveries and departures.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val departed = mutableListOf<String>()
                val discJob = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                val depJob = scope.launch { browser.departures().collect { departed.add(it) } }
                scheduler.advanceUntilIdle()

                assertEquals(1, platform.discoverCalls)
                assertEquals(0, platform.discoverStops)

                val svc = FakeNsdService("lava-host-1")
                platform.lastDiscoveryCallbacks!!.onFound(svc)
                val record =
                    NsdServiceRecord(
                        serviceName = svc.name,
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-host-1"),
                    )
                platform.infoCallbacks[svc.name]!!.onUpdated(record)
                scheduler.advanceUntilIdle()

                assertEquals(listOf(record), discovered)

                platform.lastDiscoveryCallbacks!!.onLost(svc.name)
                scheduler.advanceUntilIdle()

                assertEquals(listOf("kp-host-1"), departed)
                assertEquals(listOf("lava-host-1"), platform.infoUnregisters)

                discJob.cancel()
                scheduler.advanceUntilIdle()
                assertEquals(0, platform.discoverStops)

                depJob.cancel()
                scheduler.advanceUntilIdle()
                assertEquals(1, platform.discoverStops)
            }
        }

        test("serves a lone departures collector using TXT-only records and stops on cancel.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                    )

                val departed = mutableListOf<String>()
                val depJob = scope.launch { browser.departures().collect { departed.add(it) } }
                scheduler.advanceUntilIdle()

                assertEquals(1, platform.discoverCalls)
                val svc = FakeNsdService("lava-depart-only")
                platform.lastDiscoveryCallbacks!!.onFound(svc)
                platform.infoCallbacks[svc.name]!!.onUpdated(
                    NsdServiceRecord(
                        serviceName = svc.name,
                        port = 44699,
                        host = null,
                        attributes = mapOf("peerId" to "kp-depart-only"),
                    ),
                )
                platform.lastDiscoveryCallbacks!!.onLost(svc.name)
                scheduler.advanceUntilIdle()

                assertEquals(listOf("kp-depart-only"), departed)
                assertEquals(listOf(svc.name), platform.infoUnregisters)

                depJob.cancel()
                scheduler.advanceUntilIdle()
                assertEquals(1, platform.discoverStops)
            }
        }

        test("closes collectors when discovery fails asynchronously or throws synchronously.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val asyncPlatform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val asyncBrowser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = asyncPlatform,
                        dispatcher = dispatcher,
                    )
                val expectedAsync = IllegalStateException("start discovery failed")
                var asyncFailure: Throwable? = null
                val asyncJob =
                    scope.launch {
                        try {
                            asyncBrowser.discoveries().collect {}
                        } catch (failure: Throwable) {
                            asyncFailure = failure
                        }
                    }
                scheduler.advanceUntilIdle()
                asyncPlatform.lastDiscoveryCallbacks!!.onFailed(expectedAsync)
                scheduler.advanceUntilIdle()
                assertTrue(asyncJob.isCompleted)
                val actualAsync = assertIs<IllegalStateException>(asyncFailure)
                assertEquals(expectedAsync.message, actualAsync.message)
                assertEquals(1, asyncPlatform.discoverStops)

                val syncPlatform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val expectedSync = IllegalStateException("discover threw")
                syncPlatform.onDiscover = { throw expectedSync }
                val syncBrowser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = syncPlatform,
                        dispatcher = dispatcher,
                    )
                var syncFailure: Throwable? = null
                val syncJob =
                    scope.launch {
                        try {
                            syncBrowser.discoveries().collect {}
                        } catch (failure: Throwable) {
                            syncFailure = failure
                        }
                    }
                scheduler.advanceUntilIdle()
                assertTrue(syncJob.isCompleted)
                val actualSync = assertIs<IllegalStateException>(syncFailure)
                assertEquals(expectedSync.message, actualSync.message)
                assertEquals(0, syncPlatform.discoverStops)
            }
        }
    }

    testSuite("API 34+ ServiceInfoCallback lifecycle") {
        test("unregisters all active info callbacks when the browse session stops before services resolve.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                    )

                val job = scope.launch { browser.discoveries().collect {} }
                scheduler.advanceUntilIdle()

                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-old"))
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-new"))
                assertEquals(setOf("lava-old", "lava-new"), platform.infoCallbacks.keys)

                job.cancel()
                scheduler.advanceUntilIdle()

                assertEquals(setOf("lava-old", "lava-new"), platform.infoUnregisters.toSet())
                assertEquals(1, platform.discoverStops)
            }
        }

        test("re-delivers updated advertisements after a service receives an incomplete update first.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val departed = mutableListOf<String>()
                val discJob = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                val depJob = scope.launch { browser.departures().collect { departed.add(it) } }
                scheduler.advanceUntilIdle()

                val svc = FakeNsdService("lava-ad09fad9b6d2-617733a1215d")
                platform.lastDiscoveryCallbacks!!.onFound(svc)
                val incomplete =
                    NsdServiceRecord(
                        serviceName = svc.name,
                        port = 44699,
                        host = null,
                        attributes = mapOf("peerId" to "kp-6mST2hHvGYxLEVveaoRWbx.mdns"),
                    )
                val complete = incomplete.copy(host = "192.168.1.13")
                platform.infoCallbacks[svc.name]!!.onUpdated(incomplete)
                platform.infoCallbacks[svc.name]!!.onUpdated(complete)
                scheduler.advanceUntilIdle()

                assertEquals(listOf(incomplete, complete), discovered)

                platform.lastDiscoveryCallbacks!!.onLost(svc.name)
                scheduler.advanceUntilIdle()
                assertEquals(listOf("kp-6mST2hHvGYxLEVveaoRWbx.mdns"), departed)

                discJob.cancel()
                depJob.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("handles ServiceInfoCallback onLost and ignores stale callbacks from earlier incarnations.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                    )

                val departed = mutableListOf<String>()
                val depJob = scope.launch { browser.departures().collect { departed.add(it) } }
                scheduler.advanceUntilIdle()

                val svcName = "lava-info-lost"
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(svcName))
                val firstCallback = platform.infoCallbacks[svcName]!!
                firstCallback.onUpdated(
                    NsdServiceRecord(
                        serviceName = svcName,
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-first"),
                    ),
                )
                firstCallback.onLost()
                scheduler.advanceUntilIdle()

                assertEquals(listOf("kp-first"), departed)
                assertEquals(listOf(svcName), platform.infoUnregisters)

                // Re-found incarnation must not be torn down by a stale onLost from the first callback.
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(svcName))
                val secondCallback = platform.infoCallbacks[svcName]!!
                secondCallback.onUpdated(
                    NsdServiceRecord(
                        serviceName = svcName,
                        port = 44699,
                        host = "192.168.1.14",
                        attributes = mapOf("peerId" to "kp-second"),
                    ),
                )
                firstCallback.onLost()
                scheduler.advanceUntilIdle()

                assertEquals(listOf("kp-first"), departed)
                assertEquals(1, platform.infoUnregisters.size)

                secondCallback.onLost()
                scheduler.advanceUntilIdle()
                assertEquals(listOf("kp-first", "kp-second"), departed)
                assertEquals(2, platform.infoUnregisters.size)

                depJob.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("cleans up failed info callback registrations without logging raw service names.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val logs = mutableListOf<String>()
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = true)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        dispatcher = dispatcher,
                        onLog = { level, message, _ ->
                            if (level == MdnsLogLevel.Warn) logs.add(message)
                        },
                    )

                val job = scope.launch { browser.discoveries().collect {} }
                scheduler.advanceUntilIdle()

                val regFailName = "lava-secret-reg-fail"
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(regFailName))
                platform.infoCallbacks[regFailName]!!.onRegistrationFailed(errorCode = 4)

                // After removal, finding the same service name again must re-register.
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(regFailName))
                assertEquals(0, platform.infoUnregisters.size)
                assertEquals(1, platform.infoCallbacks.size)

                val throwName = "lava-secret-throw"
                platform.onRegisterInfo = { service, _ ->
                    if (service.name == throwName) throw IllegalStateException("boom")
                }
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(throwName))
                scheduler.advanceUntilIdle()

                assertEquals(2, logs.size)
                assertFalse(logs.any { regFailName in it || throwName in it })

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }
    }

    testSuite("Legacy resolveService fallback") {
        test("unblocks the queue immediately when an unresolved service receives onLost.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 5.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val job = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                scheduler.advanceUntilIdle()

                // First ad arrives incomplete and hangs without ever invoking ResolveCallbacks.
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-old-vanished"))
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-new-live"))
                assertEquals(listOf("lava-old-vanished"), platform.legacyAttempts.map { it.first })

                // Goodbye arrives for the hung service; the next queued service must start immediately.
                platform.lastDiscoveryCallbacks!!.onLost("lava-old-vanished")
                assertEquals(
                    listOf("lava-old-vanished", "lava-new-live"),
                    platform.legacyAttempts.map { it.first },
                )

                // Late callback from the cancelled attempt must not interfere.
                platform.legacyAttempts[0].second.onResolved(
                    NsdServiceRecord(
                        serviceName = "lava-old-vanished",
                        port = 44699,
                        host = "192.168.1.99",
                        attributes = mapOf("peerId" to "kp-stale"),
                    ),
                )
                val liveRecord =
                    NsdServiceRecord(
                        serviceName = "lava-new-live",
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-live"),
                    )
                platform.legacyAttempts[1].second.onResolved(liveRecord)
                scheduler.advanceUntilIdle()

                assertEquals(listOf(liveRecord), discovered)

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("releases a hung legacy resolution after resolveTimeout even without onLost.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 5.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val job = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                scheduler.advanceUntilIdle()

                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-hung"))
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-next"))
                assertEquals(1, platform.legacyAttempts.size)

                scheduler.advanceTimeBy(4_999.milliseconds)
                scheduler.runCurrent()
                assertEquals(1, platform.legacyAttempts.size)

                scheduler.advanceTimeBy(1.milliseconds)
                scheduler.runCurrent()
                assertEquals(
                    listOf("lava-hung", "lava-next"),
                    platform.legacyAttempts.map { it.first },
                )

                val nextRecord =
                    NsdServiceRecord(
                        serviceName = "lava-next",
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-next"),
                    )
                platform.legacyAttempts[1].second.onResolved(nextRecord)
                scheduler.advanceUntilIdle()
                assertEquals(listOf(nextRecord), discovered)

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("retries legacy FAILURE_ALREADY_ACTIVE with backoff without blocking other services.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 5.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val job = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                scheduler.advanceUntilIdle()

                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-a"))
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-b"))
                platform.legacyAttempts[0].second.onFailed(NSD_FAILURE_ALREADY_ACTIVE)

                assertEquals(listOf("lava-a", "lava-b"), platform.legacyAttempts.map { it.first })

                val recordB =
                    NsdServiceRecord(
                        serviceName = "lava-b",
                        port = 44699,
                        host = "192.168.1.14",
                        attributes = mapOf("peerId" to "kp-b"),
                    )
                platform.legacyAttempts[1].second.onResolved(recordB)

                scheduler.advanceTimeBy(200.milliseconds)
                scheduler.runCurrent()
                assertTrue(platform.legacyAttempts.size == 3)
                assertEquals("lava-a", platform.legacyAttempts[2].first)

                val recordA =
                    NsdServiceRecord(
                        serviceName = "lava-a",
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-a"),
                    )
                platform.legacyAttempts[2].second.onResolved(recordA)
                scheduler.advanceUntilIdle()
                assertEquals(listOf(recordB, recordA), discovered)

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("omits raw service names from timeout and synchronous legacy failure logs.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val logs = mutableListOf<String>()
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 1.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                        onLog = { level, message, _ ->
                            if (level == MdnsLogLevel.Warn) logs.add(message)
                        },
                    )

                val job = scope.launch { browser.discoveries().collect {} }
                scheduler.advanceUntilIdle()

                val throwName = "lava-secret-legacy-throw"
                val timeoutName = "lava-secret-legacy-timeout"
                platform.onResolveLegacy = { service, _ ->
                    if (service.name == throwName) throw IllegalStateException("legacy boom")
                }
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(throwName))
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(timeoutName))
                assertEquals(
                    listOf(throwName, timeoutName),
                    platform.legacyAttempts.map { it.first },
                )

                scheduler.advanceTimeBy(1.seconds)
                scheduler.runCurrent()

                assertEquals(2, logs.size)
                assertFalse(logs.any { throwName in it || timeoutName in it })

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("drains synchronous FAILURE_ALREADY_ACTIVE callbacks iteratively without recursing.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 5.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                    )

                val job = scope.launch { browser.discoveries().collect {} }
                scheduler.advanceUntilIdle()

                for (i in 0 until 200) {
                    platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService("lava-sync-$i"))
                }
                assertEquals(1, platform.legacyAttempts.size)

                // Now fail every subsequent queued service synchronously while draining attempt 0.
                platform.onResolveLegacy = { _, listener ->
                    listener.onFailed(NSD_FAILURE_ALREADY_ACTIVE)
                }
                platform.legacyAttempts[0].second.onFailed(NSD_FAILURE_ALREADY_ACTIVE)
                assertEquals(200, platform.legacyAttempts.size)

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }

        test("ignores stale retry state when a service is lost and re-found.") {
            withBrowserTestScope { scope, scheduler, dispatcher ->
                val platform = FakeNsdPlatform(supportsServiceInfoCallback = false)
                val browser =
                    MdnsServiceBrowser(
                        serviceType = "_lava._tcp.",
                        platform = platform,
                        resolveTimeout = 5.seconds,
                        dispatcher = dispatcher,
                        random = Random(0),
                    )

                val discovered = mutableListOf<NsdServiceRecord>()
                val job = scope.launch { browser.discoveries().collect { discovered.add(it) } }
                scheduler.advanceUntilIdle()

                val svcName = "lava-refound"
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(svcName))
                platform.legacyAttempts[0].second.onFailed(NSD_FAILURE_ALREADY_ACTIVE)
                platform.lastDiscoveryCallbacks!!.onLost(svcName)
                platform.lastDiscoveryCallbacks!!.onFound(FakeNsdService(svcName))

                assertEquals(2, platform.legacyAttempts.size)
                val liveRecord =
                    NsdServiceRecord(
                        serviceName = svcName,
                        port = 44699,
                        host = "192.168.1.13",
                        attributes = mapOf("peerId" to "kp-refound"),
                    )
                platform.legacyAttempts[1].second.onResolved(liveRecord)

                scheduler.advanceTimeBy(500.milliseconds)
                scheduler.runCurrent()

                assertEquals(2, platform.legacyAttempts.size)
                assertEquals(listOf(liveRecord), discovered)

                job.cancel()
                scheduler.advanceUntilIdle()
            }
        }
    }
}
