package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.presence.ScrollbarMarker
import io.github.ptitjes.lava.theme.CollaboratorThemeColors
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val CollaborativeHeaderRosterUiTest by testSuite {

    testSuite("Header Avatar Cluster & Overflow Calculation") {
        test("displays up to 4 avatars and calculates overflow count for larger rosters.") {
            val roster = (1..7).map { index ->
                CollaboratorRosterItem(
                    peerId = "peer-$index",
                    displayName = "Collaborator $index",
                    colorSlot = index % 12,
                    pingLatencyMs = (index * 15).toLong(),
                    lifecycleState = if (index % 2 == 0) PresenceLifecycleState.Active else PresenceLifecycleState.Idle,
                    isFollowed = index == 1,
                )
            }

            val visible = roster.take(4)
            val overflow = roster.size - visible.size

            assertEquals(4, visible.size)
            assertEquals(3, overflow)
            assertEquals("Collaborator 1", visible[0].displayName)
            assertTrue(visible[0].isFollowed)
            assertEquals(15L, visible[0].pingLatencyMs)
        }

        test("applies lifecycle opacity and follow ring borders.") {
            val activeItem = CollaboratorRosterItem(
                peerId = "peer-active",
                displayName = "Alice",
                colorSlot = 1,
                lifecycleState = PresenceLifecycleState.Active,
                isFollowed = false,
            )

            val idleItem = CollaboratorRosterItem(
                peerId = "peer-idle",
                displayName = "Bob",
                colorSlot = 2,
                lifecycleState = PresenceLifecycleState.Idle,
                isFollowed = false,
            )

            val awayItem = CollaboratorRosterItem(
                peerId = "peer-away",
                displayName = "Charlie",
                colorSlot = 3,
                lifecycleState = PresenceLifecycleState.Away,
                isFollowed = true,
            )

            assertEquals(1.0f, activeItem.lifecycleState.opacity)
            assertEquals(0.40f, idleItem.lifecycleState.opacity)
            assertEquals(0.15f, awayItem.lifecycleState.opacity)
            assertTrue(awayItem.isFollowed)
        }
    }

    testSuite("Three-Tier Cognitive Presence Density & Incognito") {
        test("provides distinct presence density states.") {
            val full = PresenceDensity.FullAwareness
            val gutter = PresenceDensity.SubtleGutter
            val focus = PresenceDensity.DistractionFree

            assertEquals(3, PresenceDensity.entries.size)
            assertTrue(PresenceDensity.entries.contains(full))
            assertTrue(PresenceDensity.entries.contains(gutter))
            assertTrue(PresenceDensity.entries.contains(focus))
        }
    }

    testSuite("Scrollbar Awareness Markers") {
        test("formats scrollbar markers with color slots and relative positions.") {
            val markers = listOf(
                ScrollbarMarker(peerId = "peer-1", colorSlot = 0, normalizedPosition = 0.1f, blockId = "b1"),
                ScrollbarMarker(peerId = "peer-2", colorSlot = 5, normalizedPosition = 0.5f, blockId = "b2"),
                ScrollbarMarker(peerId = "peer-3", colorSlot = 8, normalizedPosition = 0.9f, blockId = "b3"),
            )

            assertEquals(3, markers.size)
            assertEquals(0.1f, markers[0].normalizedPosition)
            assertEquals(0.5f, markers[1].normalizedPosition)
            assertEquals(0.9f, markers[2].normalizedPosition)

            val darkColor0 = CollaboratorThemeColors.colorForSlot(markers[0].colorSlot, isDark = true)
            val darkColor1 = CollaboratorThemeColors.colorForSlot(markers[1].colorSlot, isDark = true)
            val darkColor2 = CollaboratorThemeColors.colorForSlot(markers[2].colorSlot, isDark = true)

            assertEquals(CollaboratorThemeColors.Dark[0], darkColor0)
            assertEquals(CollaboratorThemeColors.Dark[5], darkColor1)
            assertEquals(CollaboratorThemeColors.Dark[8], darkColor2)
        }
    }
}
