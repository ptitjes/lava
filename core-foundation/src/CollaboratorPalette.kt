package io.github.ptitjes.lava.core.foundation

import us.tractat.kuilt.crdt.ReplicaId

/**
 * Deterministic 12-slot perceptual color palette for collaborator presence.
 *
 * Provides calibrated color slots ensuring consistent WCAG 3:1 contrast against both dark and light
 * surfaces in LavaTheme.
 */
public object CollaboratorPalette {
    public const val SLOT_COUNT: Int = 12

    // Calibrated 12-slot palette for Dark theme
    public val darkThemeHexColors: List<String> =
        listOf(
            "#588EF4", // 0: Blue
            "#57B75B", // 1: Green
            "#F1A83B", // 2: Amber
            "#E55757", // 3: Red
            "#C084FC", // 4: Purple
            "#22D3EE", // 5: Cyan
            "#FB7185", // 6: Rose
            "#34D399", // 7: Emerald
            "#818CF8", // 8: Indigo
            "#A3E635", // 9: Lime
            "#A855F7", // 10: Violet
            "#FB923C", // 11: Orange
        )

    // Calibrated 12-slot palette for Light theme
    public val lightThemeHexColors: List<String> =
        listOf(
            "#2563EB", // 0: Blue
            "#16A34A", // 1: Green
            "#D97706", // 2: Amber
            "#DC2626", // 3: Red
            "#9333EA", // 4: Purple
            "#0891B2", // 5: Cyan
            "#E11D48", // 6: Rose
            "#059669", // 7: Emerald
            "#4F46E5", // 8: Indigo
            "#65A30D", // 9: Lime
            "#7E22CE", // 10: Violet
            "#EA580C", // 11: Orange
        )

    public fun slotForPeer(peerId: ReplicaId): Int {
        val hash = peerId.value.hashCode() and 0x7FFFFFFF
        return hash % SLOT_COUNT
    }

    public fun slotForPeer(peerId: String): Int = slotForPeer(ReplicaId(peerId))

    public fun hexColorForSlot(slot: Int, isDark: Boolean = true): String {
        val normalizedSlot = ((slot % SLOT_COUNT) + SLOT_COUNT) % SLOT_COUNT
        val palette = if (isDark) darkThemeHexColors else lightThemeHexColors
        return palette[normalizedSlot]
    }
}
