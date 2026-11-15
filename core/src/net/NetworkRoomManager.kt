package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.session.Room

/**
 * Manages entity-scoped [MuxSeam] channels and composite room lifecycles across Kuilt transport
 * fabrics.
 *
 * Supports User Channels (`lava:user:<userId>`), Root Channels (`lava:root:<rootId>`), and Document
 * Channels (`lava:doc:<docId>`).
 */
public interface NetworkRoomManager : AutoCloseable {
    public val activeRooms: StateFlow<Map<String, Room>>
        get() = MutableStateFlow(emptyMap())

    override fun close() {}

    /** Resolves or opens the [Room] associated with the given channel/session identifier. */
    public suspend fun getOrCreateRoom(channelId: String): Room

    /** Creates or retrieves a multiplexed [MuxSeam] for the specified channel identifier. */
    public suspend fun getOrCreateMuxSeam(channelId: String): MuxSeam

    /** Closes and unregisters the room associated with [channelId]. */
    public suspend fun closeRoom(channelId: String)

    /** Associates or clears an encrypted room key for [channelId]. */
    public fun setChannelRoomKey(channelId: String, roomKey: String?) {}

    public companion object {
        public fun userChannelId(userId: String): String = "lava:user:$userId"

        public fun rootChannelId(rootId: RootId): String = "lava:root:${rootId.value}"

        public fun rootChannelId(rootId: String): String = "lava:root:$rootId"

        public fun documentChannelId(docId: DocId): String = "lava:doc:${docId.value}"

        public fun documentChannelId(docId: String): String = "lava:doc:$docId"
    }
}
