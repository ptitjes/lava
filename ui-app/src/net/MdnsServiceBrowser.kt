package io.github.ptitjes.lava.net

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch

/**
 * Plain-typed resolved mDNS service record returned by [NsdPlatformBackend].
 *
 * [host] is nullable when a service has resolved TXT metadata but no IP address yet; the record
 * still teaches `departures()` which `peerId` owns [serviceName].
 */
internal data class NsdServiceRecord(
    val serviceName: String,
    val port: Int,
    val host: String?,
    val attributes: Map<String, String>,
)

/** Opaque handle representing a discovered service instance pending resolution/observation. */
internal interface NsdServiceHandle {
    val name: String
}

/** Handle returned when starting a platform discovery registration or service-info callback. */
internal fun interface NsdStopHandle {
    fun stop()
}

/**
 * Platform seam abstracting Android's `NsdManager` discovery, API 34+ info callbacks, and legacy
 * resolve.
 */
internal interface NsdPlatformBackend {
    val supportsServiceInfoCallback: Boolean

    fun discover(serviceType: String, listener: DiscoveryCallbacks): NsdStopHandle

    fun registerInfoCallback(service: NsdServiceHandle, listener: InfoCallbacks): NsdStopHandle

    fun resolveLegacy(service: NsdServiceHandle, listener: ResolveCallbacks)

    interface DiscoveryCallbacks {
        fun onFound(service: NsdServiceHandle)

        fun onLost(serviceName: String)

        fun onFailed(cause: Throwable)
    }

    interface InfoCallbacks {
        fun onUpdated(record: NsdServiceRecord)

        fun onLost()

        fun onRegistrationFailed(errorCode: Int)

        fun onUnregistered()
    }

    interface ResolveCallbacks {
        fun onResolved(record: NsdServiceRecord)

        fun onFailed(errorCode: Int)
    }
}

private data class InfoCallbackEntry(
    val token: Any,
    val handle: NsdStopHandle? = null,
)

private data class PendingLegacyEntry(
    val service: NsdServiceHandle,
    val id: Any = Any(),
    val backoffMs: Long = INITIAL_LEGACY_BACKOFF_MS,
    val retryJob: Job? = null,
)

private data class ActiveLegacyAttempt(
    val token: Any,
    val serviceName: String,
    val timeoutJob: Job? = null,
)

private data class SessionState(
    val active: Boolean = true,
    val discoveryHandle: NsdStopHandle? = null,
    val discoveryListeners: Map<Any, (NsdServiceRecord) -> Unit> = emptyMap(),
    val departureListeners: Map<Any, (String) -> Unit> = emptyMap(),
    val failureListeners: Map<Any, (Throwable) -> Unit> = emptyMap(),
    val peerIdsByServiceName: Map<String, String> = emptyMap(),
    val infoCallbacks: Map<String, InfoCallbackEntry> = emptyMap(),
    val pendingLegacy: Map<String, PendingLegacyEntry> = emptyMap(),
    val legacyQueue: List<String> = emptyList(),
    val activeLegacy: ActiveLegacyAttempt? = null,
    val drainingLegacy: Boolean = false,
    val drainDirty: Boolean = false,
)

private const val INITIAL_LEGACY_BACKOFF_MS: Long = 100L
private const val MAX_LEGACY_BACKOFF_MS: Long = 5_000L
internal const val NSD_FAILURE_ALREADY_ACTIVE: Int = 3

/**
 * Single-registration mDNS browser implementing [MdnsDiscoverySource] without Kuilt's wedged legacy
 * `NsdManagerBrowser` queue.
 *
 * - Shares a single platform `discover()` registration across concurrent `discoveries()` and
 *   `departures()` collectors (ref-counted teardown when the last collector closes).
 * - On API 34+ ([NsdPlatformBackend.supportsServiceInfoCallback]), uses cancellable
 *   `ServiceInfoCallback` registrations and unregisters them on `onLost` and session stop so no
 *   resolution listeners leak in Android's `MdnsDiscoveryManager`.
 * - On API 31–33 (legacy fallback), bounds every `resolveLegacy()` call with [resolveTimeout] and
 *   releases the active slot immediately on `onLost`, preventing vanished services from deadlocking
 *   subsequent resolutions.
 *
 * Upstream `tractat-us/kuilt` status (checked against `v0.7.9` and `main` at `54069ac6`):
 * - `kuilt#2408` / PR `#2984` (closed, in `v0.7.9`): added `FAILURE_ALREADY_ACTIVE` backoff and
 *   synchronous-throw release in `NsdManagerBrowser`, but explicitly left dispatched legacy
 *   `resolveService()` calls uncancellable with no timeout and no `onLost` slot release.
 * - `kuilt#1903` / PR `#2412` (closed, in `v0.7.9`): implemented `departures()` by opening a second
 *   independent `discoverServices()` registration; still duplicated on `main`.
 * - `kuilt#4373` / PR `#4376` (open tracking issue; PR merged on `main`): added API 34+
 *   `ServiceInfoCallback` and bounded legacy lookup handling in `:kuilt-nw-sockets` (`AndroidNsd`),
 *   not in `:kuilt-mdns`.
 * - `kuilt#2407` / PR `#4679` (closed, `main` only): added Robolectric tests for
 *   `NsdManagerBrowser`, noting on-device callback timing and API <= 33 remain uncovered.
 * - Other post-`v0.7.9` `:kuilt-mdns` fixes on `main`: `kuilt#4554` / PR `#4586` (omit service
 *   names from logs), `kuilt#4623` / PR `#4637` (IPv6 URL brackets and API 34+ `hostAddresses`),
 *   `kuilt#4650` / PR `#4658`, and `kuilt#4664` / PR `#4667` (`wsPath` validation).
 * - Filed upstream issues for the three `:kuilt-mdns` defects: `kuilt#4890` (legacy
 *   `resolveService()` deadlock / missing timeout and `onLost()` release), `kuilt#4891` (API 34+
 *   `ServiceInfoCallback` in `:kuilt-mdns`), and `kuilt#4892` (duplicate `discoverServices()`
 *   registrations).
 */
@OptIn(ExperimentalAtomicApi::class)
internal class MdnsServiceBrowser(
    private val serviceType: String,
    private val platform: NsdPlatformBackend,
    private val resolveTimeout: Duration = 5.seconds,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val random: Random = Random.Default,
    private val onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit =
        { _, _, _ ->
        },
) : MdnsDiscoverySource<NsdServiceRecord> {

    private val activeSession = AtomicReference<BrowseSession?>(null)

    override fun discoveries(): Flow<NsdServiceRecord> = callbackFlow {
        val token = Any()
        val session =
            attachListener(
                token = token,
                onDiscovery = { record ->
                    val _ = trySend(record)
                },
                onFailure = { cause -> close(cause) },
            )
        awaitClose { detachListener(session, token) }
    }

    override fun departures(): Flow<String> = callbackFlow {
        val token = Any()
        val session =
            attachListener(
                token = token,
                onDeparture = { peerId ->
                    val _ = trySend(peerId)
                },
                onFailure = { cause -> close(cause) },
            )
        awaitClose { detachListener(session, token) }
    }

    private fun attachListener(
        token: Any,
        onDiscovery: ((NsdServiceRecord) -> Unit)? = null,
        onDeparture: ((String) -> Unit)? = null,
        onFailure: (Throwable) -> Unit,
    ): BrowseSession {
        while (true) {
            val existing = activeSession.load()
            if (existing != null) {
                val attached =
                    mutateRef(existing.state) { current ->
                        if (!current.active) {
                            current to false
                        } else {
                            current.copy(
                                discoveryListeners =
                                    if (onDiscovery != null) {
                                        current.discoveryListeners + (token to onDiscovery)
                                    } else {
                                        current.discoveryListeners
                                    },
                                departureListeners =
                                    if (onDeparture != null) {
                                        current.departureListeners + (token to onDeparture)
                                    } else {
                                        current.departureListeners
                                    },
                                failureListeners = current.failureListeners + (token to onFailure),
                            ) to true
                        }
                    }
                if (attached) return existing
                continue
            }

            val created =
                BrowseSession(
                    serviceType = serviceType,
                    platform = platform,
                    resolveTimeout = resolveTimeout,
                    dispatcher = dispatcher,
                    random = random,
                    onLog = onLog,
                    onStopped = { stopped ->
                        val _ = activeSession.compareAndSet(stopped, null)
                    },
                )
            mutateRef(created.state) { current ->
                current.copy(
                    discoveryListeners =
                        if (onDiscovery != null) mapOf(token to onDiscovery) else emptyMap(),
                    departureListeners =
                        if (onDeparture != null) mapOf(token to onDeparture) else emptyMap(),
                    failureListeners = mapOf(token to onFailure),
                ) to Unit
            }
            if (activeSession.compareAndSet(null, created)) {
                created.start()
                return created
            }
            created.disposeUnused()
        }
    }

    private fun detachListener(session: BrowseSession, token: Any) {
        val shouldStop =
            mutateRef(session.state) { current ->
                if (!current.active) {
                    current to false
                } else {
                    val nextDiscovery = current.discoveryListeners - token
                    val nextDeparture = current.departureListeners - token
                    val nextFailure = current.failureListeners - token
                    val noRemainingListeners = nextFailure.isEmpty()
                    current.copy(
                        active = !noRemainingListeners,
                        discoveryListeners = nextDiscovery,
                        departureListeners = nextDeparture,
                        failureListeners = nextFailure,
                    ) to noRemainingListeners
                }
            }
        if (shouldStop) {
            session.stopResources()
        }
    }

    private class BrowseSession(
        private val serviceType: String,
        private val platform: NsdPlatformBackend,
        resolveTimeout: Duration,
        dispatcher: CoroutineDispatcher,
        random: Random,
        private val onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit,
        private val onStopped: (BrowseSession) -> Unit,
    ) {
        val state = AtomicReference(SessionState())
        private val scope = CoroutineScope(SupervisorJob() + dispatcher)
        private val infoCallbacks =
            InfoCallbackCoordinator(
                state = state,
                platform = platform,
                onLog = onLog,
                onLost = ::handleLost,
            )
        private val legacyResolver =
            LegacyResolver(
                state = state,
                scope = scope,
                platform = platform,
                resolveTimeout = resolveTimeout,
                random = random,
                onLog = onLog,
            )

        @Suppress("TooGenericExceptionCaught")
        fun start() {
            if (!state.load().active) return
            val handle =
                try {
                    platform.discover(
                        serviceType = serviceType,
                        listener =
                            object : NsdPlatformBackend.DiscoveryCallbacks {
                                override fun onFound(service: NsdServiceHandle) {
                                    handleFound(service)
                                }

                                override fun onLost(serviceName: String) {
                                    handleLost(serviceName)
                                }

                                override fun onFailed(cause: Throwable) {
                                    failSession(cause)
                                }
                            },
                    )
                } catch (failure: Exception) {
                    failSession(failure)
                    return
                }

            val stillActive =
                mutateRef(state) { current ->
                    if (!current.active) {
                        current to false
                    } else {
                        current.copy(discoveryHandle = handle) to true
                    }
                }
            if (!stillActive) {
                safeStop(handle, "stopping NSD discovery after concurrent close", onLog)
            }
        }

        fun disposeUnused() {
            scope.cancel()
        }

        fun stopResources() {
            val _ = releaseAndTeardown(onlyIfActive = false)
        }

        private fun failSession(cause: Throwable) {
            val snapshot = releaseAndTeardown(onlyIfActive = true) ?: return
            for (listener in snapshot.failureListeners.values) {
                listener(cause)
            }
        }

        private fun releaseAndTeardown(onlyIfActive: Boolean): SessionState? {
            onStopped(this)
            val snapshot =
                mutateRef(state) { current ->
                    if (onlyIfActive && !current.active) {
                        current to null
                    } else {
                        current.copy(
                            active = false,
                            discoveryHandle = null,
                            discoveryListeners = emptyMap(),
                            departureListeners = emptyMap(),
                            failureListeners = emptyMap(),
                            peerIdsByServiceName = emptyMap(),
                            infoCallbacks = emptyMap(),
                            pendingLegacy = emptyMap(),
                            legacyQueue = emptyList(),
                            activeLegacy = null,
                            drainDirty = false,
                        ) to current
                    }
                } ?: return null
            cancelLegacyResources(snapshot)
            for (entry in snapshot.infoCallbacks.values) {
                entry.handle?.let {
                    safeStop(it, "unregistering NSD service info callback", onLog)
                }
            }
            snapshot.discoveryHandle?.let { safeStop(it, "stopping NSD discovery", onLog) }
            scope.cancel()
            return snapshot
        }

        private fun handleFound(service: NsdServiceHandle) {
            if (platform.supportsServiceInfoCallback) {
                infoCallbacks.register(service)
            } else {
                legacyResolver.enqueue(service)
            }
        }

        private fun handleLost(serviceName: String) {
            val lost =
                mutateRef(state) { current ->
                    if (!current.active) {
                        current to null
                    } else {
                        val infoEntry = current.infoCallbacks[serviceName]
                        val legacyEntry = current.pendingLegacy[serviceName]
                        val activeLegacy = current.activeLegacy
                        val cancelledActive =
                            activeLegacy != null && activeLegacy.serviceName == serviceName
                        val peerId = current.peerIdsByServiceName[serviceName]
                        current.copy(
                            infoCallbacks = current.infoCallbacks - serviceName,
                            pendingLegacy = current.pendingLegacy - serviceName,
                            legacyQueue = current.legacyQueue.filter { it != serviceName },
                            activeLegacy = if (cancelledActive) null else activeLegacy,
                            peerIdsByServiceName = current.peerIdsByServiceName - serviceName,
                        ) to
                            LostOutcome(
                                infoHandle = infoEntry?.handle,
                                retryJob = legacyEntry?.retryJob,
                                activeTimeoutJob =
                                    if (cancelledActive) activeLegacy.timeoutJob else null,
                                shouldDrainLegacy = cancelledActive,
                                peerId = peerId,
                                departureListeners = current.departureListeners.values.toList(),
                            )
                    }
                } ?: return

            lost.retryJob?.cancel()
            lost.activeTimeoutJob?.cancel()
            lost.infoHandle?.let {
                safeStop(it, "unregistering lost NSD service info callback", onLog)
            }
            if (lost.peerId != null) {
                for (listener in lost.departureListeners) {
                    listener(lost.peerId)
                }
            }
            if (lost.shouldDrainLegacy) {
                legacyResolver.drain()
            }
        }
    }

    private class InfoCallbackCoordinator(
        private val state: AtomicReference<SessionState>,
        private val platform: NsdPlatformBackend,
        private val onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit,
        private val onLost: (String) -> Unit,
    ) {
        @Suppress("TooGenericExceptionCaught")
        fun register(service: NsdServiceHandle) {
            val token = Any()
            val shouldRegister =
                mutateRef(state) { current ->
                    if (!current.active || service.name in current.infoCallbacks) {
                        current to false
                    } else {
                        current.copy(
                            infoCallbacks =
                                current.infoCallbacks + (service.name to InfoCallbackEntry(token)),
                        ) to true
                    }
                }
            if (!shouldRegister) return

            val handle =
                try {
                    platform.registerInfoCallback(
                        service = service,
                        listener =
                            object : NsdPlatformBackend.InfoCallbacks {
                                override fun onUpdated(record: NsdServiceRecord) {
                                    handleUpdated(service.name, token, record)
                                }

                                override fun onLost() {
                                    handleLost(service.name, token)
                                }

                                override fun onRegistrationFailed(errorCode: Int) {
                                    onLog(
                                        MdnsLogLevel.Warn,
                                        "NSD service info callback registration failed: code=$errorCode",
                                        null,
                                    )
                                    remove(service.name, token)
                                }

                                override fun onUnregistered() {
                                    remove(service.name, token)
                                }
                            },
                    )
                } catch (failure: Exception) {
                    onLog(
                        MdnsLogLevel.Warn,
                        "NSD service info callback could not be started",
                        failure,
                    )
                    remove(service.name, token)
                    return
                }

            val stored =
                mutateRef(state) { current ->
                    val entry = current.infoCallbacks[service.name]
                    if (!current.active || entry?.token !== token) {
                        current to false
                    } else {
                        current.copy(
                            infoCallbacks =
                                current.infoCallbacks +
                                    (service.name to entry.copy(handle = handle)),
                        ) to true
                    }
                }
            if (!stored) {
                safeStop(handle, "unregistering stale NSD service info callback", onLog)
            }
        }

        private fun handleUpdated(serviceName: String, token: Any, record: NsdServiceRecord) {
            val listeners =
                mutateRef(state) { current ->
                    val entry = current.infoCallbacks[serviceName]
                    if (!current.active || entry?.token !== token) {
                        current to null
                    } else {
                        current.copy(
                            peerIdsByServiceName =
                                recordPeerId(current.peerIdsByServiceName, record),
                        ) to current.discoveryListeners.values.toList()
                    }
                } ?: return
            for (listener in listeners) {
                listener(record)
            }
        }

        private fun handleLost(serviceName: String, token: Any) {
            val isCurrent =
                mutateRef(state) { current ->
                    val entry = current.infoCallbacks[serviceName]
                    current to (current.active && entry?.token === token)
                }
            if (isCurrent) {
                onLost(serviceName)
            }
        }

        private fun remove(serviceName: String, token: Any) {
            mutateRef(state) { current ->
                val entry = current.infoCallbacks[serviceName]
                if (entry?.token !== token) {
                    current to Unit
                } else {
                    current.copy(infoCallbacks = current.infoCallbacks - serviceName) to Unit
                }
            }
        }
    }

    private class LegacyResolver(
        private val state: AtomicReference<SessionState>,
        private val scope: CoroutineScope,
        private val platform: NsdPlatformBackend,
        private val resolveTimeout: Duration,
        private val random: Random,
        private val onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit,
    ) {
        fun enqueue(service: NsdServiceHandle) {
            val enqueued =
                mutateRef(state) { current ->
                    if (!current.active || service.name in current.pendingLegacy) {
                        current to false
                    } else {
                        current.copy(
                            pendingLegacy =
                                current.pendingLegacy +
                                    (service.name to PendingLegacyEntry(service)),
                            legacyQueue = current.legacyQueue + service.name,
                        ) to true
                    }
                }
            if (enqueued) {
                drain()
            }
        }

        fun drain() {
            val acquired =
                mutateRef(state) { current ->
                    when {
                        !current.active -> current to false
                        current.drainingLegacy -> current.copy(drainDirty = true) to false
                        else -> current.copy(drainingLegacy = true, drainDirty = false) to true
                    }
                }
            if (!acquired) return

            try {
                while (true) {
                    val claim = claimNext()
                    if (claim == null) {
                        if (finishDrain(waitWhileActive = false)) continue else return
                    }
                    if (dispatchAttempt(claim.first, claim.second)) continue
                    if (!finishDrain(waitWhileActive = true)) return
                }
            } finally {
                mutateRef(state) { current ->
                    if (!current.drainingLegacy) {
                        current to Unit
                    } else {
                        current.copy(drainingLegacy = false, drainDirty = false) to Unit
                    }
                }
            }
        }

        private fun claimNext(): Pair<PendingLegacyEntry, ActiveLegacyAttempt>? =
            mutateRef(state) { current ->
                if (!current.active || current.activeLegacy != null) {
                    return@mutateRef current to null
                }
                var nextQueue = current.legacyQueue
                var chosen: PendingLegacyEntry? = null
                while (nextQueue.isNotEmpty()) {
                    val name = nextQueue.first()
                    nextQueue = nextQueue.drop(1)
                    val candidate = current.pendingLegacy[name]
                    if (candidate != null) {
                        chosen = candidate
                        break
                    }
                }
                if (chosen == null) {
                    current.copy(legacyQueue = emptyList()) to null
                } else {
                    val attempt =
                        ActiveLegacyAttempt(token = Any(), serviceName = chosen.service.name)
                    current.copy(legacyQueue = nextQueue, activeLegacy = attempt) to
                        (chosen to attempt)
                }
            }

        @Suppress("TooGenericExceptionCaught")
        private fun dispatchAttempt(
            entry: PendingLegacyEntry,
            attempt: ActiveLegacyAttempt,
        ): Boolean {
            val timeoutJob =
                scope.launch(start = CoroutineStart.LAZY) {
                    delay(resolveTimeout)
                    handleTimeout(attempt.token, attempt.serviceName)
                }
            val timeoutInstalled =
                mutateRef(state) { current ->
                    val active = current.activeLegacy
                    if (!current.active || active?.token !== attempt.token) {
                        current to false
                    } else {
                        current.copy(activeLegacy = active.copy(timeoutJob = timeoutJob)) to true
                    }
                }
            if (!timeoutInstalled) {
                timeoutJob.cancel()
                return true
            }
            timeoutJob.start()

            return try {
                platform.resolveLegacy(
                    service = entry.service,
                    listener =
                        object : NsdPlatformBackend.ResolveCallbacks {
                            override fun onResolved(record: NsdServiceRecord) {
                                handleResolved(attempt.token, record)
                            }

                            override fun onFailed(errorCode: Int) {
                                handleFailed(attempt.token, attempt.serviceName, errorCode)
                            }
                        },
                )
                false
            } catch (failure: Exception) {
                onLog(MdnsLogLevel.Warn, "NSD legacy resolution could not be started", failure)
                val released =
                    mutateRef(state) { current ->
                        val active = current.activeLegacy
                        if (active?.token !== attempt.token) {
                            current to null
                        } else {
                            current.copy(
                                activeLegacy = null,
                                pendingLegacy = current.pendingLegacy - entry.service.name,
                            ) to active.timeoutJob
                        }
                    }
                released?.cancel()
                true
            }
        }

        private fun finishDrain(waitWhileActive: Boolean): Boolean =
            mutateRef(state) { current ->
                val shouldStop =
                    !current.active ||
                        (!current.drainDirty && (!waitWhileActive || current.activeLegacy != null))
                if (shouldStop) {
                    current.copy(drainingLegacy = false, drainDirty = false) to false
                } else {
                    current.copy(drainDirty = false) to true
                }
            }

        private fun handleResolved(token: Any, record: NsdServiceRecord) {
            val outcome =
                mutateRef(state) { current ->
                    val active = current.activeLegacy
                    if (!current.active || active?.token !== token) {
                        current to null
                    } else {
                        current.copy(
                            activeLegacy = null,
                            pendingLegacy = current.pendingLegacy - active.serviceName,
                            peerIdsByServiceName =
                                recordPeerId(current.peerIdsByServiceName, record),
                        ) to
                            ResolvedOutcome(
                                timeoutJob = active.timeoutJob,
                                listeners = current.discoveryListeners.values.toList(),
                            )
                    }
                } ?: return

            try {
                outcome.timeoutJob?.cancel()
                for (listener in outcome.listeners) {
                    listener(record)
                }
            } finally {
                drain()
            }
        }

        private fun handleFailed(token: Any, serviceName: String, errorCode: Int) {
            val outcome =
                mutateRef(state) { current ->
                    val active = current.activeLegacy
                    if (!current.active || active?.token !== token) {
                        current to null
                    } else {
                        val existing = current.pendingLegacy[serviceName]
                        if (errorCode == NSD_FAILURE_ALREADY_ACTIVE && existing != null) {
                            current.copy(activeLegacy = null) to
                                LegacyFailureOutcome(
                                    timeoutJob = active.timeoutJob,
                                    retryEntry = existing,
                                )
                        } else {
                            current.copy(
                                activeLegacy = null,
                                pendingLegacy = current.pendingLegacy - serviceName,
                            ) to
                                LegacyFailureOutcome(
                                    timeoutJob = active.timeoutJob,
                                    retryEntry = null,
                                )
                        }
                    }
                } ?: return
            outcome.timeoutJob?.cancel()
            outcome.retryEntry?.let { scheduleRetry(it) }
            drain()
        }

        private fun handleTimeout(token: Any, serviceName: String) {
            val released =
                mutateRef(state) { current ->
                    val active = current.activeLegacy
                    if (!current.active || active?.token !== token) {
                        current to false
                    } else {
                        current.copy(
                            activeLegacy = null,
                            pendingLegacy = current.pendingLegacy - serviceName,
                        ) to true
                    }
                }
            if (released) {
                onLog(
                    MdnsLogLevel.Warn,
                    "NSD legacy resolution timed out after $resolveTimeout",
                    null,
                )
                drain()
            }
        }

        private fun scheduleRetry(entry: PendingLegacyEntry) {
            val minDelay = (entry.backoffMs / 2).coerceAtLeast(1L)
            val waitMs = random.nextLong(minDelay, entry.backoffMs + 1L)
            val nextBackoff = (entry.backoffMs * 2).coerceAtMost(MAX_LEGACY_BACKOFF_MS)
            val job =
                scope.launch(start = CoroutineStart.LAZY) {
                    delay(waitMs.milliseconds)
                    val requeued =
                        mutateRef(state) { current ->
                            val existing = current.pendingLegacy[entry.service.name]
                            if (!current.active || existing?.id !== entry.id) {
                                current to false
                            } else {
                                current.copy(
                                    pendingLegacy =
                                        current.pendingLegacy +
                                            (entry.service.name to existing.copy(retryJob = null)),
                                    legacyQueue =
                                        if (entry.service.name in current.legacyQueue) {
                                            current.legacyQueue
                                        } else {
                                            current.legacyQueue + entry.service.name
                                        },
                                ) to true
                            }
                        }
                    if (requeued) {
                        drain()
                    }
                }
            val installed =
                mutateRef(state) { current ->
                    val existing = current.pendingLegacy[entry.service.name]
                    if (!current.active || existing?.id !== entry.id) {
                        current to false
                    } else {
                        current.copy(
                            pendingLegacy =
                                current.pendingLegacy +
                                    (entry.service.name to
                                        existing.copy(backoffMs = nextBackoff, retryJob = job)),
                        ) to true
                    }
                }
            if (installed) {
                job.start()
            } else {
                job.cancel()
            }
        }
    }

    private data class ResolvedOutcome(
        val timeoutJob: Job?,
        val listeners: List<(NsdServiceRecord) -> Unit>,
    )

    private data class LegacyFailureOutcome(
        val timeoutJob: Job?,
        val retryEntry: PendingLegacyEntry?,
    )

    private data class LostOutcome(
        val infoHandle: NsdStopHandle?,
        val retryJob: Job?,
        val activeTimeoutJob: Job?,
        val shouldDrainLegacy: Boolean,
        val peerId: String?,
        val departureListeners: List<(String) -> Unit>,
    )

    private companion object {
        const val MDNS_TXT_PEER_ID = "peerId"

        fun recordPeerId(
            peerIdsByServiceName: Map<String, String>,
            record: NsdServiceRecord,
        ): Map<String, String> {
            val peerId = record.attributes[MDNS_TXT_PEER_ID] ?: return peerIdsByServiceName
            return peerIdsByServiceName + (record.serviceName to peerId)
        }

        fun cancelLegacyResources(snapshot: SessionState) {
            snapshot.activeLegacy?.timeoutJob?.cancel()
            for (entry in snapshot.pendingLegacy.values) {
                entry.retryJob?.cancel()
            }
        }

        @Suppress("TooGenericExceptionCaught")
        fun safeStop(
            handle: NsdStopHandle,
            action: String,
            onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit,
        ) {
            try {
                handle.stop()
            } catch (failure: Exception) {
                onLog(MdnsLogLevel.Warn, "Failed while $action", failure)
            }
        }
    }
}
