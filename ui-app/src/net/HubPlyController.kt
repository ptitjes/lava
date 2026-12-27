package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.HubConnectionStatusTracker
import io.ktor.client.HttpClient
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom

/**
 * Coordinates the dynamic Hub ply lifecycle for a [CompositeLoom]: observes [HubSettings], tears
 * down stale [LavaHubLinkLoom] instances, swaps the `hub` ply in [pliesFlow], and reports live
 * [HubConnectionStatus].
 */
@OptIn(ExperimentalAtomicApi::class)
internal class HubPlyController(
    private val basePlies: List<Pair<PlyId, Loom>>,
    private val selfPeerId: PeerId,
    private var settingsStore: SettingsStore? = null,
    private val dispatcher: CoroutineDispatcher,
    private var statusTracker: HubConnectionStatusTracker? = null,
    private val httpClientFactory: (HubEndpoint) -> HttpClient = { endpoint ->
        createHubHttpClient(endpoint.pinnedCaCertificate)
    },
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateMutex = Mutex()
    private var currentBasePlies: List<Pair<PlyId, Loom>> = basePlies
    private val _pliesFlow = MutableStateFlow(basePlies)
    public val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>> = _pliesFlow.asStateFlow()

    private var collectorJob: Job? = null
    private var currentHubLoom: LavaHubLinkLoom? = null
    private var currentEndpoint: HubEndpoint? = null
    private var lastStatus: HubConnectionStatus = HubConnectionStatus.Unconfigured
    private var initialized = false
    private val closed = AtomicBoolean(false)

    public fun attachStatusTracker(tracker: HubConnectionStatusTracker) {
        statusTracker = tracker
        tracker.update(lastStatus)
    }

    public fun attachSettingsStore(store: SettingsStore) {
        if (settingsStore === store && collectorJob != null) return
        settingsStore = store
        start()
    }

    private fun updateStatus(status: HubConnectionStatus) {
        if (closed.load()) return
        lastStatus = status
        statusTracker?.update(status)
    }

    public suspend fun updateBasePlies(newBasePlies: List<Pair<PlyId, Loom>>) {
        stateMutex.withLock {
            currentBasePlies = newBasePlies
            _pliesFlow.value =
                currentHubLoom?.let { newBasePlies + (PlyId("hub") to it) } ?: newBasePlies
        }
    }

    @Suppress("TooGenericExceptionCaught")
    public fun start() {
        if (closed.load()) return
        val activeSettingsStore = settingsStore ?: return
        collectorJob?.cancel()
        collectorJob = scope.launch {
            activeSettingsStore.slice(HubSettings.Key).state.collect { hubSettings ->
                val endpoint = hubSettings.toEndpoint()
                if (initialized && endpoint == currentEndpoint) return@collect
                initialized = true
                currentEndpoint = endpoint

                val nextStatus = stateMutex.withLock {
                    currentHubLoom?.let { old ->
                        val _ = runCatching { old.close() }
                    }
                    currentHubLoom = null

                    if (endpoint != null) {
                        val hubClient =
                            try {
                                httpClientFactory(endpoint)
                            } catch (c: CancellationException) {
                                throw c
                            } catch (e: Exception) {
                                _pliesFlow.value = currentBasePlies
                                return@withLock HubConnectionStatus.Error(
                                    reason = e.message ?: "Hub client initialization failed",
                                )
                            }
                        val hubLoom =
                            LavaHubLinkLoom(
                                endpoint = endpoint,
                                httpClient = hubClient,
                                selfPeerId = selfPeerId,
                                dispatcher = dispatcher,
                                onStatusChange = { status -> updateStatus(status) },
                            )
                        currentHubLoom = hubLoom
                        _pliesFlow.value = currentBasePlies + (PlyId("hub") to hubLoom)
                        HubConnectionStatus.Idle
                    } else {
                        _pliesFlow.value = currentBasePlies
                        HubConnectionStatus.Unconfigured
                    }
                }
                updateStatus(nextStatus)
            }
        }
    }

    override fun close() {
        closed.store(true)
        scope.cancel()
        currentHubLoom?.let { old ->
            val _ = runCatching { old.close() }
        }
        currentHubLoom = null
        lastStatus = HubConnectionStatus.Unconfigured
        statusTracker?.update(HubConnectionStatus.Unconfigured)
    }
}

internal class DynamicCompositeLoom(
    private val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>>,
    private val closeableResources: List<AutoCloseable> = emptyList(),
    internal val hubPlyController: HubPlyController? = null,
) : Loom by CompositeLoom(plies = pliesFlow), AutoCloseable {
    override fun close() {
        for ((_, ply) in pliesFlow.value) {
            if (ply is AutoCloseable) {
                val _ = runCatching { ply.close() }
            }
        }
        for (resource in closeableResources) {
            val _ = runCatching { resource.close() }
        }
    }
}
