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
    private val onLog: (level: String, message: String, error: Throwable?) -> Unit = { _, _, _ -> },
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val closed = AtomicBoolean(false)
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val state =
        AtomicReference(
            CoordinatorState<Ad>(
                lastLocalNetworkAccess = localNetworkAccess.value,
                lastDiscoveryEnabled = discoveryEnabled.value,
            ),
        )
    private val stateMachine = DiscoveryScheduleStateMachine(schedule, timeSource)

    private val _isDiscoveryActive = MutableStateFlow(false)
    val isDiscoveryActive: StateFlow<Boolean> = _isDiscoveryActive.asStateFlow()

    private var activeBrowseJob: Job? = null
    private var controlJob: Job? = null

    init {
        observeFlag(scope, localNetworkAccess, state, wakeChannel) { current, allowed ->
            val prev = current.lastLocalNetworkAccess
            current.copy(
                lastLocalNetworkAccess = allowed,
                resetRequested = current.resetRequested || !allowed || !prev,
                cachedAds = if (!allowed) emptyMap() else current.cachedAds,
            )
        }
        observeFlag(scope, discoveryEnabled, state, wakeChannel) { current, enabled ->
            val prev = current.lastDiscoveryEnabled
            current.copy(
                lastDiscoveryEnabled = enabled,
                resetRequested = current.resetRequested || !enabled || !prev,
                cachedAds = if (!enabled) emptyMap() else current.cachedAds,
            )
        }
        controlJob = scope.launch { runControlLoop() }
    }

    fun registerSeam(
        id: Any,
        sessionName: String,
        roomKey: String?,
        listener: MdnsDiscoveryListener<Ad>,
    ) {
        if (closed.load()) return
        val rendezvous = RendezvousKey(sessionName, roomKey)
        var snapshotToReplay: List<Ad> = emptyList()
        state.update { current ->
            if (closed.load()) {
                snapshotToReplay = emptyList()
                return@update current
            }
            val (nextSeen, isNewRendezvous) =
                recordSeenRendezvous(
                    current.seenRendezvous,
                    rendezvous,
                    schedule.seenRendezvousLimit,
                )
            val rearmFromGap =
                current.seams.isEmpty() &&
                    (current.lastNoSeamMark?.elapsedNow() ?: Duration.ZERO) >=
                        schedule.rearmAfterNoSeamsDuration &&
                    current.lastNoSeamMark != null
            val wakeForNewRendezvous =
                isNewRendezvous &&
                    (!_isDiscoveryActive.value || current.connectedSeamIds.isNotEmpty())
            snapshotToReplay =
                if (localNetworkAccess.value && discoveryEnabled.value) {
                    current.cachedAds.values.toList()
                } else {
                    emptyList()
                }
            current.copy(
                seams = current.seams + (id to RegisteredSeam(id, rendezvous, listener)),
                seenRendezvous = nextSeen,
                lastNoSeamMark = if (current.seams.isEmpty()) null else current.lastNoSeamMark,
                resetRequested = current.resetRequested || rearmFromGap || wakeForNewRendezvous,
            )
        }
        snapshotToReplay.forEach(listener::onDiscovered)
        wakeChannel.trySend(Unit)
    }

    fun unregisterSeam(id: Any) {
        state.update { current ->
            if (!current.seams.containsKey(id)) return@update current
            val nextSeams = current.seams - id
            val nextNoSeamMark =
                if (nextSeams.isEmpty() && current.lastNoSeamMark == null) {
                    timeSource.markNow()
                } else {
                    current.lastNoSeamMark
                }
            current.copy(
                seams = nextSeams,
                connectedSeamIds = current.connectedSeamIds - id,
                lastNoSeamMark = nextNoSeamMark,
            )
        }
        wakeChannel.trySend(Unit)
    }

    fun onLinkStateChanged(seamId: Any, hasConnectedLink: Boolean) {
        if (closed.load()) return
        var shouldWake = false
        state.update { current ->
            if (!current.seams.containsKey(seamId)) {
                shouldWake = false
                return@update current
            }
            val wasConnected = current.connectedSeamIds.contains(seamId)
            shouldWake = if (hasConnectedLink) !wasConnected else wasConnected
            if (hasConnectedLink) {
                current.copy(connectedSeamIds = current.connectedSeamIds + seamId)
            } else {
                current.copy(
                    connectedSeamIds = current.connectedSeamIds - seamId,
                    resetRequested = current.resetRequested || wasConnected,
                )
            }
        }
        if (shouldWake) wakeChannel.trySend(Unit)
    }

    fun evictEndpoint(serverPeerId: String, host: String, port: Int, instanceId: String?) {
        state.update { current ->
            val existing = current.cachedAds[serverPeerId] ?: return@update current
            if (adMatchesEndpoint(existing, host, port, instanceId)) {
                current.copy(cachedAds = current.cachedAds - serverPeerId)
            } else {
                current
            }
        }
    }

    fun requestDiscovery() {
        if (closed.load()) return
        state.update { it.copy(resetRequested = true) }
        wakeChannel.trySend(Unit)
    }

    override fun close() {
        if (!closed.compareAndSet(expectedValue = false, newValue = true)) return
        state.update { current ->
            current.copy(seams = emptyMap(), connectedSeamIds = emptySet(), cachedAds = emptyMap())
        }
        _isDiscoveryActive.value = false
        activeBrowseJob?.cancel()
        activeBrowseJob = null
        controlJob?.cancel()
        controlJob = null
        wakeChannel.close()
        scope.cancel()
    }

    private fun dispatchDiscoveryEvent(ad: Ad? = null, departedPeerId: String? = null) {
        if (closed.load()) return
        var listeners: List<MdnsDiscoveryListener<Ad>> = emptyList()
        if (ad != null) {
            if (!localNetworkAccess.value || !discoveryEnabled.value) return
            val key = adPeerId(ad)
            state.update { current ->
                if (closed.load() || !localNetworkAccess.value || !discoveryEnabled.value) {
                    listeners = emptyList()
                    return@update current
                }
                listeners = current.seams.values.map { it.listener }
                current.copy(cachedAds = current.cachedAds + (key to ad))
            }
            listeners.forEach { it.onDiscovered(ad) }
        } else if (departedPeerId != null) {
            state.update { current ->
                if (closed.load()) {
                    listeners = emptyList()
                    return@update current
                }
                listeners = current.seams.values.map { it.listener }
                current.copy(cachedAds = current.cachedAds - departedPeerId)
            }
            listeners.forEach { it.onPeerDeparted(departedPeerId) }
        }
    }

    private fun startBrowseIfStopped() {
        if (activeBrowseJob != null || closed.load()) return
        _isDiscoveryActive.value = true
        activeBrowseJob = scope.launch {
            try {
                coroutineScope {
                    launch {
                        runSuspendCatching {
                            source.departures().collect { peerId ->
                                dispatchDiscoveryEvent(departedPeerId = peerId)
                            }
                        }
                            .onFailure { err ->
                                onLog("W", "mDNS departure discovery failed", err)
                            }
                    }
                    launch {
                        runSuspendCatching {
                            source.discoveries().collect { ad ->
                                dispatchDiscoveryEvent(ad = ad)
                            }
                        }
                            .onFailure { err ->
                                onLog("E", "mDNS discovery failed", err)
                            }
                    }
                }
            } finally {
                _isDiscoveryActive.value = false
            }
        }
    }

    private suspend fun stopBrowseIfRunning() {
        val job = activeBrowseJob ?: return
        activeBrowseJob = null
        _isDiscoveryActive.value = false
        job.cancelAndJoin()
    }

    private suspend fun runControlLoop() {
        try {
            while (!closed.load()) {
                val snapshot = consumeSnapshot()
                when (val action = stateMachine.nextAction(snapshot, activeBrowseJob != null)) {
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

    private fun consumeSnapshot(): LoopSnapshot {
        var snapshot = LoopSnapshot(canDiscover = false, hasConnected = false, doReset = false)
        state.update { current ->
            snapshot =
                LoopSnapshot(
                    canDiscover =
                        !closed.load() &&
                            localNetworkAccess.value &&
                            discoveryEnabled.value &&
                            current.seams.isNotEmpty(),
                    hasConnected = current.connectedSeamIds.isNotEmpty(),
                    doReset = current.resetRequested,
                )
            current.copy(resetRequested = false)
        }
        return snapshot
    }

    private data class RendezvousKey(val sessionName: String, val roomKey: String?)

    private data class RegisteredSeam<Ad : Any>(
        val id: Any,
        val rendezvous: RendezvousKey,
        val listener: MdnsDiscoveryListener<Ad>,
    )

    private data class CoordinatorState<Ad : Any>(
        val seams: Map<Any, RegisteredSeam<Ad>> = emptyMap(),
        val connectedSeamIds: Set<Any> = emptySet(),
        val cachedAds: Map<String, Ad> = emptyMap(),
        val seenRendezvous: List<RendezvousKey> = emptyList(),
        val lastNoSeamMark: TimeMark? = null,
        val resetRequested: Boolean = true,
        val lastLocalNetworkAccess: Boolean = true,
        val lastDiscoveryEnabled: Boolean = true,
    )

    companion object {
        @OptIn(ExperimentalAtomicApi::class)
        private fun <S> observeFlag(
            scope: CoroutineScope,
            flow: StateFlow<Boolean>,
            state: AtomicReference<S>,
            wakeChannel: Channel<Unit>,
            reducer: (S, Boolean) -> S,
        ) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                flow.collect { value ->
                    state.update { current -> reducer(current, value) }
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
