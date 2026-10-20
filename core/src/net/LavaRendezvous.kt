package io.github.ptitjes.lava.core.net

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import us.tractat.kuilt.core.Pattern
import us.tractat.kuilt.core.Tag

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
    ): String {
        val encodedName = name.replace(" ", "%20")
        val encodedAddr = wsEndpoint.replace(" ", "%20")
        return "lava:root?id=$rootId&name=$encodedName&addr=$encodedAddr&key=$roomKey"
    }

    public fun parseRootInviteUri(uriOrText: String): RootInviteState? {
        val trimmed = uriOrText.trim()
        if (!trimmed.startsWith("lava:root?")) return null
        val query = trimmed.substringAfter("lava:root?")
        val params = query.split("&").associate { param ->
            val parts = param.split("=", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
        }
        val id = params["id"] ?: return null
        val name = params["name"]?.replace("%20", " ") ?: id
        val addr = params["addr"]?.replace("%20", " ") ?: ""
        val key = params["key"] ?: ""
        return RootInviteState(
            rootId = id,
            name = name,
            wsEndpoint = addr,
            roomKey = key,
        )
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

public data class RootInviteState(
    val rootId: String,
    val name: String,
    val wsEndpoint: String,
    val roomKey: String,
)
