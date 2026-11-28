package io.github.ptitjes.lava.ui.theme

import androidx.compose.ui.graphics.Color
import io.github.ptitjes.lava.core.foundation.CollaboratorPalette
import us.tractat.kuilt.crdt.ReplicaId

/** Compose Color mappings for the deterministic 12-slot collaborator perceptual palette. */
public object CollaboratorThemeColors {
    public val Dark: List<Color> =
        CollaboratorPalette.darkThemeHexColors.map { hex ->
            Color(parseColorHex(hex))
        }

    public val Light: List<Color> =
        CollaboratorPalette.lightThemeHexColors.map { hex ->
            Color(parseColorHex(hex))
        }

    public fun colorForPeer(peerId: ReplicaId, isDark: Boolean = true): Color {
        val slot = CollaboratorPalette.slotForPeer(peerId)
        return colorForSlot(slot, isDark)
    }

    public fun colorForSlot(slot: Int, isDark: Boolean = true): Color {
        val palette = if (isDark) Dark else Light
        val slotCount = CollaboratorPalette.SLOT_COUNT
        val normalized = ((slot % slotCount) + slotCount) % slotCount
        return palette[normalized]
    }

    private fun parseColorHex(hex: String): Long {
        val clean = hex.removePrefix("#")
        val colorInt = clean.toLong(16)
        return 0xFF000000L or colorInt
    }
}
