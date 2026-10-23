package io.github.ptitjes.lava.core.net

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.websocket.WebSocketAdvertisement

/**
 * Authoritative bearer secret derivation and [Pattern]/[Tag] construction for Lava network sessions.
 */
public object LavaRendezvous {
    public const val SERVICE_TYPE: String = "_lava._tcp"

    /**
     * Derives a deterministic roomKey bearer secret from an ephemeral rendezvous token
     * during Device Pairing.
     */
    @OptIn(ExperimentalStdlibApi::class)
    public fun derivePairingRoomKey(rendezvousToken: String): String {
        require(rendezvousToken.isNotBlank()) { "rendezvousToken must not be blank" }
        val digest = sha256("lava:pair:$rendezvousToken".encodeToByteArray())
        return digest.toHexString()
    }

    /**
     * Derives a deterministic roomKey bearer secret from the active Root Content Key
     * and Key Epoch digest during Shared Root synchronization.
     */
    @OptIn(ExperimentalStdlibApi::class)
    public fun deriveSharedRootRoomKey(
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): String {
        require(rootId.isNotBlank()) { "rootId must not be blank" }
        require(contentKey.isNotEmpty()) { "contentKey must not be empty" }
        val input = "lava:root:$rootId:epoch:$keyEpoch:key:${contentKey.toHexString()}".encodeToByteArray()
        return sha256(input).toHexString()
    }

    public fun createPairingPattern(
        sessionName: String,
        rendezvousToken: String,
        maxPeers: Int = 2,
    ): Pattern {
        return Pattern(
            sessionName = sessionName,
            maxPeers = maxPeers,
            roomKey = derivePairingRoomKey(rendezvousToken),
        )
    }

    public fun createPairingTag(
        sessionName: String,
        peerKey: String,
        rendezvousToken: String,
    ): Tag {
        return LavaTag(
            sessionName = sessionName,
            peerKey = peerKey,
            roomKey = derivePairingRoomKey(rendezvousToken),
        )
    }

    public fun createSharedRootPattern(
        sessionName: String,
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
        maxPeers: Int = 8,
    ): Pattern {
        return Pattern(
            sessionName = sessionName,
            maxPeers = maxPeers,
            roomKey = deriveSharedRootRoomKey(rootId, contentKey, keyEpoch),
        )
    }

    public fun createSharedRootTag(
        sessionName: String,
        peerKey: String,
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): Tag {
        return LavaTag(
            sessionName = sessionName,
            peerKey = peerKey,
            roomKey = deriveSharedRootRoomKey(rootId, contentKey, keyEpoch),
        )
    }

    public fun generateRootInviteUri(
        rootId: String,
        name: String,
        wsEndpoint: String,
        roomKey: String,
        hostPeerId: String = "",
    ): String = formatRootInviteUri(
        rootId = rootId,
        rootName = name,
        wsEndpoint = wsEndpoint,
        roomKey = roomKey,
        hostPeerId = hostPeerId,
    )

    public fun formatRootInviteUri(
        rootId: String,
        rootName: String,
        wsEndpoint: String,
        roomKey: String,
        hostPeerId: String = "",
    ): String {
        val encodedName = rootName.replace(" ", "%20")
        val encodedAddr = wsEndpoint.replace(" ", "%20")
        val base = "lava:root?id=$rootId&name=$encodedName&addr=$encodedAddr&key=$roomKey"
        return if (hostPeerId.isNotBlank()) {
            val encodedPeer = hostPeerId.replace(" ", "%20")
            "$base&peer=$encodedPeer"
        } else {
            base
        }
    }

    public fun parseRootInviteUri(uriOrText: String): RootInviteState? {
        val trimmed = uriOrText.trim()
        if (!trimmed.startsWith("lava:root?")) return null
        val query = trimmed.substringAfter("lava:root?")
        val params = query.split("&").associate { param ->
            val parts = param.split("=", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
        }
        val id = params["id"]?.takeIf { it.isNotBlank() } ?: return null
        val name = params["name"]?.replace("%20", " ")?.takeIf { it.isNotBlank() } ?: id
        val addr = params["addr"]?.replace("%20", " ") ?: ""
        val key = params["key"] ?: ""
        val peer = params["peer"]?.replace("%20", " ") ?: ""
        return RootInviteState(
            rootId = id,
            name = name,
            wsEndpoint = addr,
            roomKey = key,
            hostPeerId = peer,
        )
    }

    /**
     * Create a [Rendezvous.Existing] for joining a shared root from its invite parameters.
     * Populates [WebSocketAdvertisement] with the host's [hostPeerId] (`serverPeerId`) and [roomKey]
     * so `KtorClientLoom` handshake validation succeeds when dialing another peer's Peer Host Endpoint.
     */
    public fun createExistingRendezvous(
        rootId: String,
        wsEndpoint: String,
        roomKey: String,
        hostPeerId: String = "",
    ): Rendezvous.Existing {
        val sessionName = if (rootId.startsWith("lava:")) rootId else "lava:root:$rootId"
        val resolvedPeerId = hostPeerId.ifBlank { "host-${rootId.removePrefix("lava:root:")}" }
        return if (wsEndpoint.startsWith("ws://") || wsEndpoint.startsWith("wss://")) {
            Rendezvous.Existing(
                WebSocketAdvertisement(
                    url = wsEndpoint,
                    serverPeerId = PeerId(resolvedPeerId),
                    sessionName = sessionName,
                    roomKey = roomKey,
                ),
            )
        } else {
            Rendezvous.Existing(
                LavaTag(
                    sessionName = sessionName,
                    peerKey = resolvedPeerId,
                    roomKey = roomKey,
                ),
            )
        }
    }

    /**
     * Create a [Rendezvous.Existing] directly from a parsed [RootInviteState].
     */
    public fun createExistingRendezvous(invite: RootInviteState): Rendezvous.Existing =
        createExistingRendezvous(
            rootId = invite.rootId,
            wsEndpoint = invite.wsEndpoint,
            roomKey = invite.roomKey,
            hostPeerId = invite.hostPeerId,
        )

    /**
     * Append query parameters `room` and `session` to a WebSocket URL if not already present.
     */
    public fun enrichWebSocketUrl(
        url: String,
        roomKey: String?,
        sessionName: String?,
    ): String {
        var result = url
        if (!roomKey.isNullOrBlank() && "room=" !in result) {
            val sep = if ('?' in result) "&" else "?"
            result = "$result${sep}room=${roomKey.replace(" ", "%20")}"
        }
        if (!sessionName.isNullOrBlank() && "session=" !in result) {
            val sep = if ('?' in result) "&" else "?"
            result = "$result${sep}session=${sessionName.replace(" ", "%20")}"
        }
        return result
    }

    private fun sha256(data: ByteArray): ByteArray {
        val hasher = CryptographyProvider.Default.get(SHA256).hasher()
        return hasher.hashBlocking(data)
    }
}

/**
 * Standard [Tag] implementation holding session credentials and bearer secrets.
 */
public data class LavaTag(
    override val sessionName: String,
    override val peerKey: String,
    override val roomKey: String,
) : Tag

@Serializable
public data class RootInviteState(
    val rootId: String,
    val name: String,
    val wsEndpoint: String,
    val roomKey: String,
    val hostPeerId: String = "",
) {
    public val rootName: String get() = name
    public val inviteUri: String
        get() = LavaRendezvous.formatRootInviteUri(
            rootId = rootId,
            rootName = name,
            wsEndpoint = wsEndpoint,
            roomKey = roomKey,
            hostPeerId = hostPeerId,
        )
}
