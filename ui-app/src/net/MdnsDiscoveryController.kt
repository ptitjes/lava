package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Timing bounds for shared mDNS discovery so Android does not hold a multicast lock indefinitely.
 */
internal data class MdnsDiscoverySchedule(
    val burstDuration: Duration = 15.seconds,
    val pauseDurations: List<Duration> = listOf(30.seconds, 60.seconds),
    val settledGraceDuration: Duration = 10.seconds,
    val rearmAfterNoSeamsDuration: Duration = 10.seconds,
    val seenRendezvousLimit: Int = 64,
)

internal interface MdnsDiscoverySource<Ad : Any> {
    fun discoveries(): Flow<Ad>

    fun departures(): Flow<String>
}

internal interface MdnsDiscoveryListener<Ad : Any> {
    fun onDiscovered(ad: Ad)

    fun onPeerDeparted(peerId: String)
}

private enum class DiscoveryPhase {
    Burst,
    Pause,
    Settled,
    Quiesced,
}

private data class LoopSnapshot(
    val canDiscover: Boolean,
    val hasConnected: Boolean,
    val doReset: Boolean,
)

private sealed interface ScheduleAction {
    data class KeepRunning(val waitDuration: Duration?) : ScheduleAction

    data class KeepStopped(val waitDuration: Duration?) : ScheduleAction
}

private class DiscoveryScheduleStateMachine(
    private val schedule: MdnsDiscoverySchedule,
    private val timeSource: TimeSource,
) {
    private var phase = DiscoveryPhase.Burst
    private var burstIndex = 0
    private var phaseDeadline: TimeMark? = null
    private var settledDeadline: TimeMark? = null

    fun nextAction(snapshot: LoopSnapshot, isBrowseRunning: Boolean): ScheduleAction {
        if (!snapshot.canDiscover) {
            settledDeadline = null
            if (snapshot.doReset) resetToBurst(withDeadline = false)
            return ScheduleAction.KeepStopped(waitDuration = null)
        }
        if (snapshot.doReset) resetToBurst(withDeadline = true)
        return if (snapshot.hasConnected) {
            nextConnectedAction(isBrowseRunning, snapshot.doReset)
        } else {
            settledDeadline = null
            nextUnconnectedAction()
        }
    }

    private fun resetToBurst(withDeadline: Boolean) {
        phase = DiscoveryPhase.Burst
        burstIndex = 0
        phaseDeadline = if (withDeadline) timeSource.markNow() + schedule.burstDuration else null
        settledDeadline = null
    }

    private fun nextConnectedAction(isBrowseRunning: Boolean, doReset: Boolean): ScheduleAction {
        if (!isBrowseRunning && !doReset) {
            phase = DiscoveryPhase.Settled
            phaseDeadline = null
            settledDeadline = null
            return ScheduleAction.KeepStopped(waitDuration = null)
        }
        val deadline =
            settledDeadline
                ?: (timeSource.markNow() + schedule.settledGraceDuration).also {
                    settledDeadline = it
                }
        val remaining = -deadline.elapsedNow()
        return if (remaining.isPositive()) {
            ScheduleAction.KeepRunning(waitDuration = remaining)
        } else {
            phase = DiscoveryPhase.Settled
            phaseDeadline = null
            settledDeadline = null
            ScheduleAction.KeepStopped(waitDuration = null)
        }
    }

    private fun nextUnconnectedAction(): ScheduleAction =
        when (phase) {
            DiscoveryPhase.Settled -> {
                resetToBurst(withDeadline = true)
                ScheduleAction.KeepRunning(waitDuration = schedule.burstDuration)
            }
            DiscoveryPhase.Quiesced -> ScheduleAction.KeepStopped(waitDuration = null)
            DiscoveryPhase.Burst -> nextBurstAction()
            DiscoveryPhase.Pause -> nextPauseAction()
        }

    private fun nextBurstAction(): ScheduleAction {
        val deadline =
            phaseDeadline
                ?: (timeSource.markNow() + schedule.burstDuration).also { phaseDeadline = it }
        val remaining = -deadline.elapsedNow()
        if (remaining.isPositive()) {
            return ScheduleAction.KeepRunning(waitDuration = remaining)
        }
        return if (burstIndex < schedule.pauseDurations.size) {
            val pause = schedule.pauseDurations[burstIndex++]
            phase = DiscoveryPhase.Pause
            phaseDeadline = timeSource.markNow() + pause
            ScheduleAction.KeepStopped(waitDuration = pause)
        } else {
            phase = DiscoveryPhase.Quiesced
            phaseDeadline = null
            ScheduleAction.KeepStopped(waitDuration = null)
        }
    }

    private fun nextPauseAction(): ScheduleAction {
        val deadline = phaseDeadline
        if (deadline == null || !(-deadline.elapsedNow()).isPositive()) {
            phase = DiscoveryPhase.Burst
            phaseDeadline = timeSource.markNow() + schedule.burstDuration
            return ScheduleAction.KeepRunning(waitDuration = schedule.burstDuration)
        }
        return ScheduleAction.KeepStopped(waitDuration = -deadline.elapsedNow())
    }
}

private sealed interface CallbackEvent<out Ad : Any> {
    data class Register<Ad : Any>(
        val id: Any,
        val listener: MdnsDiscoveryListener<Ad>,
    ) : CallbackEvent<Ad>

    data class Unregister(val id: Any) : CallbackEvent<Nothing>

    data class Discovered<Ad : Any>(val ad: Ad) : CallbackEvent<Ad>

    data class Departed(val peerId: String) : CallbackEvent<Nothing>

    data class Evict(
        val serverPeerId: String,
        val host: String,
        val port: Int,
        val instanceId: String?,
    ) : CallbackEvent<Nothing>

    data object ClearCache : CallbackEvent<Nothing>
}

private class CallbackEventDispatcher<Ad : Any>(
    private val adPeerId: (Ad) -> String,
    private val adMatchesEndpoint:
        (ad: Ad, host: String, port: Int, instanceId: String?) -> Boolean,
) {
    private val activeListeners = LinkedHashMap<Any, MdnsDiscoveryListener<Ad>>()
    private val liveAds = LinkedHashMap<String, Ad>()

    fun handle(event: CallbackEvent<Ad>, cacheEnabled: Boolean) {
        when (event) {
            is CallbackEvent.Register -> handleRegister(event, cacheEnabled)
            is CallbackEvent.Unregister -> activeListeners.remove(event.id)
            is CallbackEvent.Discovered -> handleDiscovered(event.ad, cacheEnabled)
            is CallbackEvent.Departed -> handleDeparted(event.peerId)
            is CallbackEvent.Evict -> handleEvict(event)
            is CallbackEvent.ClearCache -> liveAds.clear()
        }
    }

    private fun handleRegister(event: CallbackEvent.Register<Ad>, cacheEnabled: Boolean) {
        activeListeners[event.id] = event.listener
        if (cacheEnabled) {
            liveAds.values.toList().forEach(event.listener::onDiscovered)
        }
    }

    private fun handleDiscovered(ad: Ad, cacheEnabled: Boolean) {
        if (!cacheEnabled) return
        liveAds[adPeerId(ad)] = ad
        activeListeners.values.toList().forEach { it.onDiscovered(ad) }
    }

    private fun handleDeparted(peerId: String) {
        liveAds.remove(peerId)
        activeListeners.values.toList().forEach { it.onPeerDeparted(peerId) }
    }

    private fun handleEvict(event: CallbackEvent.Evict) {
        val existing = liveAds[event.serverPeerId] ?: return
        if (adMatchesEndpoint(existing, event.host, event.port, event.instanceId)) {
            liveAds.remove(event.serverPeerId)
        }
    }
}

private data class RendezvousKey(val sessionName: String, val roomKey: String?)

private data class CoordinatorState(
    val seams: Map<Any, RendezvousKey> = emptyMap(),
    val connectedSeamIds: Set<Any> = emptySet(),
    val seenRendezvous: List<RendezvousKey> = emptyList(),
    val rearmDeadline: TimeMark? = null,
    val resetRequested: Boolean = true,
    val lastLocalNetworkAccess: Boolean = true,
    val lastDiscoveryEnabled: Boolean = true,
    val isBrowseRunning: Boolean = false,
)

internal enum class MdnsLogLevel {
    Info,
    Warn,
    Error,
}

@OptIn(ExperimentalAtomicApi::class)
internal inline fun <T, R> mutateRef(
    ref: AtomicReference<T>,
    transform: (T) -> Pair<T, R>,
): R {
    while (true) {
        val current = ref.load()
        val (next, result) = transform(current)
        if (next === current || ref.compareAndSet(current, next)) {
            return result
        }
    }
}

/**
 * Coordinates a single shared `discoveries()` + `departures()` subscription across all active mDNS
 * seams on a loom, bounding active browse time during idle and connected states and pausing
 * immediately when discovery is disabled (background/screen-off) or local network access is denied.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class MdnsDiscoveryCoordinator<Ad : Any>(
    private val source: MdnsDiscoverySource<Ad>,
    private val adPeerId: (Ad) -> String,
    private val adMatchesEndpoint:
        (ad: Ad, host: String, port: Int, instanceId: String?) -> Boolean,
    private val localNetworkAccess: StateFlow<Boolean> = MutableStateFlow(true),
    private val discoveryEnabled: StateFlow<Boolean> = MutableStateFlow(true),
    private val schedule: MdnsDiscoverySchedule = MdnsDiscoverySchedule(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val onLog: (level: MdnsLogLevel, message: String, error: Throwable?) -> Unit =
        { _, _, _ ->
        },
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val closed = AtomicBoolean(false)
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val eventChannel = Channel<CallbackEvent<Ad>>(Channel.UNLIMITED)
    private val state =
        AtomicReference(
            CoordinatorState(
                lastLocalNetworkAccess = localNetworkAccess.value,
                lastDiscoveryEnabled = discoveryEnabled.value,
            ),
        )
    private val stateMachine = DiscoveryScheduleStateMachine(schedule, timeSource)

    private val eventDispatcher = CallbackEventDispatcher(adPeerId, adMatchesEndpoint)
    private val _isDiscoveryActive = MutableStateFlow(false)
    val isDiscoveryActive: StateFlow<Boolean> = _isDiscoveryActive.asStateFlow()

    private val activeBrowseJob = AtomicReference<Job?>(null)
    private val controlJob = AtomicReference<Job?>(null)
    private val eventJob = AtomicReference<Job?>(null)

    init {
        eventJob.store(scope.launch(start = CoroutineStart.UNDISPATCHED) { runEventLoop() })
        observeFlag(
            scope = scope,
            flow = localNetworkAccess,
            wakeChannel = wakeChannel,
            onClearCache = { eventChannel.trySend(CallbackEvent.ClearCache) },
        ) { allowed ->
            state.update { current ->
                val prev = current.lastLocalNetworkAccess
                current.copy(
                    lastLocalNetworkAccess = allowed,
                    resetRequested = current.resetRequested || !allowed || !prev,
                )
            }
        }
        observeFlag(
            scope = scope,
            flow = discoveryEnabled,
            wakeChannel = wakeChannel,
            onClearCache = { eventChannel.trySend(CallbackEvent.ClearCache) },
        ) { enabled ->
            state.update { current ->
                val prev = current.lastDiscoveryEnabled
                current.copy(
                    lastDiscoveryEnabled = enabled,
                    resetRequested = current.resetRequested || !enabled || !prev,
                )
            }
        }
        controlJob.store(scope.launch { runControlLoop() })
    }

    fun registerSeam(
        id: Any,
        sessionName: String,
        roomKey: String?,
        listener: MdnsDiscoveryListener<Ad>,
    ) {
        if (closed.load()) return
        val rendezvous = RendezvousKey(sessionName, roomKey)
        val registered =
            mutateRef(state) { current ->
                if (closed.load()) {
                    current to false
                } else {
                    val (nextSeen, isNewRendezvous) =
                        recordSeenRendezvous(
                            current.seenRendezvous,
                            rendezvous,
                            schedule.seenRendezvousLimit,
                        )
                    val rearmFromGap =
                        current.seams.isEmpty() && current.rearmDeadline?.hasPassedNow() == true
                    val wakeForNewRendezvous =
                        isNewRendezvous &&
                            (!current.isBrowseRunning || current.connectedSeamIds.isNotEmpty())
                    current.copy(
                        seams = current.seams + (id to rendezvous),
                        seenRendezvous = nextSeen,
                        rearmDeadline =
                            if (current.seams.isEmpty()) null else current.rearmDeadline,
                        resetRequested =
                            current.resetRequested || rearmFromGap || wakeForNewRendezvous,
                    ) to true
                }
            }
        if (!registered) return
        eventChannel.trySend(CallbackEvent.Register(id, listener))
        wakeChannel.trySend(Unit)
    }

    fun unregisterSeam(id: Any) {
        val rearmDeadline = timeSource.markNow() + schedule.rearmAfterNoSeamsDuration
        state.update { current ->
            if (!current.seams.containsKey(id)) return@update current
            val nextSeams = current.seams - id
            val nextRearmDeadline =
                if (nextSeams.isEmpty() && current.rearmDeadline == null) {
                    rearmDeadline
                } else {
                    current.rearmDeadline
                }
            current.copy(
                seams = nextSeams,
                connectedSeamIds = current.connectedSeamIds - id,
                rearmDeadline = nextRearmDeadline,
            )
        }
        eventChannel.trySend(CallbackEvent.Unregister(id))
        wakeChannel.trySend(Unit)
    }

    fun onLinkStateChanged(seamId: Any, hasConnectedLink: Boolean) {
        if (closed.load()) return
        val shouldWake =
            mutateRef(state) { current ->
                if (!current.seams.containsKey(seamId)) {
                    current to false
                } else {
                    val wasConnected = current.connectedSeamIds.contains(seamId)
                    val changed = if (hasConnectedLink) !wasConnected else wasConnected
                    val next =
                        if (hasConnectedLink) {
                            current.copy(connectedSeamIds = current.connectedSeamIds + seamId)
                        } else {
                            current.copy(
                                connectedSeamIds = current.connectedSeamIds - seamId,
                                resetRequested = current.resetRequested || wasConnected,
                            )
                        }
                    next to changed
                }
            }
        if (shouldWake) wakeChannel.trySend(Unit)
    }

    fun evictEndpoint(serverPeerId: String, host: String, port: Int, instanceId: String?) {
        if (closed.load()) return
        eventChannel.trySend(CallbackEvent.Evict(serverPeerId, host, port, instanceId))
    }

    fun requestDiscovery() {
        if (closed.load()) return
        state.update { it.copy(resetRequested = true) }
        wakeChannel.trySend(Unit)
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        state.update { current ->
            current.copy(
                seams = emptyMap(),
                connectedSeamIds = emptySet(),
                isBrowseRunning = false,
            )
        }
        _isDiscoveryActive.value = false
        activeBrowseJob.exchange(null)?.cancel()
        controlJob.exchange(null)?.cancel()
        eventJob.exchange(null)?.cancel()
        wakeChannel.close()
        eventChannel.close()
        scope.cancel()
    }

    private suspend fun runEventLoop() {
        for (event in eventChannel) {
            if (closed.load()) break
            val snapshot = state.load()
            eventDispatcher.handle(
                event = event,
                cacheEnabled = snapshot.lastLocalNetworkAccess && snapshot.lastDiscoveryEnabled,
            )
        }
    }

    private fun startBrowseIfStopped() {
        if (closed.load()) return
        val newJob =
            scope.launch(start = CoroutineStart.LAZY) {
                val self = coroutineContext[Job]
                try {
                    coroutineScope {
                        val departuresJob = launch {
                            try {
                                runSuspendCatching {
                                    source.departures().collect { peerId ->
                                        eventChannel.trySend(CallbackEvent.Departed(peerId))
                                    }
                                }
                                    .onFailure { err ->
                                        onLog(
                                            MdnsLogLevel.Warn,
                                            "mDNS departure discovery failed",
                                            err,
                                        )
                                    }
                            } finally {
                                this@coroutineScope.cancel()
                            }
                        }
                        val discoveriesJob = launch {
                            try {
                                runSuspendCatching {
                                    source.discoveries().collect { ad ->
                                        eventChannel.trySend(CallbackEvent.Discovered(ad))
                                    }
                                }
                                    .onFailure { err ->
                                        onLog(MdnsLogLevel.Error, "mDNS discovery failed", err)
                                    }
                            } finally {
                                this@coroutineScope.cancel()
                            }
                        }
                        departuresJob.join()
                        discoveriesJob.join()
                    }
                } finally {
                    if (self != null && activeBrowseJob.compareAndSet(self, null)) {
                        state.update { it.copy(isBrowseRunning = false) }
                        _isDiscoveryActive.value = false
                    }
                }
            }
        if (activeBrowseJob.compareAndSet(null, newJob)) {
            state.update { it.copy(isBrowseRunning = true) }
            _isDiscoveryActive.value = true
            newJob.start()
        } else {
            newJob.cancel()
        }
    }

    private suspend fun stopBrowseIfRunning() {
        val job = activeBrowseJob.exchange(null) ?: return
        state.update { it.copy(isBrowseRunning = false) }
        _isDiscoveryActive.value = false
        job.cancelAndJoin()
    }

    private suspend fun runControlLoop() {
        try {
            while (!closed.load()) {
                val snapshot = consumeSnapshot()
                when (
                    val action = stateMachine.nextAction(snapshot, activeBrowseJob.load() != null)
                ) {
                    is ScheduleAction.KeepRunning -> {
                        startBrowseIfStopped()
                        awaitWake(wakeChannel, action.waitDuration)
                    }
                    is ScheduleAction.KeepStopped -> {
                        stopBrowseIfRunning()
                        awaitWake(wakeChannel, action.waitDuration)
                    }
                }
            }
        } finally {
            withContext(NonCancellable) { stopBrowseIfRunning() }
        }
    }

    private fun consumeSnapshot(): LoopSnapshot =
        mutateRef(state) { current ->
            val snapshot =
                LoopSnapshot(
                    canDiscover =
                        !closed.load() &&
                            current.lastLocalNetworkAccess &&
                            current.lastDiscoveryEnabled &&
                            current.seams.isNotEmpty(),
                    hasConnected = current.connectedSeamIds.isNotEmpty(),
                    doReset = current.resetRequested,
                )
            current.copy(resetRequested = false) to snapshot
        }

    companion object {
        private fun observeFlag(
            scope: CoroutineScope,
            flow: StateFlow<Boolean>,
            wakeChannel: Channel<Unit>,
            onClearCache: () -> Unit,
            updateState: (Boolean) -> Unit,
        ) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                flow.collect { value ->
                    if (!value) onClearCache()
                    updateState(value)
                    wakeChannel.trySend(Unit)
                }
            }
        }

        private suspend fun awaitWake(wakeChannel: Channel<Unit>, remaining: Duration?) {
            if (remaining == null) {
                val _ = wakeChannel.receiveCatching()
            } else if (remaining.isPositive()) {
                val _ = withTimeoutOrNull(remaining) { wakeChannel.receiveCatching() }
            }
        }

        private fun recordSeenRendezvous(
            existing: List<RendezvousKey>,
            key: RendezvousKey,
            limit: Int,
        ): Pair<List<RendezvousKey>, Boolean> {
            val isNew = key !in existing
            val updated = existing.filter { it != key } + key
            return (if (updated.size > limit) updated.takeLast(limit) else updated) to isNew
        }
    }
}
