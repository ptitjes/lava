@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason as KtorCloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.jmdns.JmDNS
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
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
import us.tractat.kuilt.identity.DeviceProofGate
import us.tractat.kuilt.identity.DeviceProofVerdict
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.ProofNonces
import us.tractat.kuilt.identity.RevocationList
import us.tractat.kuilt.mdns.MDNSAdvertisement
import us.tractat.kuilt.mdns.MDNSServiceAdvertiser
import us.tractat.kuilt.mdns.MDNSServiceDiscoverer
import us.tractat.kuilt.mdns.MDNSServiceType
import us.tractat.kuilt.websocket.DeviceProofDialer
import us.tractat.kuilt.websocket.KtorDeviceProof
import us.tractat.kuilt.websocket.deviceProof
import us.tractat.kuilt.websocket.tls.DevTlsIdentity
import us.tractat.kuilt.websocket.tls.generateDevTlsIdentity
import us.tractat.kuilt.websocket.tls.pinnedTlsHttpClient
import us.tractat.kuilt.websocket.tls.tapTlsConnector

/**
 * Symmetric mDNS + WebSocket mesh [Loom] ply on JVM with TLS and DeviceProof authentication.
 *
 * Implements [weave] for [Rendezvous.New] and [Rendezvous.Existing] by simultaneously hosting an
 * embedded WSS listener and browsing for matching advertisements (via loopback registry and local
 * mDNS discovery), authenticating peers via Kuilt 0.7.9 [DeviceProofDialer] and certificate
 * fingerprint pinning, and deduplicating pairwise connections deterministically by [PeerId] into a
 * single multi-peer mesh [Seam].
 */
public class MdnsWebSocketMeshLoom(
    public val selfPeerId: PeerId = PeerId("mdns-${UUID.randomUUID()}"),
    private val httpClient: HttpClient? = null,
    private val host: String = "0.0.0.0",
    port: Int = 0,
    public val wsPath: String = "/ws",
    private val useLoopbackRegistry: Boolean = true,
    public val tlsIdentity: DevTlsIdentity =
        generateDevTlsIdentity(subjectCommonName = "lava-mdns-mesh"),
    private val deviceKeyStore: DeviceKeyStore = InMemoryDeviceKeyStore(),
) : Loom, AutoCloseable {

    private val activeSeams = CopyOnWriteArrayList<MdnsWebSocketMeshSeam>()
    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialPort = port
    private val jmdnsLazy: Lazy<JmDNS?> = lazy { createJmDns(selfPeerId) }
    private val pinnedClients = ConcurrentHashMap<String, HttpClient>()

    internal val activeSeamsList: List<MdnsWebSocketMeshSeam>
        get() = activeSeams.toList()

    internal val outgoingDialAttemptCount = AtomicLong(0L)
    internal val incomingDialAttemptCount = AtomicLong(0L)
    internal val reconnectDelayCount = AtomicLong(0L)
    internal val linkPumpCancellationCount = AtomicLong(0L)

    private fun getPinnedClient(fingerprint: String): HttpClient =
        pinnedClients.computeIfAbsent(fingerprint) {
            pinnedTlsHttpClient(it)
        }

    private val serverLazy:
        Lazy<EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>> =
        lazy {
            embeddedServer(
                    factory = Netty,
                    configure = {
                        tapTlsConnector(identity = tlsIdentity, port = initialPort, host = host)
                    },
                    module = {
                        install(WebSockets)
                        routing {
                            get(KtorDeviceProof.NONCE_PATH) {
                                call.response.header(
                                    HttpHeaders.CacheControl,
                                    CacheControl.NoStore(null).toString(),
                                )
                                val gate = gateDeferred.await()
                                val nonce = gate.issueNonce()
                                call.respondText(
                                    Base64.UrlSafe.encode(nonce),
                                    ContentType.Text.Plain,
                                )
                            }
                            webSocket(wsPath) {
                                incomingDialAttemptCount.incrementAndGet()
                                handleIncomingClient(this)
                            }
                        }
                    },
                )
                .start(wait = false)
        }

    @Volatile private var resolvedBoundPort: Int = port

    public val boundPort: Int
        get() = resolvedBoundPort

    private val boundPortDeferred =
        scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val p = serverLazy.value.engine.resolvedConnectors().first().port
            resolvedBoundPort = p
            p
        }

    private val gateDeferred =
        scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val bp = boundPortDeferred.await()
            val localIps =
                java.net.NetworkInterface.getNetworkInterfaces()
                    ?.toList()
                    .orEmpty()
                    .flatMap { it.inetAddresses.toList() }
                    .map { it.hostAddress }
            val hostNames = runCatching {
                val lh = java.net.InetAddress.getLocalHost()
                listOf(lh.hostName, lh.canonicalHostName, lh.hostAddress)
            }
                .getOrDefault(emptyList())
            val allHosts =
                (localIps +
                        hostNames +
                        listOf("127.0.0.1", "127.0.1.1", "localhost", "0.0.0.0", host))
                    .distinct()
            val audiences = allHosts.flatMap { listOf("https://$it:$bp", "https://$it") }.toSet()
            val nonces = ProofNonces.create()
            DeviceProofGate(
                keyStore = deviceKeyStore,
                revocations = RevocationList.inMemory(),
                personas = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore),
                audiences = audiences,
                nonces = nonces,
                roomId = "",
            )
        }

    private suspend fun ensureBoundPort(): Int {
        val _ = jmdnsLazy.value
        if (resolvedBoundPort > 0 && serverLazy.isInitialized()) return resolvedBoundPort
        return boundPortDeferred.await()
    }

    private companion object {
        private fun createJmDns(selfPeerId: PeerId): JmDNS? {
            return runCatching {
                val interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val preferredAddress =
                    interfaces
                        .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
                        .flatMap { it.inetAddresses.toList() }
                        .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
                        ?: interfaces
                            .filter { it.isUp && it.supportsMulticast() }
                            .flatMap { it.inetAddresses.toList() }
                            .firstOrNull { it is java.net.Inet4Address }

                val instanceName =
                    "lava-${selfPeerId.value.take(8)}-${UUID.randomUUID().toString().take(4)}"
                if (preferredAddress != null) {
                    JmDNS.create(preferredAddress, instanceName)
                } else {
                    JmDNS.create()
                }
            }
                .getOrNull()
        }
    }

    override fun capability(): TransportCapability =
        TransportCapability(
            roles = setOf(TransportRole.Discovery, TransportRole.Data, TransportRole.WifiLan),
            availability =
                if (closed.get()) FabricAvailability.Unavailable("MdnsWebSocketMeshLoom closed")
                else FabricAvailability.Available,
        )

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        check(!closed.get()) { "MdnsWebSocketMeshLoom is closed" }
        val bp = ensureBoundPort()
        val (sessionName, roomKey) =
            when (rendezvous) {
                is Rendezvous.New -> rendezvous.pattern.sessionName to rendezvous.pattern.roomKey
                is Rendezvous.Existing -> rendezvous.tag.sessionName to rendezvous.tag.roomKey
            }

        val effectiveSelfId = rendezvous.selfId ?: selfPeerId
        val seam =
            MdnsWebSocketMeshSeam(
                selfId = effectiveSelfId,
                sessionName = sessionName,
                roomKey = roomKey,
                host = host,
                boundPort = bp,
                wsPath = wsPath,
                tlsIdentity = tlsIdentity,
                deviceKeyStore = deviceKeyStore,
                getPinnedClient = ::getPinnedClient,
                jmdns = jmdnsLazy.value,
                useLoopbackRegistry = useLoopbackRegistry,
                onClosed = { activeSeams.remove(it) },
                onOutgoingDialAttempt = { outgoingDialAttemptCount.incrementAndGet() },
                onReconnectDelay = { reconnectDelayCount.incrementAndGet() },
                onLinkPumpCancelled = { linkPumpCancellationCount.incrementAndGet() },
            )
        activeSeams.add(seam)
        seam.startDiscovery()
        return seam
    }

    private suspend fun handleIncomingClient(wsSession: DefaultWebSocketServerSession) {
        val gate = gateDeferred.await()
        val verdict = wsSession.call.deviceProof(gate)
        if (verdict !is DeviceProofVerdict.Proven) {
            runSuspendCatching {
                wsSession.close(
                    KtorCloseReason(
                        KtorCloseReason.Codes.CANNOT_ACCEPT,
                        "Device proof rejected: $verdict",
                    ),
                )
            }
            return
        }

        val queryParams = wsSession.call.request.queryParameters
        val clientPeerId =
            queryParams["peer"]?.takeIf { it.isNotBlank() }?.let(::PeerId)
                ?: PeerId("anon-${UUID.randomUUID()}")
        val querySession = queryParams["session"]?.takeIf { it.isNotBlank() }
        val queryRoom = queryParams["room"]?.takeIf { it.isNotBlank() }
        val targetPeerId = queryParams["target"]?.takeIf { it.isNotBlank() }?.let(::PeerId)
        val remoteInstanceId = queryParams["instance"]?.takeIf { it.isNotBlank() }

        val seam =
            findMatchingSeam(
                clientPeerId = clientPeerId,
                targetPeerId = targetPeerId,
                querySession = querySession,
                queryRoom = queryRoom,
            )

        if (seam == null) {
            runSuspendCatching {
                wsSession.close(
                    KtorCloseReason(
                        KtorCloseReason.Codes.TRY_AGAIN_LATER,
                        "No hosted session available",
                    ),
                )
            }
            return
        }

        seam.handleIncomingConnection(clientPeerId, wsSession, remoteInstanceId)
    }

    private fun findMatchingSeam(
        clientPeerId: PeerId,
        targetPeerId: PeerId?,
        querySession: String?,
        queryRoom: String?,
    ): MdnsWebSocketMeshSeam? =
        activeSeams.firstOrNull { seam ->
            !seam.isClosed.get() &&
                clientPeerId != seam.selfId &&
                (targetPeerId == null || targetPeerId == seam.selfId) &&
                (querySession == null || seam.sessionName == querySession) &&
                (queryRoom == null ||
                    seam.roomKey == queryRoom ||
                    (seam.roomKey.isNullOrEmpty() && queryRoom.isEmpty()))
        }
            ?: if (querySession == null && targetPeerId == null) {
                activeSeams.lastOrNull { !it.isClosed.get() && clientPeerId != it.selfId }
            } else {
                null
            }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val toClose = activeSeams.toList()
            activeSeams.clear()
            for (seam in toClose) {
                seam.closeSync(CloseReason.Normal)
            }
            pinnedClients.values.forEach {
                val _ = runCatching { it.close() }
            }
            pinnedClients.clear()
            scope.cancel()
            if (jmdnsLazy.isInitialized()) {
                val jmdnsInstance = jmdnsLazy.value
                if (jmdnsInstance != null) {
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        val _ = runCatching { jmdnsInstance.close() }
                    }
                }
            }
            if (serverLazy.isInitialized()) {
                val _ = runCatching {
                    serverLazy.value.stop(gracePeriodMillis = 10, timeoutMillis = 100)
                }
            }
        }
    }
}

private fun mdnsServiceDisplayName(sessionName: String, selfId: PeerId): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val sessionHash =
        digest.digest(sessionName.encodeToByteArray()).take(6).joinToString("") {
            "%02x".format(it)
        }
    val peerHash =
        digest.digest(selfId.value.encodeToByteArray()).take(6).joinToString("") {
            "%02x".format(it)
        }
    return "lava-$sessionHash-$peerHash"
}

internal class MdnsWebSocketMeshSeam(
    override val selfId: PeerId,
    val sessionName: String,
    val roomKey: String?,
    private val host: String,
    private val boundPort: Int,
    private val wsPath: String,
    private val tlsIdentity: DevTlsIdentity,
    private val deviceKeyStore: DeviceKeyStore,
    private val getPinnedClient: (String) -> HttpClient,
    private val jmdns: JmDNS?,
    private val useLoopbackRegistry: Boolean,
    private val onClosed: (MdnsWebSocketMeshSeam) -> Unit,
    private val onOutgoingDialAttempt: () -> Unit = {},
    private val onReconnectDelay: () -> Unit = {},
    private val onLinkPumpCancelled: () -> Unit = {},
) : Seam {

    internal val isClosed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sequenceCounter = AtomicLong(0L)
    private val instanceId = UUID.randomUUID().toString().take(8)
    private val tlsFingerprint = tlsIdentity.fingerprintSha256

    private val txtExtensions = buildMap {
        put("session", sessionName)
        put("instance", instanceId)
        put("tlsPin", tlsFingerprint)
        put("pin", tlsFingerprint)
    }

    private val advertiser: MDNSServiceAdvertiser? = jmdns?.let {
        MDNSServiceAdvertiser(
            serviceType = MDNSServiceType(LavaRendezvous.SERVICE_TYPE),
            jmdns = it,
            displayName = mdnsServiceDisplayName(sessionName, selfId),
            port = boundPort,
            selfId = selfId,
            wsPath = wsPath,
            roomKey = roomKey,
            txtExtensions = txtExtensions,
        )
    }
    private val discoverer: MDNSServiceDiscoverer? = jmdns?.let {
        MDNSServiceDiscoverer(
            serviceType = MDNSServiceType(LavaRendezvous.SERVICE_TYPE),
            jmdns = it,
        )
    }

    private val _peers = MutableStateFlow(setOf(selfId))
    override val peers: StateFlow<Set<PeerId>> = _peers.asStateFlow()

    private val _state = MutableStateFlow<SeamState>(SeamState.Weaving)
    override val state: StateFlow<SeamState> = _state.asStateFlow()

    private val incomingChannel = Channel<Swatch>(Channel.UNLIMITED)
    override val incoming: Flow<Swatch> = incomingChannel.receiveAsFlow()

    private val links = ConcurrentHashMap<PeerId, PeerLink>()
    internal val linksCount: Int
        get() = links.size

    private val latestAds = ConcurrentHashMap<PeerId, MDNSAdvertisement>()
    private val retiredInstances = ConcurrentHashMap.newKeySet<String>()
    private val inFlightConnects = ConcurrentHashMap.newKeySet<PeerId>()
    private val outgoingConnectJobs = ConcurrentHashMap<PeerId, Job>()
    private val linkMutex = Mutex()

    internal fun activeOutgoingConnectJob(peerId: PeerId): Job? = outgoingConnectJobs[peerId]

    private val advertisement =
        MDNSAdvertisement(
            host = host,
            port = boundPort,
            serverPeerId = selfId,
            sessionName = sessionName,
            roomKey = roomKey,
            wsPath = wsPath,
            txtExtensions = txtExtensions,
        )

    @Volatile private var registerJob: kotlinx.coroutines.Job? = null

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun startDiscovery() {
        if (useLoopbackRegistry) {
            LoopbackDiscoveryRegistry.register(advertisement)
        }
        if (advertiser != null) {
            registerJob =
                scope.launch(Dispatchers.IO) {
                    runSuspendCatching {
                        advertiser.register()
                    }
                }
        }
        scope.launch {
            val flows = mutableListOf<Flow<MDNSAdvertisement>>()
            if (useLoopbackRegistry) {
                flows.add(LoopbackDiscoveryRegistry.discoveries())
            }
            if (discoverer != null) {
                flows.add(discoverer.discoveries())
            }
            flows.merge().collect { ad ->
                if (isClosed.get()) return@collect
                val sessionMatches =
                    ad.sessionName == sessionName ||
                        ad.sessionName.startsWith("$sessionName (") ||
                        ad.txtExtensions["session"] == sessionName
                val roomMatches =
                    (roomKey.isNullOrEmpty() && ad.roomKey.isNullOrEmpty()) || ad.roomKey == roomKey
                if (ad.serverPeerId != selfId && sessionMatches && roomMatches) {
                    val adInstance = ad.txtExtensions["instance"]
                    if (adInstance != null && retiredInstances.contains(adInstance)) {
                        return@collect
                    }
                    val prevAd = latestAds[ad.serverPeerId]
                    val prevInstance = prevAd?.txtExtensions?.get("instance")
                    if (prevInstance != null && adInstance != null && prevInstance != adInstance) {
                        retiredInstances.add(prevInstance)
                    }
                    val keepPrevLoopback =
                        prevAd != null &&
                            prevInstance != null &&
                            adInstance == prevInstance &&
                            (prevAd.host == "0.0.0.0" || prevAd.host == "127.0.0.1") &&
                            prevAd.port == ad.port
                    if (!keepPrevLoopback) {
                        latestAds[ad.serverPeerId] = ad
                    }
                    val existingLink = links[ad.serverPeerId]
                    val isRestartedAd =
                        existingLink != null &&
                            adInstance != null &&
                            existingLink.remoteInstanceId != null &&
                            existingLink.remoteInstanceId != adInstance
                    if ((existingLink == null || isRestartedAd)) {
                        launchOutgoingConnectJob(ad)
                    }
                }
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
                } catch (c: CancellationException) {
                    onLinkPumpCancelled()
                    throw c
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
        job.start()
    }

    private suspend fun runConnectLoop(ad: MDNSAdvertisement) {
        while (!isClosed.get()) {
            if (selfId.value < ad.serverPeerId.value) {
                delay(250)
            }
            val latestAd = latestAds[ad.serverPeerId] ?: break
            val latestInstance = latestAd.txtExtensions["instance"]
            val currentLink = links[latestAd.serverPeerId]
            val stillRestarted = isRestartedLink(currentLink, latestInstance)
            if (currentLink == null || stillRestarted) {
                connectToPeer(latestAd)
                if (hasNewerAdTarget(latestAds, latestAd, latestInstance)) {
                    continue
                }
            }
            break
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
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
            return
        }
        val targetHost = if (ad.host == "0.0.0.0" || ad.host.isBlank()) "127.0.0.1" else ad.host
        val client = getPinnedClient(peerTlsPin)
        val selfKey = deviceKeyStore.deviceKey()
        val dialer =
            DeviceProofDialer(
                keyStore = deviceKeyStore,
                issuer = selfKey.id,
                roomId = roomKey ?: sessionName,
                fetchNonce = { _ ->
                    val nonceUrl = "https://$targetHost:${ad.port}${KtorDeviceProof.NONCE_PATH}"
                    val nonceText = client.get(nonceUrl).bodyAsText().trim()
                    Base64.UrlSafe.decode(nonceText)
                },
            )

        val targetUrl = "wss://$targetHost:${ad.port}${ad.wsPath}"
        var attempts = 0
        var backoffMs = 100L
        while (currentCoroutineContext().isActive && !isClosed.get() && attempts < 100) {
            if (isSupersededAd(latestAds, ad)) {
                break
            }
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
            onOutgoingDialAttempt()
            try {
                val dialContext = dialer.dialContext(targetUrl)
                val queryParams =
                    mutableListOf(
                        "peer=${selfId.value}",
                        "target=${ad.serverPeerId.value}",
                        "session=${sessionName}",
                        "room=${roomKey.orEmpty()}",
                        "instance=$instanceId",
                    )
                dialContext.queryParams.forEach { (k, v) ->
                    queryParams.add("$k=$v")
                }
                val fullUrl = "$targetUrl?${queryParams.joinToString("&")}"

                val session = client.webSocketSession {
                    url(fullUrl)
                }
                if (!session.isActive || session.incoming.isClosedForReceive) {
                    if (isSupersededAd(latestAds, ad)) break
                    onReconnectDelay()
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(1000L)
                    continue
                }
                val shouldRetry =
                    pumpSessionFrames(
                        ad.serverPeerId,
                        session,
                        isOutgoing = true,
                        remoteInstanceId = adInstance,
                    )
                if (
                    !shouldRetry ||
                        isClosed.get() ||
                        links[ad.serverPeerId] != null ||
                        isSupersededAd(latestAds, ad)
                ) {
                    break
                }
                onReconnectDelay()
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(1000L)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (isSupersededAd(latestAds, ad)) {
                    break
                }
                onReconnectDelay()
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(1000L)
            }
        }
    }

    suspend fun handleIncomingConnection(
        peerId: PeerId,
        wsSession: WebSocketSession,
        remoteInstanceId: String? = null,
    ) {
        pumpSessionFrames(
            peerId,
            wsSession,
            isOutgoing = false,
            remoteInstanceId = remoteInstanceId,
        )
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun pumpSessionFrames(
        peerId: PeerId,
        wsSession: WebSocketSession,
        isOutgoing: Boolean,
        remoteInstanceId: String? = null,
    ): Boolean {
        if (isClosed.get() || !wsSession.isActive || wsSession.incoming.isClosedForReceive) {
            runSuspendCatching {
                wsSession.close(KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Seam closed"))
            }
            return false
        }

        var shouldCloseSession = false
        var replacedRestartedRemote = false
        var supersededSession: WebSocketSession? = null
        var supersededReason: String? = null
        linkMutex.withLock {
            val existing = links[peerId]
            if (existing != null) {
                val isRestartedRemote =
                    remoteInstanceId != null &&
                        existing.remoteInstanceId != null &&
                        existing.remoteInstanceId != remoteInstanceId
                if (isRestartedRemote) {
                    replacedRestartedRemote = true
                    existing.remoteInstanceId?.let { retiredInstances.add(it) }
                    links[peerId] =
                        PeerLink(
                            wsSession,
                            isOutgoing = isOutgoing,
                            remoteInstanceId = remoteInstanceId,
                        )
                    _peers.update { (setOf(selfId) + links.keys) - peerId }
                    if (!isClosed.get()) {
                        _state.value = if (links.isEmpty()) SeamState.Weaving else SeamState.Woven
                    }
                    supersededSession = existing.wsSession
                    supersededReason = "Superseded by new instance session"
                } else if (existing.isOutgoing == isOutgoing) {
                    shouldCloseSession = true
                } else {
                    val preferOutgoing = selfId.value > peerId.value
                    if (isOutgoing == preferOutgoing) {
                        links[peerId] =
                            PeerLink(
                                wsSession,
                                isOutgoing = isOutgoing,
                                remoteInstanceId = remoteInstanceId,
                            )
                        _peers.update { setOf(selfId) + links.keys }
                        if (!isClosed.get()) {
                            _state.value = SeamState.Woven
                        }
                        supersededSession = existing.wsSession
                        supersededReason = "Superseded by tie-break preferred connection"
                    } else {
                        shouldCloseSession = true
                    }
                }
            } else {
                links[peerId] =
                    PeerLink(
                        wsSession,
                        isOutgoing = isOutgoing,
                        remoteInstanceId = remoteInstanceId,
                    )
                _peers.update { setOf(selfId) + links.keys }
                if (!isClosed.get()) {
                    _state.value = SeamState.Woven
                }
            }
        }

        if (supersededSession != null) {
            runSuspendCatching {
                supersededSession.close(
                    KtorCloseReason(
                        KtorCloseReason.Codes.NORMAL,
                        supersededReason.orEmpty(),
                    ),
                )
            }
        }

        if (shouldCloseSession) {
            runSuspendCatching {
                wsSession.close(
                    KtorCloseReason(
                        KtorCloseReason.Codes.NORMAL,
                        "Deduplicated connection in favor of existing link",
                    ),
                )
            }
            return false
        }

        if (replacedRestartedRemote) {
            delay(20)
            linkMutex.withLock {
                _peers.update { setOf(selfId) + links.keys }
                if (!isClosed.get()) {
                    _state.value = if (links.isEmpty()) SeamState.Weaving else SeamState.Woven
                }
            }
        }

        var cancelled = false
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
            cancelled = true
            throw c
        } catch (_: Exception) {
            // Link dropped
        } finally {
            var removedCurrent = false
            withContext(NonCancellable) {
                linkMutex.withLock {
                    val current = links[peerId]
                    if (current?.wsSession === wsSession) {
                        links.remove(peerId)
                        _peers.update { setOf(selfId) + links.keys }
                        if (!isClosed.get() && links.isEmpty()) {
                            _state.value = SeamState.Weaving
                        }
                        removedCurrent = true
                    }
                }
                if (removedCurrent) {
                    val remoteReason =
                        (wsSession as? DefaultWebSocketSession)?.let { defaultSession ->
                            runSuspendCatching {
                                withTimeoutOrNull(50) { defaultSession.closeReason.await() }
                            }
                                .getOrNull()
                        }
                    runSuspendCatching {
                        withTimeoutOrNull(200) {
                            wsSession.close(
                                KtorCloseReason(KtorCloseReason.Codes.NORMAL, "Link pump stopped"),
                            )
                        }
                    }
                    val shouldRedial =
                        remoteReason == null ||
                            (remoteReason.code != KtorCloseReason.Codes.NORMAL.code &&
                                remoteReason.code != KtorCloseReason.Codes.TRY_AGAIN_LATER.code) ||
                            remoteReason.message ==
                                "Superseded by tie-break preferred connection" ||
                            remoteReason.message == "Superseded by new instance session" ||
                            remoteReason.message ==
                                "Deduplicated connection in favor of existing link"
                    shouldRetryAfterClose = shouldRedial
                    if (!isOutgoing && !cancelled && !isClosed.get() && shouldRedial) {
                        latestAds[peerId]?.let(::launchOutgoingConnectJob)
                    }
                }
            }
        }
        return shouldRetryAfterClose
    }

    override suspend fun sendTo(peer: PeerId, payload: ByteArray) {
        check(!isClosed.get()) { "Seam is closed" }
        val link = links[peer] ?: throw PeerNotConnected(peer)
        link.sendMutex.withLock {
            link.wsSession.send(Frame.Binary(fin = true, data = payload))
        }
    }

    override suspend fun broadcast(payload: ByteArray) {
        check(!isClosed.get()) { "Seam is closed" }
        for (link in links.values) {
            runSuspendCatching {
                link.sendMutex.withLock {
                    link.wsSession.send(Frame.Binary(fin = true, data = payload))
                }
            }
        }
    }

    fun closeSync(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            _state.value = SeamState.Torn(reason)
            LoopbackDiscoveryRegistry.unregister(advertisement)
            registerJob?.cancel()
            if (advertiser != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runSuspendCatching { advertiser.unregister() }
                }
            }
            incomingChannel.close()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                linkMutex.withLock {
                    for (link in links.values) {
                        runSuspendCatching {
                            link.wsSession.close(
                                KtorCloseReason(
                                    KtorCloseReason.Codes.NORMAL,
                                    reason.toString(),
                                ),
                            )
                        }
                    }
                    links.clear()
                }
            }
            scope.cancel()
            _peers.value = setOf(selfId)
            onClosed(this)
        }
    }

    override suspend fun close(reason: CloseReason) {
        if (isClosed.compareAndSet(false, true)) {
            _state.value = SeamState.Torn(reason)
            LoopbackDiscoveryRegistry.unregister(advertisement)
            registerJob?.cancel()
            if (advertiser != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    runSuspendCatching { advertiser.unregister() }
                }
            }
            incomingChannel.close()
            withContext(NonCancellable) {
                linkMutex.withLock {
                    for (link in links.values) {
                        runSuspendCatching {
                            link.wsSession.close(
                                KtorCloseReason(KtorCloseReason.Codes.NORMAL, reason.toString()),
                            )
                        }
                    }
                    links.clear()
                }
            }
            scope.cancel()
            _peers.value = setOf(selfId)
            onClosed(this)
        }
    }
}

private data class PeerLink(
    val wsSession: WebSocketSession,
    val sendMutex: Mutex = Mutex(),
    val isOutgoing: Boolean,
    val remoteInstanceId: String? = null,
)

private fun isRestartedLink(link: PeerLink?, instance: String?): Boolean =
    link != null &&
        instance != null &&
        link.remoteInstanceId != null &&
        link.remoteInstanceId != instance

private fun hasNewerAdTarget(
    latestAds: Map<PeerId, MDNSAdvertisement>,
    previousAd: MDNSAdvertisement,
    previousInstance: String?,
): Boolean {
    val afterAd = latestAds[previousAd.serverPeerId] ?: return false
    val afterInstance = afterAd.txtExtensions["instance"]
    val instanceChanged =
        previousInstance != null && afterInstance != null && afterInstance != previousInstance
    return instanceChanged || afterAd.port != previousAd.port
}

private fun isSupersededAd(
    latestAds: Map<PeerId, MDNSAdvertisement>,
    ad: MDNSAdvertisement,
): Boolean {
    val latest = latestAds[ad.serverPeerId] ?: return false
    val adInstance = ad.txtExtensions["instance"]
    val latestInstance = latest.txtExtensions["instance"]
    if (adInstance != null && latestInstance != null) {
        return latestInstance != adInstance
    }
    return latest.port != ad.port || latest.host != ad.host
}
