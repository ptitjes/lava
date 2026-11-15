package io.github.ptitjes.lava.core.access

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.toRootId
import us.tractat.kuilt.crdt.ReplicaId

public data class RootInvite(
    val rootId: RootId,
    val name: String,
    val roomKey: String,
    val wsEndpoint: String? = null,
    val hostPeerId: ReplicaId? = null,
)

public data class PairingPayload(
    val rendezvousToken: String,
    val masterPublicKeyHex: String,
    val expiresAt: Long = 0L,
    val sasCode: String = "",
    val deviceFingerprint: String = "",
)

public interface InviteService {
    public fun formatRootInviteUri(
        rootId: RootId,
        rootName: String = rootId.value,
        roomKey: String = "",
        wsEndpoint: String? = null,
        hostPeerId: ReplicaId? = null,
    ): String

    public fun formatRootInviteUri(
        rootId: String,
        rootName: String = rootId,
        roomKey: String = "",
        wsEndpoint: String? = null,
        hostPeerId: String? = null,
    ): String =
        formatRootInviteUri(
            rootId = rootId.toRootId(),
            rootName = rootName,
            roomKey = roomKey,
            wsEndpoint = wsEndpoint,
            hostPeerId = hostPeerId?.let { ReplicaId(it) },
        )

    public fun parseRootInviteUri(uriOrText: String): RootInvite?

    public fun formatPairingPayload(payload: PairingPayload): String

    public fun parsePairingPayload(uriOrText: String): PairingPayload?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<InviteService>())
@Inject
public class LavaInviteService : InviteService {

    override fun formatRootInviteUri(
        rootId: RootId,
        rootName: String,
        roomKey: String,
        wsEndpoint: String?,
        hostPeerId: ReplicaId?,
    ): String {
        val encodedName = rootName.replace(" ", "%20")
        val base = "lava:root?id=${rootId.value}&name=$encodedName&key=$roomKey"
        val withAddr =
            if (!wsEndpoint.isNullOrBlank()) "$base&addr=${wsEndpoint.replace(" ", "%20")}"
            else base
        return if (hostPeerId != null && hostPeerId.value.isNotBlank())
            "$withAddr&peer=${hostPeerId.value.replace(" ", "%20")}"
        else withAddr
    }

    override fun parseRootInviteUri(uriOrText: String): RootInvite? {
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
        return RootInvite(
            rootId = id.toRootId(),
            name = name,
            roomKey = key,
            wsEndpoint = addr,
            hostPeerId = peer?.let { ReplicaId(it) },
        )
    }

    override fun formatPairingPayload(payload: PairingPayload): String {
        return "lava:pair?token=${payload.rendezvousToken}&key=${payload.masterPublicKeyHex}" +
            "&exp=${payload.expiresAt}&sas=${payload.sasCode}&fp=${payload.deviceFingerprint}"
    }

    override fun parsePairingPayload(uriOrText: String): PairingPayload? {
        val trimmed = uriOrText.trim()
        if (!trimmed.startsWith("lava:pair?")) return null
        val query = trimmed.substringAfter("lava:pair?")
        val params =
            query.split("&").associate { param ->
                val parts = param.split("=", limit = 2)
                if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
            }
        val token = params["token"] ?: return null
        val key = params["key"] ?: return null
        val exp = params["exp"]?.toLongOrNull() ?: 0L
        val sas = params["sas"] ?: ""
        val fp = params["fp"] ?: ""
        return PairingPayload(
            rendezvousToken = token,
            masterPublicKeyHex = key,
            expiresAt = exp,
            sasCode = sas,
            deviceFingerprint = fp,
        )
    }
}
