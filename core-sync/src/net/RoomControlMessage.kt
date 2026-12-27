package io.github.ptitjes.lava.core.net

/**
 * Lightweight control messages exchanged between admitted room peers.
 *
 * Uses a reserved frame tag byte (0xFE) to ensure control messages do not collide with
 * entity-scoped [us.tractat.kuilt.core.MuxSeam] channels (such as 0x00 for quilt synchronization
 * and 0x01 for presence).
 */
internal sealed interface RoomControlMessage {
    /**
     * Broadcast by each admitted peer upon room join and admission to announce its platform
     * election priority tier (Desktop = 100, Mobile = 50, Web = 10).
     */
    public data class PriorityAnnouncement(public val priority: Int) : RoomControlMessage

    /**
     * Broadcast by an active host right before stepping down for a higher-priority peer so joiners
     * can leave and re-enter `electLobby` immediately without waiting for heartbeat timeout.
     */
    public data class HostSteppingDown(public val higherPriority: Int) : RoomControlMessage

    public companion object {
        private const val CONTROL_TAG: Byte = 0xFE.toByte()
        private const val TYPE_PRIORITY_ANNOUNCEMENT: Byte = 0x01
        private const val TYPE_HOST_STEPPING_DOWN: Byte = 0x02

        public fun encode(message: RoomControlMessage): ByteArray =
            when (message) {
                is PriorityAnnouncement ->
                    byteArrayOf(
                        CONTROL_TAG,
                        TYPE_PRIORITY_ANNOUNCEMENT,
                        (message.priority ushr 24).toByte(),
                        (message.priority ushr 16).toByte(),
                        (message.priority ushr 8).toByte(),
                        message.priority.toByte(),
                    )
                is HostSteppingDown ->
                    byteArrayOf(
                        CONTROL_TAG,
                        TYPE_HOST_STEPPING_DOWN,
                        (message.higherPriority ushr 24).toByte(),
                        (message.higherPriority ushr 16).toByte(),
                        (message.higherPriority ushr 8).toByte(),
                        message.higherPriority.toByte(),
                    )
            }

        public fun decode(payload: ByteArray): RoomControlMessage? {
            if (payload.size < 6 || payload[0] != CONTROL_TAG) return null
            val p =
                ((payload[2].toInt() and 0xFF) shl 24) or
                    ((payload[3].toInt() and 0xFF) shl 16) or
                    ((payload[4].toInt() and 0xFF) shl 8) or
                    (payload[5].toInt() and 0xFF)
            return when (payload[1]) {
                TYPE_PRIORITY_ANNOUNCEMENT -> PriorityAnnouncement(p)
                TYPE_HOST_STEPPING_DOWN -> HostSteppingDown(p)
                else -> null
            }
        }
    }
}
