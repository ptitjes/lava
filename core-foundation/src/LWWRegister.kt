package io.github.ptitjes.lava.core.foundation

import kotlinx.serialization.Serializable

@Serializable
internal data class LWWRegister<T>(
    public val value: T,
    public val timestamp: Long,
    public val peerId: String,
) {
    public fun merge(other: LWWRegister<T>): LWWRegister<T> {
        val cmp = timestamp.compareTo(other.timestamp)
        return when {
            cmp > 0 -> this
            cmp < 0 -> other
            else -> if (peerId >= other.peerId) this else other
        }
    }
}
