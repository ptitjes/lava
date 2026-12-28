package io.github.ptitjes.lava.core.sync

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.DelegatedScopeLevel
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.di.CoreLifecycle
import io.github.ptitjes.lava.core.foundation.di.CoreScope
import io.github.ptitjes.lava.core.identity.ContactStore
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.net.NetworkRoomManager
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsStore
import io.github.ptitjes.lava.core.tree.TreeStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.session.Liveness

/**
 * Concrete implementation of [NetworkDiagnosticsService] tracking active rooms, peer metrics, and
 * orchestrating anti-entropy resync passes.
 */
@SingleIn(CoreScope::class)
@ContributesBinding(CoreScope::class, binding = binding<NetworkDiagnosticsService>())
public class LavaNetworkDiagnosticsService(
    private val syncCoordinator: SyncCoordinator,
    private val networkRoomManager: NetworkRoomManager,
    private val treeStore: TreeStore,
    private val settingsStore: SettingsStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    lifecycle: CoreLifecycle = CoreLifecycle(),
    private val hubConnectionStatusTracker: HubConnectionStatusTracker =
        HubConnectionStatusTracker(),
    private val contactStore: ContactStore? = null,
    private val accessPolicyStore: AccessPolicyStore? = null,
    private val identityStore: IdentityStore? = null,
) : NetworkDiagnosticsService, AutoCloseable {

    @Inject
    public constructor(
        syncCoordinator: SyncCoordinator,
        networkRoomManager: NetworkRoomManager,
        treeStore: TreeStore,
        settingsStore: SettingsStore,
        dispatcher: CoroutineDispatcher,
        lifecycle: CoreLifecycle,
        hubConnectionStatusTracker: HubConnectionStatusTracker,
        contactStore: ContactStore,
        accessPolicyStore: AccessPolicyStore,
        identityStore: IdentityStore,
        @Suppress("UNUSED_PARAMETER") config: CoreConfig,
    ) : this(
        syncCoordinator = syncCoordinator,
        networkRoomManager = networkRoomManager,
        treeStore = treeStore,
        settingsStore = settingsStore,
        dispatcher = dispatcher,
        lifecycle = lifecycle,
        hubConnectionStatusTracker = hubConnectionStatusTracker,
        contactStore = contactStore,
        accessPolicyStore = accessPolicyStore,
        identityStore = identityStore,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _syncState =
        MutableStateFlow(
            NetworkSyncState(
                isConnected = false,
                connectedPeerCount = 0,
                activeRooms = emptyList(),
                transportMode = NetworkTransportMode.Offline,
                activePlies = listOf("mdns"),
                isHubConfigured = false,
                pendingSyncOperations = 0,
            ),
        )
    override val syncState: StateFlow<NetworkSyncState> = _syncState.asStateFlow()

    private val _manualPeerMetrics = MutableStateFlow<Map<ReplicaId, PeerMetricsState>>(emptyMap())
    private val _peerMetrics = MutableStateFlow<Map<ReplicaId, PeerMetricsState>>(emptyMap())
    private val _manualChannelMetrics = MutableStateFlow<List<ChannelSyncMetricsState>>(emptyList())
    private val _channelMetrics = MutableStateFlow<List<ChannelSyncMetricsState>>(emptyList())
    private val policyVersionFlow = MutableStateFlow(0L)
    override val peerMetrics: StateFlow<Map<ReplicaId, PeerMetricsState>> =
        _peerMetrics.asStateFlow()
    override val channelMetrics: StateFlow<List<ChannelSyncMetricsState>> =
        _channelMetrics.asStateFlow()

    init {
        lifecycle.registerCloseable { close() }
        if (accessPolicyStore != null) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                accessPolicyStore.accessPolicyEvents.collect {
                    policyVersionFlow.update { it + 1L }
                }
            }
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        val roomsWithRosters =
            networkRoomManager.activeRooms
                .flatMapLatest { rooms ->
                    if (rooms.isEmpty()) {
                        flowOf(emptyMap())
                    } else {
                        val roomFlows =
                            rooms.entries.map { (channelId, room) ->
                                room.roster.map { roster -> channelId to (room to roster) }
                            }
                        combine(roomFlows) { pairs -> pairs.toMap() }
                    }
                }
                .stateIn(scope, SharingStarted.Eagerly, emptyMap())

        scope.launch {
            val hubSettingsFlow = settingsStore.slice(HubSettings.Key).state

            val hubStateFlow = combine(hubSettingsFlow, hubConnectionStatusTracker.status, ::Pair)

            val hubAndPolicyFlow = combine(hubStateFlow, policyVersionFlow, ::Pair)

            combine(
                    syncCoordinator.syncState,
                    roomsWithRosters,
                    _manualPeerMetrics,
                    hubAndPolicyFlow,
                ) { scState, rooms, manualPeers, hubAndPolicy ->
                    val (hubSettings, rawHubStatus) = hubAndPolicy.first
                    val activeRoomIds = (rooms.keys + scState.activeRooms).distinct()
                    val isConnected = scState.isConnected || rooms.isNotEmpty()
                    val mode =
                        if (isConnected) NetworkTransportMode.DirectP2P
                        else NetworkTransportMode.Offline

                    val isHubConfigured = hubSettings.isConfigured
                    val hubConnectionStatus =
                        when {
                            !isHubConfigured -> HubConnectionStatus.Unconfigured
                            rawHubStatus is HubConnectionStatus.Unconfigured ->
                                HubConnectionStatus.Idle
                            else -> rawHubStatus
                        }
                    val activePlies = buildList {
                        add("mdns")
                        if (isHubConfigured) {
                            add("hub")
                        }
                    }

                    val derivedPeers = buildDerivedPeerMetrics(rooms)

                    val mergedPeers = derivedPeers + manualPeers
                    _peerMetrics.value = mergedPeers

                    val connectedPeerCount =
                        maxOf(
                            scState.connectedPeerCount,
                            mergedPeers.values.count { it.isConnected },
                        )

                    _syncState.update { current ->
                        current.copy(
                            isConnected = isConnected,
                            activeRooms = activeRoomIds,
                            connectedPeerCount = connectedPeerCount,
                            transportMode = mode,
                            activePlies = activePlies,
                            isHubConfigured = isHubConfigured,
                            hubConnectionStatus = hubConnectionStatus,
                        )
                    }
                }
                .collect {}
        }

        scope.launch {
            @Suppress("USELESS_ELVIS")
            val channelTrafficFlow =
                networkRoomManager.channelTraffic ?: MutableStateFlow(emptyMap())

            combine(roomsWithRosters, channelTrafficFlow, _manualChannelMetrics) {
                    rooms,
                    traffic,
                    manual ->
                    val derivedByChannel =
                        rooms.entries.associate { (channelId, pair) ->
                            val (_, roster) = pair
                            val channelType =
                                when {
                                    channelId.startsWith("lava:user:") -> "User"
                                    channelId.startsWith("lava:root:") -> "Root"
                                    else -> "Document"
                                }
                            val peerCount = roster.size
                            val status =
                                if (peerCount > 0) {
                                    val suffix = if (peerCount == 1) "peer" else "peers"
                                    "Synced ($peerCount $suffix)"
                                } else {
                                    "Active"
                                }
                            val channelStats = traffic[channelId]
                            channelId to
                                ChannelSyncMetricsState(
                                    channelId = channelId,
                                    channelType = channelType,
                                    messagesSent = channelStats?.messagesSent ?: 0L,
                                    messagesReceived = channelStats?.messagesReceived ?: 0L,
                                    syncStatus = status,
                                )
                        }
                    val merged = LinkedHashMap(derivedByChannel)
                    for (entry in manual) {
                        merged[entry.channelId] = entry
                    }
                    merged.values.toList()
                }
                .collect { mergedChannelMetrics ->
                    _channelMetrics.value = mergedChannelMetrics
                }
        }
    }

    private suspend fun buildDerivedPeerMetrics(
        rooms:
            Map<String, Pair<us.tractat.kuilt.session.Room, Set<us.tractat.kuilt.session.Member>>>,
    ): Map<ReplicaId, PeerMetricsState> {
        val peerEntriesByReplica =
            rooms.entries
                .flatMap { (channelId, pair) -> pair.second.map { member -> channelId to member } }
                .groupBy { (_, member) -> ReplicaId(member.persona?.value ?: member.key.value) }

        return peerEntriesByReplica.mapValues { (replicaId, entries) ->
            val channels = entries.map { (channelId, _) -> channelId }.distinct()
            val isPeerConnected = entries.any { (_, member) ->
                member.liveness is Liveness.Connected
            }
            val memberPersonaId = entries.firstNotNullOfOrNull { (_, member) ->
                member.persona?.value
            }
            val displayName = resolvePeerDisplayName(replicaId, memberPersonaId, entries)
            val delegation = resolvePeerDelegationDisplay(memberPersonaId, channels, rooms)
            PeerMetricsState(
                peerId = replicaId,
                displayName = displayName,
                isConnected = isPeerConnected,
                transportMode = NetworkTransportMode.DirectP2P,
                activeChannels = channels,
                personaId = memberPersonaId,
                actingForPersonaId = delegation?.issuerPersonaId,
                actingForDisplayName = delegation?.issuerDisplayName,
            )
        }
    }

    private fun resolvePeerDisplayName(
        replicaId: ReplicaId,
        memberPersonaId: String?,
        entries: List<Pair<String, us.tractat.kuilt.session.Member>>,
    ): String {
        val contactDisplayName = memberPersonaId?.let { pId ->
            contactStore?.contacts?.value?.get(pId)?.displayName
        }
        return contactDisplayName?.takeIf { it.isNotBlank() }
            ?: entries.firstNotNullOfOrNull { (_, member) ->
                member.identity.displayName.takeIf { it.isNotBlank() }
            }
            ?: memberPersonaId
            ?: replicaId.value
    }

    private suspend fun resolvePeerDelegationDisplay(
        memberPersonaId: String?,
        channels: List<String>,
        rooms:
            Map<String, Pair<us.tractat.kuilt.session.Room, Set<us.tractat.kuilt.session.Member>>>,
    ): VerifiedDelegationDisplay? {
        if (memberPersonaId == null || accessPolicyStore == null) return null
        for (channelId in channels) {
            if (!channelId.startsWith("lava:root:")) continue
            val rootId = RootId(channelId.removePrefix("lava:root:"))
            val roster = rooms[channelId]?.second?.toList().orEmpty()
            val delegation =
                SyncAttributionSupport.resolveVerifiedDelegationDisplay(
                    rootId = rootId,
                    personaId = memberPersonaId,
                    requiredLevel = DelegatedScopeLevel.READ,
                    accessPolicyStore = accessPolicyStore,
                    identityStore = identityStore,
                    contactStore = contactStore,
                    settingsStore = settingsStore,
                    roster = roster,
                )
            if (delegation != null) return delegation
        }
        return null
    }

    override suspend fun forceResync(rootId: RootId?): Unit =
        withContext(dispatcher) {
            if (rootId != null) {
                syncCoordinator.triggerAntiEntropyResync(rootId)
            } else {
                val roots = treeStore.roots.value
                for (root in roots) {
                    syncCoordinator.triggerAntiEntropyResync(root.rootId)
                }
            }
        }

    override suspend fun triggerAntiEntropyResync(rootId: RootId): Unit =
        withContext(dispatcher) {
            forceResync(rootId)
        }

    override suspend fun updatePeerMetrics(peerId: ReplicaId, metrics: PeerMetricsState): Unit =
        withContext(dispatcher) {
            _manualPeerMetrics.update { current -> current + (peerId to metrics) }
            _peerMetrics.update { current -> current + (peerId to metrics) }
            val peerCount = _peerMetrics.value.values.count { it.isConnected }
            _syncState.update { current ->
                current.copy(connectedPeerCount = peerCount)
            }
        }

    override suspend fun removePeerMetrics(peerId: ReplicaId): Unit =
        withContext(dispatcher) {
            _manualPeerMetrics.update { current -> current - peerId }
            _peerMetrics.update { current -> current - peerId }
            val peerCount = _peerMetrics.value.values.count { it.isConnected }
            _syncState.update { current ->
                current.copy(connectedPeerCount = peerCount)
            }
        }

    override suspend fun updateChannelMetrics(channelMetrics: List<ChannelSyncMetricsState>): Unit =
        withContext(dispatcher) {
            _manualChannelMetrics.value = channelMetrics
            _channelMetrics.update { current ->
                val merged = LinkedHashMap(current.associateBy { it.channelId })
                for (entry in channelMetrics) {
                    merged[entry.channelId] = entry
                }
                merged.values.toList()
            }
        }

    override fun close() {
        scope.cancel()
    }
}
