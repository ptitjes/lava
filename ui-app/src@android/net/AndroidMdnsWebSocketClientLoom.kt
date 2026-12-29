@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package io.github.ptitjes.lava.net

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.websocket.CloseReason as KtorCloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.net.Inet4Address
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import us.tractat.kuilt.core.CloseReason
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.PeerNotConnected
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.SeamState
import us.tractat.kuilt.core.Swatch
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.TransportRole
import us.tractat.kuilt.identity.DeviceKeyStore
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.mdns.MDNSAdvertisement
import us.tractat.kuilt.mdns.MDNSServiceType
import us.tractat.kuilt.websocket.DeviceProofDialer
import us.tractat.kuilt.websocket.KtorDeviceProof
import us.tractat.kuilt.websocket.tls.pinnedTlsHttpClient

/**
 * Android mDNS (NSD) + pinned-TLS WebSocket client [Loom] ply.
 *
 * Discovers LAN peers advertising `_lava._tcp` via Android's [NsdManager] (using
 * [MdnsServiceBrowser] with cancellable API 34+ `ServiceInfoCallback` and a timeout-bounded legacy
 * `resolveService` fallback) and connects to matching peers over pinned TLS WebSockets
 * authenticated with [DeviceProofDialer].
 */
internal class AndroidMdnsWebSocketClientLoom(
    public val selfPeerId: PeerId = PeerId("mdns-android-${UUID.randomUUID()}"),
    private val nsdManager: NsdManager,
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
    private val localNetworkAccess: StateFlow<Boolean> = MutableStateFlow(true),
    private val discoveryEnabled: StateFlow<Boolean> = MutableStateFlow(true),
    private val discoverySchedule: MdnsDiscoverySchedule = MdnsDiscoverySchedule(),
    discoveryDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Loom, AutoCloseable {

    private val activeSeams = CopyOnWriteArrayList<AndroidMdnsWebSocketClientSeam>()
    private val closed = AtomicBoolean(false)
    private val pinnedClients = ConcurrentHashMap<String, HttpClient>()

    private val nsdBrowser by lazy {
        MdnsServiceBrowser(
            serviceType = MDNSServiceType(LavaRendezvous.SERVICE_TYPE).forNsd(),
            platform = AndroidNsdPlatformBackend(nsdManager, discoveryDispatcher.asExecutor()),
            dispatcher = discoveryDispatcher,
            onLog = ::logMdns,
        )
    }

    private val discoveryCoordinator =
        MdnsDiscoveryCoordinator(
            source =
                object : MdnsDiscoverySource<MDNSAdvertisement> {
                    override fun discoveries(): Flow<MDNSAdvertisement> =
                        nsdBrowser.discoveries().mapNotNull { it.toAdvertisement() }

                    override fun departures(): Flow<String> = nsdBrowser.departures()
                },
            adPeerId = { it.serverPeerId.value },
            adMatchesEndpoint = { ad, host, port, instanceId ->
                ad.host == host &&
                    ad.port == port &&
                    ad.txtExtensions[MDNS_TXT_INSTANCE] == instanceId
            },
            localNetworkAccess = localNetworkAccess,
            discoveryEnabled = discoveryEnabled,
            schedule = discoverySchedule,
            dispatcher = discoveryDispatcher,
            onLog = ::logMdns,
        )

    private fun getPinnedClient(fingerprint: String): HttpClient =
        pinnedClients.computeIfAbsent(fingerprint) { pin ->
            pinnedTlsHttpClient(pin)
        }

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
            availability =
                when {
                    closed.get() ->
                        FabricAvailability.Unavailable("AndroidMdnsWebSocketClientLoom closed")
                    !localNetworkAccess.value ->
                        FabricAvailability.Unavailable("ACCESS_LOCAL_NETWORK permission not granted")
                    else -> FabricAvailability.Available
                },
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val (sessionName, roomKey) =
            when (rendezvous) {
                is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
                is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
            }

        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val (seam, reused) =
            synchronized(activeSeams) {
                check(!closed.get()) { "AndroidMdnsWebSocketClientLoom is closed" }
                val existing =
                    findReusableMdnsSeam(
                        seams = activeSeams,
                        selfId = effectiveSelfId.value,
                        sessionName = sessionName,
                        roomKey = roomKey,
                        isClosed = { it.isClosed.get() },
                        keyOf = {
                            MdnsSeamKey(
                                selfId = it.selfId.value,
                                sessionName = it.sessionName,
                                roomKey = it.roomKey,
                            )
                        },
                    )
                if (existing != null) {
                    existing to true
                } else {
                    val created =
                        AndroidMdnsWebSocketClientSeam(
                            selfId = effectiveSelfId,
                            sessionName = sessionName,
                            roomKey = roomKey,
                            deviceKeyStore = deviceKeyStore,
                            getPinnedClient = ::getPinnedClient,
                            discoveryCoordinator = discoveryCoordinator,
                            localNetworkAccess = localNetworkAccess,
                            onClosed = { closedSeam ->
                                synchronized(activeSeams) { activeSeams.remove(closedSeam) }
                            },
                        )
                    activeSeams.add(created)
                    created to false
                }
            }
        if (!reused) {
            seam.startDiscovery()
        }
        return seam
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val toClose =
                synchronized(activeSeams) {
                    val snapshot = activeSeams.toList()
                    activeSeams.clear()
                    snapshot
                }
            for (seam in toClose) {
                seam.closeSync(CloseReason.Normal)
            }
            discoveryCoordinator.close()
            pinnedClients.values.forEach {
                val _ = runCatching { it.close() }
            }
            pinnedClients.clear()
        }
    }
}

private const val TAG = "LavaMdnsClient"

private fun logMdns(level: MdnsLogLevel, message: String, error: Throwable?) {
    when (level) {
        MdnsLogLevel.Warn -> Log.w(TAG, message, error)
        MdnsLogLevel.Error -> Log.e(TAG, message, error)
        MdnsLogLevel.Info -> Log.i(TAG, message, error)
    }
}

internal val RESERVED_TXT_KEYS: Set<String> =
    setOf(
        MDNSAdvertisement.TXT_KEY_PEER_ID,
        MDNSAdvertisement.TXT_KEY_WS_PATH,
        MDNSAdvertisement.TXT_KEY_PROTOCOL_VERSION,
        MDNSAdvertisement.TXT_KEY_HOST_OS,
        MDNSAdvertisement.TXT_KEY_FABRICS,
        MDNSAdvertisement.TXT_KEY_MC_PEER,
        MDNSAdvertisement.TXT_KEY_ROOM,
    )

internal fun NsdServiceRecord.toAdvertisement(): MDNSAdvertisement? {
    val peerId = attributes[MDNSAdvertisement.TXT_KEY_PEER_ID] ?: return null
    val resolvedHost = host ?: return null
    return MDNSAdvertisement(
        host = resolvedHost,
        port = port,
        serverPeerId = PeerId(peerId),
        sessionName = serviceName,
        wsPath = attributes[MDNSAdvertisement.TXT_KEY_WS_PATH] ?: MDNSAdvertisement.DEFAULT_WS_PATH,
        hostOs =
            attributes[MDNSAdvertisement.TXT_KEY_HOST_OS]
                ?.let { MDNSAdvertisement.HostOs.fromTxt(it) },
        fabrics = attributes[MDNSAdvertisement.TXT_KEY_FABRICS],
        mcPeer = attributes[MDNSAdvertisement.TXT_KEY_MC_PEER],
        txtExtensions = attributes.filterKeys { it !in RESERVED_TXT_KEYS },
        roomKey = attributes[MDNSAdvertisement.TXT_KEY_ROOM],
    )
}

private class AndroidNsdServiceHandle(val info: NsdServiceInfo) : NsdServiceHandle {
    override val name: String = info.serviceName
}

private class AndroidNsdPlatformBackend(
    private val nsdManager: NsdManager,
    private val executor: Executor,
) : NsdPlatformBackend {

    override val supportsServiceInfoCallback: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    override fun discover(
        serviceType: String,
        listener: NsdPlatformBackend.DiscoveryCallbacks,
    ): NsdStopHandle {
        val discoveryListener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String) = Unit

                override fun onDiscoveryStopped(type: String) = Unit

                override fun onStopDiscoveryFailed(type: String, code: Int) = Unit

                override fun onStartDiscoveryFailed(type: String, code: Int) {
                    listener.onFailed(Exception("NSD discovery failed: $code"))
                }

                override fun onServiceFound(info: NsdServiceInfo) {
                    listener.onFound(AndroidNsdServiceHandle(info))
                }

                override fun onServiceLost(info: NsdServiceInfo) {
                    listener.onLost(info.serviceName)
                }
            }
        nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        return NsdStopHandle { nsdManager.stopServiceDiscovery(discoveryListener) }
    }

    override fun registerInfoCallback(
        service: NsdServiceHandle,
        listener: NsdPlatformBackend.InfoCallbacks,
    ): NsdStopHandle {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            error("ServiceInfoCallback requires API 34+")
        }
        return registerInfoCallbackApi34((service as AndroidNsdServiceHandle).info, listener)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerInfoCallbackApi34(
        info: NsdServiceInfo,
        listener: NsdPlatformBackend.InfoCallbacks,
    ): NsdStopHandle {
        val callback =
            object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    listener.onRegistrationFailed(errorCode)
                }

                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    listener.onUpdated(serviceInfo.toServiceRecord())
                }

                override fun onServiceLost() {
                    listener.onLost()
                }

                override fun onServiceInfoCallbackUnregistered() {
                    listener.onUnregistered()
                }
            }
        nsdManager.registerServiceInfoCallback(info, executor, callback)
        return NsdStopHandle { nsdManager.unregisterServiceInfoCallback(callback) }
    }

    @Suppress("DEPRECATION")
    override fun resolveLegacy(
        service: NsdServiceHandle,
        listener: NsdPlatformBackend.ResolveCallbacks,
    ) {
        val info = (service as AndroidNsdServiceHandle).info
        nsdManager.resolveService(
            info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    listener.onFailed(errorCode)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    listener.onResolved(serviceInfo.toServiceRecord())
                }
            },
        )
    }

    private fun NsdServiceInfo.toServiceRecord(): NsdServiceRecord {
        val resolvedHost =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val addresses = hostAddresses
                addresses.firstOrNull { it is Inet4Address }?.hostAddress
                    ?: addresses.firstOrNull()?.hostAddress
            } else {
                @Suppress("DEPRECATION")
                host?.hostAddress
            }
        return NsdServiceRecord(
            serviceName = serviceName,
            port = port,
            host = resolvedHost,
            attributes =
                attributes
                    .mapNotNull { (key, value) -> value?.decodeToString()?.let { key to it } }
                    .toMap(),
        )
    }
}

private fun formatUrlHost(rawHost: String): String =
    if (':' in rawHost && !rawHost.startsWith("[")) "[$rawHost]" else rawHost

private class AndroidMdnsWebSocketClientSeam(
    override val selfId: PeerId,
    val sessionName: String,
    val roomKey: String?,
    private val deviceKeyStore: DeviceKeyStore,
    private val getPinnedClient: (String) -> HttpClient,
    private val discoveryCoordinator: MdnsDiscoveryCoordinator<MDNSAdvertisement>,
    private val localNetworkAccess: StateFlow<Boolean>,
    private val onClosed: (AndroidMdnsWebSocketClientSeam) -> Unit,
) : Seam {

    internal val isClosed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sequenceCounter = AtomicLong(0L)
    private val instanceId = UUID.randomUUID().toString().take(8)

    private val discoveryListener =
        object : MdnsDiscoveryListener<MDNSAdvertisement> {
            override fun onDiscovered(ad: MDNSAdvertisement) {
                if (isClosed.get()) return
                handleDiscoveredAd(ad)
            }

            override fun onPeerDeparted(peerId: String) {
                if (isClosed.get()) return
                handlePeerDeparted(PeerId(peerId))
            }
        }

    private val _peers = MutableStateFlow(setOf(selfId))
    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    private val _state = MutableStateFlow<SeamState>(SeamState.Weaving)
    override val state: StateFlow<SeamState> = _state.asStateFlow()

    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    private val links = ConcurrentHashMap<PeerId, WebSocketLink>()
    private val latestAds = ConcurrentHashMap<PeerId, MDNSAdvertisement>()
    private val latestNodeEpochs = ConcurrentHashMap<String, MdnsNodeEpoch>()
    private val retiredPeerIds = ConcurrentHashMap.newKeySet<PeerId>()
    private val retiredInstances = ConcurrentHashMap.newKeySet<String>()
    private val evictedEndpoints = LinkedHashSet<MdnsEndpointKey>()
    private val inFlightConnects = ConcurrentHashMap.newKeySet<PeerId>()
    private val outgoingConnectJobs = ConcurrentHashMap<PeerId, Job>()
    private val linkMutex = Mutex()

    private fun isEndpointEvicted(key: MdnsEndpointKey): Boolean =
        synchronized(evictedEndpoints) { key in evictedEndpoints }

    private fun evictEndpoint(key: MdnsEndpointKey) {
        synchronized(evictedEndpoints) {
            evictedEndpoints.remove(key)
            evictedEndpoints.add(key)
            while (evictedEndpoints.size > MDNS_EVICTED_ENDPOINT_LIMIT) {
                val it = evictedEndpoints.iterator()
                val _ = it.next()
                it.remove()
            }
        }
    }

    private fun removeEvictedForPeer(serverPeerId: String) {
        synchronized(evictedEndpoints) {
            evictedEndpoints.removeAll { it.serverPeerId == serverPeerId }
        }
    }

    private fun handlePeerDeparted(peerId: PeerId) {
        if (peerId == selfId) return
        val removed = latestAds.remove(peerId)
        if (removed != null && links[peerId] == null) {
            Log.i(TAG, "peer departed via mDNS: peer=$peerId host=${removed.host}:${removed.port}")
            outgoingConnectJobs.remove(peerId)?.cancel()
            inFlightConnects.remove(peerId)
        }
    }

    private fun handleNodeEpoch(ad: MDNSAdvertisement): Boolean {
        val incomingEpoch = parseNodeEpoch(ad.serverPeerId.value, ad.txtExtensions) ?: return true
        val existingEpoch = latestNodeEpochs[incomingEpoch.node]
        return when (evaluateNodeSupersede(existingEpoch, incomingEpoch)) {
            NodeSupersedeDecision.KeepBoth -> {
                if (existingEpoch == null || existingEpoch.serverPeerId == incomingEpoch.serverPeerId) {
                    latestNodeEpochs[incomingEpoch.node] = incomingEpoch
                }
                true
            }
            NodeSupersedeDecision.IgnoreIncomingStale -> {
                retiredPeerIds.add(ad.serverPeerId)
                false
            }
            NodeSupersedeDecision.SupersedeExisting -> {
                val oldPeerId = PeerId(checkNotNull(existingEpoch).serverPeerId)
                Log.i(
                    TAG,
                    "node=${incomingEpoch.node} restarted: superseding $oldPeerId with ${ad.serverPeerId}",
                )
                retiredPeerIds.add(oldPeerId)
                latestAds.remove(oldPeerId)
                removeEvictedForPeer(oldPeerId.value)
                outgoingConnectJobs.remove(oldPeerId)?.cancel()
                inFlightConnects.remove(oldPeerId)
                latestNodeEpochs[incomingEpoch.node] = incomingEpoch
                val oldLink = links.remove(oldPeerId)
                if (oldLink != null) {
                    _peers.update { setOf(selfId) + links.keys }
                    if (!isClosed.get()) {
                        val hasRemaining = links.isNotEmpty()
                        if (!hasRemaining) {
                            _state.value = SeamState.Weaving
                        }
                        discoveryCoordinator.onLinkStateChanged(this, hasRemaining)
                    }
                    scope.launch {
                        runSuspendCatching {
                            withTimeoutOrNull(200) {
                                oldLink.wsSession.close(
                                    KtorCloseReason(
                                        KtorCloseReason.Codes.NORMAL,
                                        "Superseded by restarted node",
                                    ),
                                )
                            }
                        }
                    }
                }
                true
            }
        }
    }

    fun startDiscovery() {
        if (isClosed.get()) return
        scope.launch {
            localNetworkAccess.collect { allowed ->
                if (!allowed) {
                    Log.i(
                        TAG,
                        "deferring mDNS discovery: ACCESS_LOCAL_NETWORK not granted session=$sessionName",
                    )
                    outgoingConnectJobs.values.forEach { it.cancel() }
                    outgoingConnectJobs.clear()
                    inFlightConnects.clear()
                }
            }
        }
        Log.i(TAG, "weave start: selfId=$selfId session=$sessionName room=${roomKey.orEmpty()}")
        discoveryCoordinator.registerSeam(
            id = this,
            sessionName = sessionName,
            roomKey = roomKey,
            listener = discoveryListener,
        )
        if (isClosed.get()) {
            discoveryCoordinator.unregisterSeam(this)
        }
    }

    private fun handleDiscoveredAd(ad: MDNSAdvertisement) {
        val sessionMatches =
            ad.sessionName == sessionName ||
                ad.sessionName.startsWith("$sessionName (") ||
                ad.txtExtensions["session"] == sessionName
        val roomMatches = roomKeysMatch(roomKey, ad.roomKey)
        Log.i(
            TAG,
            "discovered peer=${ad.serverPeerId} host=${ad.host}:${ad.port}${ad.wsPath} " +
                "txtSession=${ad.txtExtensions["session"]} room=${ad.roomKey} " +
                "sessionMatches=$sessionMatches roomMatches=$roomMatches " +
                "hasPin=${!(ad.txtExtensions["tlsPin"] ?: ad.txtExtensions["pin"]).isNullOrBlank()}",
        )
        if (ad.serverPeerId != selfId && sessionMatches && roomMatches) {
            if (retiredPeerIds.contains(ad.serverPeerId)) {
                return
            }
            if (!handleNodeEpoch(ad)) {
                return
            }
            val adInstance = ad.txtExtensions[MDNS_TXT_INSTANCE]
            if (adInstance != null && retiredInstances.contains(adInstance)) {
                return
            }
            val endpointKey =
                MdnsEndpointKey(
                    serverPeerId = ad.serverPeerId.value,
                    host = ad.host,
                    port = ad.port,
                    instanceId = adInstance,
                )
            if (isEndpointEvicted(endpointKey)) {
                return
            }
            val prevAd = latestAds[ad.serverPeerId]
            val prevInstance = prevAd?.txtExtensions?.get(MDNS_TXT_INSTANCE)
            if (prevInstance != null && adInstance != null && prevInstance != adInstance) {
                retiredInstances.add(prevInstance)
            }
            latestAds[ad.serverPeerId] = ad
            val existingLink = links[ad.serverPeerId]
            val isRestartedAd =
                existingLink != null &&
                    adInstance != null &&
                    existingLink.remoteInstanceId != null &&
                    existingLink.remoteInstanceId != adInstance
            if (existingLink == null || isRestartedAd) {
                launchOutgoingConnectJob(ad)
            }
        }
    }

    private fun launchOutgoingConnectJob(ad: MDNSAdvertisement) {
        if (isClosed.get()) return
        if (!inFlightConnects.add(ad.serverPeerId)) return
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    runConnectLoop(ad)
                } finally {
                    inFlightConnects.remove(ad.serverPeerId)
                    val selfJob = currentCoroutineContext()[Job]
                    if (selfJob != null) {
                        outgoingConnectJobs.remove(ad.serverPeerId, selfJob)
                    } else {
                        outgoingConnectJobs.remove(ad.serverPeerId)
                    }
                }
            }
        outgoingConnectJobs[ad.serverPeerId] = job
        if (isClosed.get()) {
            outgoingConnectJobs.remove(ad.serverPeerId, job)
            inFlightConnects.remove(ad.serverPeerId)
            job.cancel()
            return
        }
        job.start()
    }

    private suspend fun runConnectLoop(ad: MDNSAdvertisement) {
        while (!isClosed.get()) {
            val latestAd = latestAds[ad.serverPeerId] ?: break
            val latestInstance = latestAd.txtExtensions[MDNS_TXT_INSTANCE]
            val currentLink = links[latestAd.serverPeerId]
            val stillRestarted =
                currentLink != null &&
                    latestInstance != null &&
                    currentLink.remoteInstanceId != null &&
                    currentLink.remoteInstanceId != latestInstance
            if (currentLink == null || stillRestarted) {
                connectToPeer(latestAd)
                val newest = latestAds[ad.serverPeerId]
                val newestInstance = newest?.txtExtensions?.get(MDNS_TXT_INSTANCE)
                if (
                    newest != null &&
                        (newest.host != latestAd.host ||
                            newest.port != latestAd.port ||
                            newestInstance != latestInstance)
                ) {
                    continue
                }
            }
            break
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "TooGenericExceptionCaught")
    private suspend fun connectToPeer(ad: MDNSAdvertisement) {
        if (isClosed.get()) return
        val adInstance = ad.txtExtensions["instance"]
        val existingLink = links[ad.serverPeerId]
        if (
            existingLink != null &&
                (adInstance == null ||
                    existingLink.remoteInstanceId == null ||
                    existingLink.remoteInstanceId == adInstance)
        ) {
            return
        }
        val peerTlsPin = ad.txtExtensions["tlsPin"] ?: ad.txtExtensions["pin"]
        if (peerTlsPin.isNullOrBlank()) {
            Log.w(TAG, "skipping peer=${ad.serverPeerId}: missing tlsPin")
            return
        }
        val targetHost = ad.host.trim()
        if (targetHost.isBlank() || targetHost == "0.0.0.0") {
            Log.w(TAG, "skipping peer=${ad.serverPeerId}: invalid host='$targetHost'")
            return
        }
        val urlHost = formatUrlHost(targetHost)
        val client = getPinnedClient(peerTlsPin)
        val selfKey = deviceKeyStore.deviceKey()
        val dialer =
            DeviceProofDialer(
                keyStore = deviceKeyStore,
                issuer = selfKey.id,
                roomId = roomKey ?: sessionName,
                fetchNonce = { _ ->
                    val nonceUrl = "https://$urlHost:${ad.port}${KtorDeviceProof.NONCE_PATH}"
                    Log.i(TAG, "fetching nonce: $nonceUrl")
                    val nonceText = client.get(nonceUrl).bodyAsText().trim()
                    Log.i(TAG, "fetched nonce len=${nonceText.length}")
                    Base64.UrlSafe.decode(nonceText)
                },
            )

        val endpointKey =
            MdnsEndpointKey(
                serverPeerId = ad.serverPeerId.value,
                host = ad.host,
                port = ad.port,
                instanceId = adInstance,
            )
        val targetUrl = "wss://$urlHost:${ad.port}${ad.wsPath}"
        var attempts = 0
        var refusedAttempts = 0
        var loggedFailureStack = false
        var backoffMs = 100L
        while (currentCoroutineContext().isActive && !isClosed.get() && attempts < 100) {
            if (isSupersededAd(ad) || isEndpointEvicted(endpointKey)) break
            val activeLink = links[ad.serverPeerId]
            if (
                activeLink != null &&
                    (adInstance == null ||
                        activeLink.remoteInstanceId == null ||
                        activeLink.remoteInstanceId == adInstance)
            ) {
                break
            }
            attempts++
            try {
                val dialContext = dialer.dialContext(targetUrl)
                val queryParams =
                    mutableListOf(
                        "peer=${selfId.value}",
                        "target=${ad.serverPeerId.value}",
                        "session=$sessionName",
                        "room=${roomKey.orEmpty()}",
                        "instance=$instanceId",
                    )
                dialContext.queryParams.forEach { (k, v) ->
                    queryParams.add("$k=$v")
                }
                val fullUrl = "$targetUrl?${queryParams.joinToString("&")}"

                Log.i(TAG, "dialing ws (attempt=$attempts): $targetUrl peer=$selfId target=${ad.serverPeerId}")
                val session = client.webSocketSession {
                    url(fullUrl)
                }
                Log.i(TAG, "ws opened: isActive=${session.isActive} closedForReceive=${session.incoming.isClosedForReceive}")
                if (!session.isActive || session.incoming.isClosedForReceive) {
                    if (isSupersededAd(ad)) break
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(1000L)
                    continue
                }
                refusedAttempts = 0
                val shouldRetry =
                    pumpSessionFrames(
                        peerId = ad.serverPeerId,
                        wsSession = session,
                        remoteInstanceId = adInstance,
                    )
                if (!shouldRetry || isClosed.get() || links[ad.serverPeerId] != null || isSupersededAd(ad)) {
                    break
                }
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(1000L)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (isConnectionRefusedException(e)) {
                    refusedAttempts++
                    if (refusedAttempts == 1) {
                        Log.w(TAG, "connectToPeer refused (refused=$refusedAttempts/$MDNS_MAX_REFUSED_ATTEMPTS) target=$targetUrl", e)
                    } else {
                        Log.w(TAG, "connectToPeer refused (refused=$refusedAttempts/$MDNS_MAX_REFUSED_ATTEMPTS) target=$targetUrl: ${e.message}")
                    }
                    if (isSupersededAd(ad)) break
                    if (refusedAttempts >= MDNS_MAX_REFUSED_ATTEMPTS) {
                        evictEndpoint(endpointKey)
                        discoveryCoordinator.evictEndpoint(
                            serverPeerId = ad.serverPeerId.value,
                            host = ad.host,
                            port = ad.port,
                            instanceId = adInstance,
                        )
                        latestAds.computeIfPresent(ad.serverPeerId) { _, current ->
                            val currentInstance = current.txtExtensions[MDNS_TXT_INSTANCE]
                            if (
                                current.host == ad.host &&
                                    current.port == ad.port &&
                                    currentInstance == adInstance
                            ) {
                                null
                            } else {
                                current
                            }
                        }
                        Log.w(TAG, "evicted dead endpoint after $refusedAttempts refused attempts: $targetUrl peer=${ad.serverPeerId}")
                        break
                    }
                    delay(mdnsRefusedBackoffMs(refusedAttempts))
                } else {
                    refusedAttempts = 0
                    if (!loggedFailureStack) {
                        loggedFailureStack = true
                        Log.e(TAG, "connectToPeer failed (attempt=$attempts) target=$targetUrl", e)
                    } else {
                        Log.w(TAG, "connectToPeer failed (attempt=$attempts) target=$targetUrl: ${e.message}")
                    }
                    if (isSupersededAd(ad)) break
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(1000L)
                }
            }
        }
    }

    private fun isSupersededAd(ad: MDNSAdvertisement): Boolean {
        val adInstance = ad.txtExtensions["instance"]
        val newest = latestAds[ad.serverPeerId] ?: return false
        val newestInstance = newest.txtExtensions["instance"]
        return newest.host != ad.host || newest.port != ad.port || newestInstance != adInstance
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "TooGenericExceptionCaught")
    private suspend fun pumpSessionFrames(
        peerId: PeerId,
        wsSession: WebSocketSession,
        remoteInstanceId: String?,
    ): Boolean {
        if (isClosed.get()) {
            withContext(NonCancellable) {
                runSuspendCatching {
                    withTimeoutOrNull(200) {
                        wsSession.close(
                            KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"),
                        )
                    }
                }
            }
            return false
        }
        if (!wsSession.isActive || wsSession.incoming.isClosedForReceive) {
            withContext(NonCancellable) {
                runSuspendCatching {
                    withTimeoutOrNull(200) {
                        wsSession.close(
                            KtorCloseReason(
                                KtorCloseReason.Codes.NORMAL,
                                "Session already closed",
                            ),
                        )
                    }
                }
            }
            return true
        }

        var shouldCloseSession = false
        var drainedByClose = false
        var supersededSession: WebSocketSession? = null
        withContext(NonCancellable) {
            linkMutex.withLock {
                if (isClosed.get()) {
                    shouldCloseSession = true
                } else {
                    val existing = links[peerId]
                    if (existing != null) {
                        supersededSession = existing.wsSession
                    }
                    val insertedLink =
                        WebSocketLink(wsSession = wsSession, remoteInstanceId = remoteInstanceId)
                    links[peerId] = insertedLink
                    if (isClosed.get()) {
                        if (links.remove(peerId, insertedLink)) {
                            shouldCloseSession = true
                        } else {
                            drainedByClose = true
                        }
                    } else {
                        _peers.update { setOf(selfId) + links.keys }
                        _state.value = SeamState.Woven
                        discoveryCoordinator.onLinkStateChanged(this@AndroidMdnsWebSocketClientSeam, hasConnectedLink = true)
                    }
                }
            }

            supersededSession?.let { old ->
                runSuspendCatching {
                    withTimeoutOrNull(200) {
                        old.close(
                            KtorCloseReason(
                                KtorCloseReason.Codes.NORMAL,
                                MDNS_CLOSE_SUPERSEDED_INSTANCE,
                            ),
                        )
                    }
                }
            }

            if (shouldCloseSession) {
                runSuspendCatching {
                    withTimeoutOrNull(200) {
                        wsSession.close(
                            KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"),
                        )
                    }
                }
            }
        }

        if (drainedByClose || shouldCloseSession) {
            return false
        }

        var shouldRetryAfterClose = true
        try {
            for (frame in wsSession.incoming) {
                if (frame is Frame.Binary) {
                    val payload = frame.readBytes()
                    val seq = sequenceCounter.incrementAndGet()
                    try {
                        incomingChannel.send(
                            Swatch(sender = peerId, payload = payload, sequence = seq),
                        )
                    } catch (_: ClosedSendChannelException) {
                        break
                    }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w(TAG, "link dropped for peer=$peerId", e)
        } finally {
            var removedCurrent = false
            withContext(NonCancellable) {
                linkMutex.withLock {
                    val current = links[peerId]
                    if (current?.wsSession === wsSession) {
                        links.remove(peerId)
                        _peers.update { setOf(selfId) + links.keys }
                        val hasRemainingLinks = links.isNotEmpty()
                        if (!isClosed.get()) {
                            if (!hasRemainingLinks) {
                                _state.value = SeamState.Weaving
                            }
                            discoveryCoordinator.onLinkStateChanged(
                                this@AndroidMdnsWebSocketClientSeam,
                                hasRemainingLinks,
                            )
                        }
                        removedCurrent = true
                    }
                }
                if (removedCurrent) {
                    if (isClosed.get()) {
                        shouldRetryAfterClose = false
                        runSuspendCatching {
                            withTimeoutOrNull(200) {
                                wsSession.close(
                                    KtorCloseReason(
                                        KtorCloseReason.Codes.NORMAL,
                                        "Seam closed",
                                    ),
                                )
                            }
                        }
                    } else {
                        val remoteReason =
                            (wsSession as? DefaultWebSocketSession)?.let { defaultSession ->
                                runSuspendCatching {
                                    withTimeoutOrNull(50) { defaultSession.closeReason.await() }
                                }
                                    .getOrNull()
                            }
                        Log.i(TAG, "ws closed for peer=$peerId remoteReason=$remoteReason")
                        runSuspendCatching {
                            withTimeoutOrNull(200) {
                                wsSession.close(
                                    KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Link pump stopped"),
                                )
                            }
                        }
                        shouldRetryAfterClose =
                            shouldRedialAfterClose(
                                code = remoteReason?.code,
                                message = remoteReason?.message,
                                normalCode = KtorCloseReason.Codes.NORMAL.code,
                                tryAgainLaterCode = KtorCloseReason.Codes.TRY_AGAIN_LATER.code,
                            )
                    }
                }
            }
        }
        return shouldRetryAfterClose
    }

    override suspend fun broadcast(payload: ByteArray) {
        if (isClosed.get()) return
        for ((_, link) in links) {
            runSuspendCatching {
                link.sendMutex.withLock {
                    link.wsSession.send(Frame.Binary(fin = true, data = payload))
                }
            }
        }
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        if (isClosed.get()) return
        val link = links[peer] ?: throw PeerNotConnected(peer)
        link.sendMutex.withLock {
            link.wsSession.send(Frame.Binary(fin = true, data = payload))
        }
    }

    override suspend fun close(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            discoveryCoordinator.unregisterSeam(this)
            onClosed(this)
            _state.value = SeamState.Torn(reason)
            _peers.value = setOf(selfId)
            outgoingConnectJobs.values.forEach { it.cancel() }
            outgoingConnectJobs.clear()
            inFlightConnects.clear()
            val toClose =
                withContext(NonCancellable) {
                    linkMutex.withLock {
                        val snapshot = links.values.toList()
                        links.clear()
                        snapshot
                    }
                }
            incomingChannel.close()
            withContext(NonCancellable) {
                for (link in toClose) {
                    runSuspendCatching {
                        withTimeoutOrNull(200) {
                            link.wsSession.close(
                                KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"),
                            )
                        }
                    }
                }
            }
            scope.cancel()
        }
    }

    internal fun closeSync(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            discoveryCoordinator.unregisterSeam(this)
            onClosed(this)
            _state.value = SeamState.Torn(reason)
            _peers.value = setOf(selfId)
            incomingChannel.close()
            outgoingConnectJobs.values.forEach { it.cancel() }
            outgoingConnectJobs.clear()
            inFlightConnects.clear()
            val toClose = buildList {
                for (key in links.keys.toList()) {
                    links.remove(key)?.let(::add)
                }
            }
            val closeJob =
                scope.launch(Dispatchers.IO) {
                    for (link in toClose) {
                        runSuspendCatching {
                            withTimeoutOrNull(200) {
                                link.wsSession.close(
                                    KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"),
                                )
                            }
                        }
                    }
                }
            closeJob.invokeOnCompletion { scope.cancel() }
        }
    }

    private class WebSocketLink(
        val wsSession: WebSocketSession,
        val remoteInstanceId: String?,
        val sendMutex: Mutex = Mutex(),
    )
}
