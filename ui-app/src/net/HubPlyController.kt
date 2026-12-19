package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.github.ptitjes.lava.core.sync.HubConnectionStatusTracker
import io.ktor.client.HttpClient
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
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.composite.CompositeLoom

/**
 * Coordinates the dynamic Hub ply lifecycle for a [CompositeLoom]: observes [HubSettings], tears
 * down stale [LavaHubLinkLoom] instances, swaps the `hub` ply in [pliesFlow], and reports live
 * [HubConnectionStatus].
 */
public class HubPlyController(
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
    private val _pliesFlow = MutableStateFlow(basePlies)
    public val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>> = _pliesFlow.asStateFlow()

    private var collectorJob: Job? = null
    private var currentHubLoom: LavaHubLinkLoom? = null
    private var currentEndpoint: HubEndpoint? = null
    private var lastStatus: HubConnectionStatus = HubConnectionStatus.Unconfigured
    private var initialized = false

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
        lastStatus = status
        statusTracker?.update(status)
    }

    @Suppress("TooGenericExceptionCaught")
    public fun start() {
        val activeSettingsStore = settingsStore ?: return
        collectorJob?.cancel()
        collectorJob = scope.launch {
            activeSettingsStore.slice(HubSettings.Key).state.collect { hubSettings ->
                val endpoint = hubSettings.toEndpoint()
                if (initialized && endpoint == currentEndpoint) return@collect
                initialized = true
                currentEndpoint = endpoint

                currentHubLoom?.let { old ->
                    val _ = runCatching { old.close() }
                }
                currentHubLoom = null

                val newPlies = basePlies.toMutableList()
                if (endpoint != null) {
                    val hubClient =
                        try {
                            httpClientFactory(endpoint)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            _pliesFlow.value = basePlies
                            updateStatus(
                                HubConnectionStatus.Error(
                                    reason = e.message ?: "Hub client initialization failed",
                                ),
                            )
                            return@collect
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
                    newPlies.add(PlyId("hub") to hubLoom)
                    _pliesFlow.value = newPlies
                    updateStatus(HubConnectionStatus.Idle)
                } else {
                    _pliesFlow.value = newPlies
                    updateStatus(HubConnectionStatus.Unconfigured)
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        currentHubLoom?.let { old ->
            val _ = runCatching { old.close() }
        }
        currentHubLoom = null
        updateStatus(HubConnectionStatus.Unconfigured)
    }
}

public class DynamicCompositeLoom(
    private val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>>,
    private val closeableResources: List<AutoCloseable> = emptyList(),
    public val hubPlyController: HubPlyController? = null,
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
