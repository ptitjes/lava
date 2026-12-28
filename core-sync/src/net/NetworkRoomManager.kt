package io.github.ptitjes.lava.core.net

import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.tractat.kuilt.core.MuxSeam
import us.tractat.kuilt.identity.EphemeralPersona
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.session.Room

/** Handle to an active admitted [Room] and its persistent [MuxSeam]. */
public data class RoomHandle(
    public val channelId: String,
    public val room: Room,
    public val muxSeam: MuxSeam,
)

/** Per-channel frame traffic counters. */
public data class ChannelTrafficStats(
    public val messagesSent: Long = 0L,
    public val messagesReceived: Long = 0L,
)

/**
 * Manages entity-scoped [MuxSeam] channels and composite room lifecycles across Kuilt transport
 * fabrics.
 *
 * Supports Personal Sync Rooms (`lava:user:<userId>`), Shared Root Sync Rooms
 * (`lava:root:<rootId>`), and Ephemeral Throwaway Rooms (`lava:ephemeral:<channelId>`).
 */
public interface NetworkRoomManager : AutoCloseable {
    public val activeRooms: StateFlow<Map<String, Room>>
        get() = MutableStateFlow(emptyMap())

    public val channelTraffic: StateFlow<Map<String, ChannelTrafficStats>>
        get() = MutableStateFlow(emptyMap())

    public val channelLivenessModes: StateFlow<Map<String, RoomLivenessMode>>
        get() = MutableStateFlow(emptyMap())

    override fun close() {}

    /** Atomically opens or retrieves the Personal Sync Room (`lava:user:<userId>`). */
    public suspend fun openUserRoom(userId: String, roomKey: String? = null): RoomHandle

    /** Atomically opens or retrieves a Shared Root Sync Room (`lava:root:<rootId>`). */
    public suspend fun openSharedRootRoom(rootId: RootId, roomKey: String? = null): RoomHandle

    /**
     * Atomically opens or retrieves an Ephemeral Throwaway Room (`lava:ephemeral:<channelId>` or
     * given [channelId]) acting as an in-memory throwaway persona with zero durable writes.
     */
    public suspend fun openEphemeralRoom(
        channelId: String,
        roomKey: String? = null,
        ephemeralPersona: EphemeralPersona? = null,
    ): RoomHandle

    /** Resolves or opens the [Room] associated with the given channel/session identifier. */
    public suspend fun getOrCreateRoom(channelId: String): Room

    /** Creates or retrieves a multiplexed [MuxSeam] for the specified channel identifier. */
    public suspend fun getOrCreateMuxSeam(channelId: String): MuxSeam

    /** Closes and unregisters the room associated with [channelId]. */
    public suspend fun closeRoom(channelId: String)

    /** Associates or clears an encrypted room key for [channelId]. */
    public fun setChannelRoomKey(channelId: String, roomKey: String?) {}

    /**
     * Signals semantic collaborative editing activity on [channelId] so adaptive liveness can ramp
     * heartbeats from the idle background sync profile to the active collaboration profile.
     */
    public fun recordChannelCollaborationActivity(channelId: String) {}

    public companion object {
        public fun userChannelId(personaId: PersonaId): String = userChannelId(personaId.value)

        public fun userChannelId(userId: String): String = "lava:user:$userId"

        public fun rootChannelId(rootId: RootId): String = "lava:root:${rootId.value}"

        public fun rootChannelId(rootId: String): String = "lava:root:$rootId"

        public fun ephemeralChannelId(sessionId: String): String = "lava:ephemeral:$sessionId"
    }
}
