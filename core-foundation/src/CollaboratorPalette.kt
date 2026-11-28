package io.github.ptitjes.lava.core.foundation

import io.github.ptitjes.lava.core.foundation.util.fnv1a64

public object CollaboratorPalette {
    public val COLORS: List<ULong> =
        listOf(
            0xFFE06C75uL,
            0xFFE5C07BuL,
            0xFF98C379uL,
            0xFF56B6C2uL,
            0xFF61AFEFuL,
            0xFFC678DDuL,
            0xFFD19A66uL,
            0xFFBE5046uL,
        )

    public fun colorForPeer(peerId: String): ULong {
        val hash = fnv1a64(peerId)
        val index = (hash % COLORS.size.toULong()).toInt()
        return COLORS[index]
    }
}
