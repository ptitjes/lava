package io.github.ptitjes.lava.net

internal const val MDNS_TXT_NODE: String = "node"
internal const val MDNS_TXT_STARTED_AT: String = "startedAt"
internal const val MDNS_TXT_INSTANCE: String = "instance"
internal const val MDNS_MAX_REFUSED_ATTEMPTS: Int = 4
internal const val MDNS_EVICTED_ENDPOINT_LIMIT: Int = 128

internal const val MDNS_CLOSE_SUPERSEDED_INSTANCE: String = "Superseded by new instance session"
internal const val MDNS_CLOSE_SUPERSEDED_TIE_BREAK: String =
    "Superseded by tie-break preferred connection"
internal const val MDNS_CLOSE_DEDUPLICATED: String =
    "Deduplicated connection in favor of existing link"

private val MDNS_REFUSED_BACKOFF_MS: LongArray = longArrayOf(250L, 500L, 1_000L, 2_000L)

internal data class MdnsSeamKey(
    val selfId: String,
    val sessionName: String,
    val roomKey: String?,
) {
    fun matches(otherSelfId: String, otherSessionName: String, otherRoomKey: String?): Boolean =
        selfId == otherSelfId &&
            sessionName == otherSessionName &&
            roomKeysMatch(roomKey, otherRoomKey)
}

internal fun roomKeysMatch(first: String?, second: String?): Boolean =
    (first.isNullOrEmpty() && second.isNullOrEmpty()) || first == second

internal fun <S : Any> findReusableMdnsSeam(
    seams: Iterable<S>,
    selfId: String,
    sessionName: String,
    roomKey: String?,
    isClosed: (S) -> Boolean,
    keyOf: (S) -> MdnsSeamKey,
): S? = seams.firstOrNull { candidate ->
    !isClosed(candidate) &&
        keyOf(candidate)
            .matches(
                otherSelfId = selfId,
                otherSessionName = sessionName,
                otherRoomKey = roomKey,
            )
}

internal fun shouldAcceptIncomingInstance(
    remoteInstanceId: String?,
    retiredInstances: Set<String>,
): Boolean = remoteInstanceId == null || remoteInstanceId !in retiredInstances

internal fun shouldRedialAfterClose(
    code: Short?,
    message: String?,
    normalCode: Short,
    tryAgainLaterCode: Short,
): Boolean {
    if (message == MDNS_CLOSE_SUPERSEDED_INSTANCE) {
        return false
    }
    if (code == null) {
        return true
    }
    if (code != normalCode && code != tryAgainLaterCode) {
        return true
    }
    return message == MDNS_CLOSE_SUPERSEDED_TIE_BREAK || message == MDNS_CLOSE_DEDUPLICATED
}

internal data class MdnsEndpointKey(
    val serverPeerId: String,
    val host: String,
    val port: Int,
    val instanceId: String?,
)

internal data class MdnsNodeEpoch(
    val node: String,
    val startedAt: Long,
    val serverPeerId: String,
)

internal fun parseNodeEpoch(
    serverPeerId: String,
    txtExtensions: Map<String, String>,
): MdnsNodeEpoch? {
    val node = txtExtensions[MDNS_TXT_NODE]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val startedAt = txtExtensions[MDNS_TXT_STARTED_AT]?.trim()?.toLongOrNull() ?: return null
    if (startedAt <= 0L) return null
    return MdnsNodeEpoch(node = node, startedAt = startedAt, serverPeerId = serverPeerId)
}

internal enum class NodeSupersedeDecision {
    KeepBoth,
    SupersedeExisting,
    IgnoreIncomingStale,
}

internal fun evaluateNodeSupersede(
    existing: MdnsNodeEpoch?,
    incoming: MdnsNodeEpoch,
): NodeSupersedeDecision {
    if (existing == null || existing.node != incoming.node) {
        return NodeSupersedeDecision.KeepBoth
    }
    if (existing.serverPeerId == incoming.serverPeerId) {
        return NodeSupersedeDecision.KeepBoth
    }
    return when {
        incoming.startedAt > existing.startedAt -> NodeSupersedeDecision.SupersedeExisting
        incoming.startedAt < existing.startedAt -> NodeSupersedeDecision.IgnoreIncomingStale
        else -> NodeSupersedeDecision.KeepBoth
    }
}

internal fun mdnsRefusedBackoffMs(attempt: Int): Long {
    val index = (attempt - 1).coerceIn(0, MDNS_REFUSED_BACKOFF_MS.lastIndex)
    return MDNS_REFUSED_BACKOFF_MS[index]
}

internal fun isConnectionRefusedException(error: Throwable): Boolean {
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 16) {
        val simpleName = current::class.simpleName
        val message = current.message.orEmpty()
        if (
            simpleName == "ConnectException" ||
                message.contains("ECONNREFUSED", ignoreCase = true) ||
                message.contains("Connection refused", ignoreCase = true)
        ) {
            return true
        }
        val next = current.cause
        current = if (next === current) null else next
        depth++
    }
    return false
}
