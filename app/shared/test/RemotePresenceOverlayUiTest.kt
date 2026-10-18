package io.github.ptitjes.lava

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.presence.CollaboratorPalette
import io.github.ptitjes.lava.core.presence.PresenceBadgeState
import io.github.ptitjes.lava.core.presence.PresenceCaretMotion
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import io.github.ptitjes.lava.core.repository.PresenceCaret
import io.github.ptitjes.lava.theme.CollaboratorThemeColors
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

val RemotePresenceOverlayUiTest by testSuite {

    testSuite("Collaborator Perceptual Palette Theme Mapping") {
        test("maps all 12 slots to valid Compose colors for both Dark and Light themes.") {
            assertEquals(12, CollaboratorThemeColors.Dark.size)
            assertEquals(12, CollaboratorThemeColors.Light.size)

            for (slot in 0 until 12) {
                val darkColor = CollaboratorThemeColors.colorForSlot(slot, isDark = true)
                val lightColor = CollaboratorThemeColors.colorForSlot(slot, isDark = false)

                assertNotEquals(Color.Unspecified, darkColor)
                assertNotEquals(Color.Unspecified, lightColor)
                assertEquals(1.0f, darkColor.alpha)
                assertEquals(1.0f, lightColor.alpha)
            }
        }

        test("deterministic peer mapping returns identical color for same peerId.") {
            val peerId = "peer-charlie-99"
            val color1 = CollaboratorThemeColors.colorForPeer(peerId, isDark = true)
            val color2 = CollaboratorThemeColors.colorForPeer(peerId, isDark = true)
            assertEquals(color1, color2)

            val slot = CollaboratorPalette.slotForPeer(peerId)
            assertEquals(CollaboratorThemeColors.colorForSlot(slot, isDark = true), color1)
        }
    }

    testSuite("Presence Lifecycle & Selection Overlays") {
        test("calculates selection alpha scaling across presence lifecycle states.") {
            val baseTime = 50_000L
            val activeCaret = PresenceCaret(
                peerId = "peer-1",
                displayName = "Alice",
                offset = 10,
                selectionStart = 5,
                selectionEnd = 25,
                colorIndex = 1,
                lastActiveTimestamp = baseTime,
            )

            val idleCaret = PresenceCaret(
                peerId = "peer-2",
                displayName = "Bob",
                offset = 40,
                selectionStart = 30,
                selectionEnd = 50,
                colorIndex = 2,
                lastActiveTimestamp = baseTime - 20_000L, // 20s ago -> Idle
            )

            val awayCaret = PresenceCaret(
                peerId = "peer-3",
                displayName = "Charlie",
                offset = 80,
                colorIndex = 3,
                lastActiveTimestamp = baseTime - 70_000L, // 70s ago -> Away
            )

            val activeState = PresenceLifecycleCalculator.computeState(activeCaret.lastActiveTimestamp, baseTime)
            val idleState = PresenceLifecycleCalculator.computeState(idleCaret.lastActiveTimestamp, baseTime)
            val awayState = PresenceLifecycleCalculator.computeState(awayCaret.lastActiveTimestamp, baseTime)

            assertEquals(PresenceLifecycleState.Active, activeState)
            assertEquals(PresenceLifecycleState.Idle, idleState)
            assertEquals(PresenceLifecycleState.Away, awayState)

            // Dark theme base selection alpha is 0.24f
            val baseSelectionAlphaDark = 0.24f
            assertEquals(0.24f, baseSelectionAlphaDark * activeState.opacity)
            assertEquals(0.24f * 0.40f, baseSelectionAlphaDark * idleState.opacity)
            assertEquals(0.24f * 0.15f, baseSelectionAlphaDark * awayState.opacity)
        }
    }

    testSuite("Auto-Collapsing Name Badges & Flag Anchors") {
        test("badge expands upon movement and collapses after 2500ms of inactivity.") {
            val now = 100_000L
            // Recently active (500ms ago) -> expanded
            assertTrue(PresenceBadgeState.computeBadgeExpanded(now - 500L, now, isHovered = false))

            // Active exactly 2500ms ago -> expanded
            assertTrue(PresenceBadgeState.computeBadgeExpanded(now - 2500L, now, isHovered = false))

            // Inactive (2501ms ago) -> collapsed
            assertFalse(PresenceBadgeState.computeBadgeExpanded(now - 2501L, now, isHovered = false))

            // Hovered -> always expanded
            assertTrue(PresenceBadgeState.computeBadgeExpanded(now - 10_000L, now, isHovered = true))
        }
    }

    testSuite("Spring Motion Interpolation & Long-Jump Cross-Fades") {
        test("distinguishes smooth spring transitions from large cross-fade jumps.") {
            // Delta distance <= 500dp -> SpringGlide
            val glideMode = PresenceCaretMotion.determineTransitionMode(
                startX = 100f,
                startY = 100f,
                targetX = 300f,
                targetY = 200f,
            )
            assertEquals(PresenceCaretMotion.TransitionMode.SpringGlide, glideMode)

            // Delta distance > 500dp -> CrossFade
            val crossFadeMode = PresenceCaretMotion.determineTransitionMode(
                startX = 100f,
                startY = 100f,
                targetX = 800f,
                targetY = 200f,
            )
            assertEquals(PresenceCaretMotion.TransitionMode.CrossFade, crossFadeMode)
        }
    }
}
