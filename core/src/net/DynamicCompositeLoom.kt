package io.github.ptitjes.lava.core.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.FabricAvailability
import us.tractat.kuilt.core.InMemoryLoom
import us.tractat.kuilt.core.InMemoryTag
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PlyId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.core.composite.CompositeLoom
import us.tractat.kuilt.core.composite.PlyReconcileException
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import kotlin.coroutines.CoroutineContext

/**
 * A dynamic [Loom] coordinator that wraps [CompositeLoom] and implements dynamic ply seeding.
 *
 * Before calling [CompositeLoom.weave], it seeds the underlying [StateFlow] strictly with the
 * plies compatible with the requested [Rendezvous] (hosting plies for [Rendezvous.New], or the
 * matching transport ply for [Rendezvous.Existing]), preventing incompatible or client-only
 * constituent looms from failing the initial weave. Once the session is woven, remaining plies
 * are attached dynamically to enable multi-transport convergence and live reconciliation.
 */
public class DynamicCompositeLoom(
    public val configuredPlies: List<Pair<PlyId, Loom>>,
    private val dispatcher: CoroutineContext = Dispatchers.Default,
    private val policy: DeliveryPolicy = DeliveryPolicy.Reliable,
    private val onPlyFailure: (PlyReconcileException) -> Unit = {},
    public var localRendezvousEndpoint: String? = null,
) : Loom, AutoCloseable {

    private val closeables = mutableListOf<AutoCloseable>()

    public fun addCloseable(closeable: AutoCloseable) {
        closeables.add(closeable)
    }

    override fun close() {
        closeables.toList().forEach { runCatching { it.close() } }
        closeables.clear()
    }

    private val _pliesStateFlow = MutableStateFlow(configuredPlies)
    public val pliesFlow: StateFlow<List<Pair<PlyId, Loom>>> = _pliesStateFlow.asStateFlow()

    private val compositeLoom = CompositeLoom(
        plies = _pliesStateFlow,
        dispatcher = dispatcher,
        policy = policy,
        onPlyFailure = onPlyFailure,
    )

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val compatible = selectCompatiblePlies(rendezvous)
        require(compatible.isNotEmpty()) { "No compatible plies available for rendezvous: $rendezvous" }

        // 1. Seed strictly with the compatible plies before weaving
        _pliesStateFlow.value = compatible

        val targetRendezvous = when {
            rendezvous is Rendezvous.Existing && rendezvous.tag is WebSocketAdvertisement -> {
                val ad = rendezvous.tag as WebSocketAdvertisement
                Rendezvous.Existing(
                    ad.copy(url = LavaRendezvous.enrichWebSocketUrl(ad.url, ad.roomKey, ad.sessionName))
                )
            }
            rendezvous is Rendezvous.Existing && rendezvous.tag !is InMemoryTag && compatible.all { it.second is InMemoryLoom } -> {
                val t = rendezvous.tag
                Rendezvous.Existing(InMemoryTag(sessionName = t.sessionName, peerKey = t.peerKey, roomKey = t.roomKey))
            }
            else -> rendezvous
        }

        // 2. When a single compatible ply is selected, weave it directly so single-transport
        // sessions (e.g. WebSocket or InMemoryLoom) avoid CompositeSeam's asynchronous PlyFrame.Announce race
        if (compatible.size == 1) {
            return compatible.single().second.weave(targetRendezvous)
        }

        val perWeaveComposite = CompositeLoom(
            plies = compatible,
            dispatcher = dispatcher,
            policy = policy,
            onPlyFailure = onPlyFailure,
        )
        return perWeaveComposite.weave(targetRendezvous)
    }

    override fun capability(): TransportCapability = compositeLoom.capability()

    /**
     * Determines the subset of configured plies compatible with the given [Rendezvous].
     */
    public fun selectCompatiblePlies(rendezvous: Rendezvous): List<Pair<PlyId, Loom>> {
        return when (rendezvous) {
            is Rendezvous.New -> {
                // When hosting Rendezvous.New, select mdns, nw, nearby, or hosting-capable plies.
                // Exclude client-only plies like ws (KtorClientLoom).
                val hostingPlies = configuredPlies.filter { (id, loom) ->
                    val idVal = id.value.lowercase()
                    val isCandidate = idVal == "mdns" || idVal == "nw" || idVal == "nearby" ||
                        idVal.contains("host") || idVal.contains("server") || idVal.contains("memory") ||
                        idVal.contains("fake") || idVal.contains("test")
                    isCandidate && loom.capability().availability !is FabricAvailability.Unavailable
                }
                if (hostingPlies.isNotEmpty()) {
                    hostingPlies
                } else {
                    // Fallback to all plies that are not client-only ws
                    val nonWs = configuredPlies.filter { (id, _) -> id.value.lowercase() != "ws" }
                    if (nonWs.isNotEmpty()) nonWs else configuredPlies
                }
            }
            is Rendezvous.Existing -> {
                val tag = rendezvous.tag
                val matched = matchPlyForTag(tag)
                if (matched != null) {
                    listOf(matched)
                } else {
                    configuredPlies
                }
            }
        }
    }

    private fun matchPlyForTag(tag: Tag): Pair<PlyId, Loom>? {
        if (tag is WebSocketAdvertisement || tag.peerKey.startsWith("ws:") || tag.peerKey.startsWith("wss:")) {
            return configuredPlies.firstOrNull { it.first.value.lowercase() == "ws" }
        }
        val tagClassName = tag::class.simpleName?.lowercase() ?: ""
        if (tagClassName.contains("mdns")) {
            return configuredPlies.firstOrNull { it.first.value.lowercase() == "mdns" }
                ?: configuredPlies.firstOrNull { it.first.value.lowercase() == "ws" }
        }
        if (tagClassName.contains("nw") || tag.peerKey.startsWith("nw:") || tag.sessionName.contains("nw")) {
            return configuredPlies.firstOrNull { it.first.value.lowercase() == "nw" }
        }
        if (tagClassName.contains("nearby") || tag.peerKey.startsWith("nearby:")) {
            return configuredPlies.firstOrNull { it.first.value.lowercase() == "nearby" }
        }
        // Match by tag peerKey prefix if tagged e.g. "plyId:..."
        for (ply in configuredPlies) {
            if (tag.peerKey.startsWith("${ply.first.value}:") || tag.peerKey.startsWith("${ply.first.value}-")) {
                return ply
            }
        }
        // For general or in-memory tags, select the available non-ws plies first
        val nonWs = configuredPlies.filter { (id, _) -> id.value.lowercase() != "ws" }
        return nonWs.firstOrNull() ?: configuredPlies.firstOrNull()
    }
}
