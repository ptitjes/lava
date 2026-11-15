package io.github.ptitjes.lava.core.net

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toRootId
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.websocket.WebSocketAdvertisement

/**
 * Authoritative bearer secret derivation and [Pattern]/[Tag] construction for Lava network
 * sessions.
 */
public object LavaRendezvous {
    public const val SERVICE_TYPE: String = "_lava._tcp"

    public typealias ParsedRootInviteUri = RootInviteState

    /**
     * Derives a deterministic roomKey bearer secret from an ephemeral rendezvous token during
     * Device Pairing.
     */
    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun derivePairingRoomKey(rendezvousToken: String): String {
        require(rendezvousToken.isNotBlank()) { "rendezvousToken must not be blank" }
        val digest = sha256("lava:pair:$rendezvousToken".encodeToByteArray())
        return digest.toHexString()
    }

    /**
     * Derives a deterministic roomKey bearer secret from the active Root Content Key and Key Epoch
     * digest during Shared Root synchronization.
     */
    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun deriveSharedRootRoomKey(
        rootId: RootId,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): String {
        require(rootId.value.isNotBlank()) { "rootId must not be blank" }
        require(contentKey.isNotEmpty()) { "contentKey must not be empty" }
        val input =
            "lava:root:${rootId.value}:epoch:$keyEpoch:key:${contentKey.toHexString()}"
                .encodeToByteArray()
        return sha256(input).toHexString()
    }

    public suspend fun deriveSharedRootRoomKey(
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): String = deriveSharedRootRoomKey(rootId.toRootId(), contentKey, keyEpoch)

    public suspend fun createPairingPattern(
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

    public suspend fun createPairingTag(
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

    public suspend fun createSharedRootPattern(
        sessionName: String,
        rootId: RootId,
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

    public suspend fun createSharedRootPattern(
        sessionName: String,
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
        maxPeers: Int = 8,
    ): Pattern =
        createSharedRootPattern(sessionName, rootId.toRootId(), contentKey, keyEpoch, maxPeers)

    public suspend fun createSharedRootTag(
        sessionName: String,
        peerKey: String,
        rootId: RootId,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): Tag {
        return LavaTag(
            sessionName = sessionName,
            peerKey = peerKey,
            roomKey = deriveSharedRootRoomKey(rootId, contentKey, keyEpoch),
        )
    }

    public suspend fun createSharedRootTag(
        sessionName: String,
        peerKey: String,
        rootId: String,
        contentKey: ByteArray,
        keyEpoch: Long,
    ): Tag = createSharedRootTag(sessionName, peerKey, rootId.toRootId(), contentKey, keyEpoch)

    public fun formatPairingUri(
        rendezvousToken: String,
        publicKeyHex: String,
        expiresAt: Long,
        deviceFingerprint: String = "",
        sasCode: String = "",
        wsEndpoint: String? = null,
    ): String {
        val base = "lava:pair?r=$rendezvousToken&k=$publicKeyHex&exp=$expiresAt"
        val withFp = if (deviceFingerprint.isNotBlank()) "$base&fp=$deviceFingerprint" else base
        val withSas = if (sasCode.isNotBlank()) "$withFp&sas=$sasCode" else withFp
        return if (!wsEndpoint.isNullOrBlank()) "$withSas&addr=${wsEndpoint.replace(" ", "%20")}"
        else withSas
    }

    public fun parsePairingUri(
        uriOrText: String,
    ): io.github.ptitjes.lava.core.repository.PairingPayloadState? {
        val trimmed = uriOrText.trim()
        if (!trimmed.startsWith("lava:pair?")) return null
        val query = trimmed.substringAfter("lava:pair?")
        val params =
            query.split("&").associate { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
            }
        val token = params["r"]?.takeIf { it.isNotBlank() } ?: return null
        val key = params["k"]?.takeIf { it.isNotBlank() } ?: return null
        val exp = params["exp"]?.toLongOrNull() ?: 0L
        val fp =
            params["fp"]
                ?: (if (key.length >= 16) key.take(16).chunked(4).joinToString("-").uppercase()
                else "")
        val sas =
            params["sas"]
                ?: (if (key.length >= 8) key.take(8).chunked(4).joinToString("-").uppercase()
                else "")
        return io.github.ptitjes.lava.core.repository.PairingPayloadState(
            rendezvousToken = token,
            masterPublicKeyHex = key,
            expiresAt = exp,
            sasCode = sas,
            deviceFingerprint = fp,
            pairingUri = trimmed,
        )
    }

    public fun generateRootInviteUri(
        rootId: RootId,
        name: String,
        roomKey: String,
    ): String =
        formatRootInviteUri(
            rootId = rootId,
            rootName = name,
            roomKey = roomKey,
        )

    public fun generateRootInviteUri(
        rootId: String,
        name: String,
        roomKey: String,
    ): String = generateRootInviteUri(rootId.toRootId(), name, roomKey)

    public fun formatRootInviteUri(
        rootId: RootId,
        rootName: String,
        roomKey: String,
        wsEndpoint: String? = null,
    ): String {
        val encodedName = rootName.replace(" ", "%20")
        val base = "lava:root?id=${rootId.value}&name=$encodedName&key=$roomKey"
        return if (!wsEndpoint.isNullOrBlank()) "$base&addr=${wsEndpoint.replace(" ", "%20")}"
        else base
    }

    public fun formatRootInviteUri(
        rootId: String,
        rootName: String,
        roomKey: String,
        wsEndpoint: String? = null,
    ): String = formatRootInviteUri(rootId.toRootId(), rootName, roomKey, wsEndpoint)

    public fun parseRootInviteUri(uriOrText: String): RootInviteState? {
        val trimmed = uriOrText.trim()
        if (!trimmed.startsWith("lava:root?")) return null
        val query = trimmed.substringAfter("lava:root?")
        val params =
            query.split("&").associate { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
            }
        val id = params["id"]?.takeIf { it.isNotBlank() } ?: return null
        val name = params["name"]?.replace("%20", " ")?.takeIf { it.isNotBlank() } ?: id
        val key = params["key"] ?: ""
        val addr = params["addr"]?.replace("%20", " ")
        val peer = params["peer"]?.replace("%20", " ")
        return RootInviteState(
            rootId = id.toRootId(),
            name = name,
            roomKey = key,
            wsEndpoint = addr,
            hostPeerId = peer?.let { ReplicaId(it) },
        )
    }

    /**
     * Create a [Rendezvous.Existing] for joining a shared root from its invite parameters.
     * Populates [WebSocketAdvertisement] with the host's [hostPeerId] (`serverPeerId`) and
     * [roomKey] so `KtorClientLoom` handshake validation succeeds when dialing another peer's Peer
     * Host Endpoint.
     */
    public fun createExistingRendezvous(
        rootId: RootId,
        wsEndpoint: String?,
        roomKey: String,
        hostPeerId: ReplicaId? = null,
    ): Rendezvous.Existing {
        val sessionName =
            if (rootId.value.startsWith("lava:")) rootId.value else "lava:root:${rootId.value}"
        val resolvedPeerId =
            hostPeerId?.value?.takeIf { it.isNotBlank() }
                ?: "host-${rootId.value.removePrefix("lava:root:")}"
        return if (
            !wsEndpoint.isNullOrBlank() &&
                (wsEndpoint.startsWith("ws://") || wsEndpoint.startsWith("wss://"))
        ) {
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

    public fun createExistingRendezvous(
        rootId: String,
        wsEndpoint: String?,
        roomKey: String,
        hostPeerId: String? = null,
    ): Rendezvous.Existing =
        createExistingRendezvous(
            rootId = rootId.toRootId(),
            wsEndpoint = wsEndpoint,
            roomKey = roomKey,
            hostPeerId = hostPeerId?.let { ReplicaId(it) },
        )

    /** Create a [Rendezvous.Existing] directly from a parsed [RootInviteState]. */
    public fun createExistingRendezvous(invite: RootInviteState): Rendezvous.Existing =
        createExistingRendezvous(
            rootId = invite.rootId,
            wsEndpoint = invite.wsEndpoint,
            roomKey = invite.roomKey,
            hostPeerId = invite.hostPeerId,
        )

    /** Append query parameters `room` and `session` to a WebSocket URL if not already present. */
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

    private suspend fun sha256(data: ByteArray): ByteArray {
        val hasher = CryptographyProvider.Default.get(SHA256).hasher()
        return hasher.hash(data)
    }
}

/** Standard [Tag] implementation holding session credentials and bearer secrets. */
public data class LavaTag(
    override val sessionName: String,
    override val peerKey: String,
    override val roomKey: String,
) : Tag

@Serializable
public data class RootInviteState(
    public val rootId: RootId,
    public val name: String,
    public val roomKey: String,
    public val wsEndpoint: String? = null,
    public val hostPeerId: ReplicaId? = null,
) {
    public val rootName: String
        get() = name

    public val inviteUri: String
        get() =
            LavaRendezvous.formatRootInviteUri(
                rootId = rootId,
                rootName = name,
                roomKey = roomKey,
            )
}
