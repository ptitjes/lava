@file:Suppress(
    "TooManyFunctions",
    "LongMethod",
    "CyclomaticComplexMethod",
    "LargeClass",
)

package io.github.ptitjes.lava.core.net

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.toRootId
import io.github.ptitjes.lava.core.identity.PairingPayloadState
import kotlinx.serialization.Serializable
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Tag
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.PersonaId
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

    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun derivePersonalRoomKey(
        personaId: PersonaId,
        personalSyncSecret: ByteArray,
    ): String = derivePersonalRoomKey(personaId.value, personalSyncSecret)

    /**
     * Derives a deterministic roomKey bearer secret from the active User's personal sync secret
     * during Personal Sync Room synchronization (`lava:user:<userId>`).
     */
    @OptIn(ExperimentalStdlibApi::class)
    public suspend fun derivePersonalRoomKey(
        userId: String,
        personalSyncSecret: ByteArray,
    ): String {
        require(userId.isNotBlank()) { "userId must not be blank" }
        require(personalSyncSecret.isNotEmpty()) { "personalSyncSecret must not be empty" }
        val input = "lava:user:$userId:key:${personalSyncSecret.toHexString()}".encodeToByteArray()
        return sha256(input).toHexString()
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

    public fun formatPairingUri(
        rendezvousToken: String,
        publicKeyHex: String,
        expiresAt: Long,
        deviceFingerprint: String = "",
        sasCode: String = "",
        wsEndpoint: String? = null,
        tlsPin: String? = null,
    ): String {
        val base = "lava:pair?r=$rendezvousToken&k=$publicKeyHex&exp=$expiresAt"
        val withFp = if (deviceFingerprint.isNotBlank()) "$base&fp=$deviceFingerprint" else base
        val withSas = if (sasCode.isNotBlank()) "$withFp&sas=$sasCode" else withFp
        val withAddr =
            if (!wsEndpoint.isNullOrBlank()) "$withSas&addr=${wsEndpoint.replace(" ", "%20")}"
            else withSas
        return if (!tlsPin.isNullOrBlank()) "$withAddr&pin=${percentEncodeQueryValue(tlsPin)}"
        else withAddr
    }

    public fun parsePairingUri(
        uriOrText: String,
    ): PairingPayloadState? {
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
        val pin = (params["pin"] ?: params["tlsPin"])?.let(::percentDecodeQueryValue) ?: ""
        return PairingPayloadState(
            rendezvousToken = token,
            masterPublicKeyHex = key,
            expiresAt = exp,
            sasCode = sas,
            deviceFingerprint = fp,
            pairingUri = trimmed,
            ephemeralPublicKeyHex = key,
            tlsPin = pin,
        )
    }

    public fun generateRootInviteUri(
        rootId: RootId,
        name: String,
        roomKey: String,
        tlsPin: String? = null,
    ): String =
        formatRootInviteUri(
            rootId = rootId,
            rootName = name,
            roomKey = roomKey,
            tlsPin = tlsPin,
        )

    public fun formatRootInviteUri(
        rootId: RootId,
        rootName: String,
        roomKey: String,
        wsEndpoint: String? = null,
        tlsPin: String? = null,
    ): String {
        val encodedName = rootName.replace(" ", "%20")
        val base = "lava:root?id=${rootId.value}&name=$encodedName&key=$roomKey"
        val withAddr =
            if (!wsEndpoint.isNullOrBlank()) "$base&addr=${wsEndpoint.replace(" ", "%20")}"
            else base
        return if (!tlsPin.isNullOrBlank()) "$withAddr&pin=${percentEncodeQueryValue(tlsPin)}"
        else withAddr
    }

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
        val pin = (params["pin"] ?: params["tlsPin"])?.let(::percentDecodeQueryValue)
        return RootInviteState(
            rootId = id.toRootId(),
            name = name,
            roomKey = key,
            wsEndpoint = addr,
            hostPeerId = peer?.let { ReplicaId(it) },
            tlsPin = pin,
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
        tlsPin: String? = null,
    ): Rendezvous.Existing {
        val sessionName =
            if (rootId.value.startsWith("lava:")) rootId.value else "lava:root:${rootId.value}"
        val resolvedPeerId =
            hostPeerId?.value?.takeIf { it.isNotBlank() }
                ?: "host-${rootId.value.removePrefix("lava:root:")}"
        val resolvedPin = tlsPin
        val resolvedEndpoint =
            if (
                !wsEndpoint.isNullOrBlank() && !resolvedPin.isNullOrBlank() && "pin=" !in wsEndpoint
            ) {
                val sep = if ('?' in wsEndpoint) "&" else "?"
                "$wsEndpoint${sep}pin=${percentEncodeQueryValue(resolvedPin)}"
            } else {
                wsEndpoint
            }
        return if (
            !resolvedEndpoint.isNullOrBlank() &&
                (resolvedEndpoint.startsWith("ws://") || resolvedEndpoint.startsWith("wss://"))
        ) {
            Rendezvous.Existing(
                WebSocketAdvertisement(
                    url = resolvedEndpoint,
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
                    tlsPin = resolvedPin,
                ),
            )
        }
    }

    /** Create a [Rendezvous.Existing] directly from a parsed [RootInviteState]. */
    public fun createExistingRendezvous(invite: RootInviteState): Rendezvous.Existing =
        createExistingRendezvous(
            rootId = invite.rootId,
            wsEndpoint = invite.wsEndpoint,
            roomKey = invite.roomKey,
            hostPeerId = invite.hostPeerId,
            tlsPin = invite.tlsPin,
        )

    /**
     * Append query parameters `room`, `session`, and `pin` to a WebSocket URL if not already
     * present.
     */
    public fun enrichWebSocketUrl(
        url: String,
        roomKey: String?,
        sessionName: String?,
        tlsPin: String? = null,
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
        if (!tlsPin.isNullOrBlank() && "pin=" !in result) {
            val sep = if ('?' in result) "&" else "?"
            result = "$result${sep}pin=${percentEncodeQueryValue(tlsPin)}"
        }
        return result
    }

    private fun percentEncodeQueryValue(value: String): String {
        val bytes = value.encodeToByteArray()
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val isUnreservedOrColon =
                (c in 'A'.code..'Z'.code) ||
                    (c in 'a'.code..'z'.code) ||
                    (c in '0'.code..'9'.code) ||
                    c == '-'.code ||
                    c == '_'.code ||
                    c == '.'.code ||
                    c == '~'.code ||
                    c == ':'.code
            if (isUnreservedOrColon) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append("0123456789ABCDEF"[c ushr 4])
                sb.append("0123456789ABCDEF"[c and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun percentDecodeQueryValue(value: String): String {
        if ('%' !in value) return value
        val out = ArrayList<Byte>(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length) {
                val hi = hexDigit(value[i + 1])
                val lo = hexDigit(value[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                    continue
                }
            }
            for (b in ch.toString().encodeToByteArray()) {
                out.add(b)
            }
            i++
        }
        return out.toByteArray().decodeToString()
    }

    private fun hexDigit(c: Char): Int =
        when (c) {
            in '0'..'9' -> c - '0'
            in 'A'..'F' -> c - 'A' + 10
            in 'a'..'f' -> c - 'a' + 10
            else -> -1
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
    public val tlsPin: String? = null,
) : Tag

@Serializable
public data class RootInviteState(
    public val rootId: RootId,
    public val name: String,
    public val roomKey: String,
    public val wsEndpoint: String? = null,
    public val hostPeerId: ReplicaId? = null,
    public val tlsPin: String? = null,
) {
    public val rootName: String
        get() = name

    public val inviteUri: String
        get() =
            LavaRendezvous.formatRootInviteUri(
                rootId = rootId,
                rootName = name,
                roomKey = roomKey,
                wsEndpoint = wsEndpoint,
                tlsPin = tlsPin,
            )
}
