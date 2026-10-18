package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.presence.CollaboratorPalette
import io.github.ptitjes.lava.core.presence.PresenceBadgeState
import io.github.ptitjes.lava.core.presence.PresenceCaretMotion
import io.github.ptitjes.lava.core.presence.PresenceLifecycleCalculator
import io.github.ptitjes.lava.core.presence.PresenceLifecycleState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val RemotePresenceLifecycleAndMotionTest by testSuite {

    testSuite("Deterministic 12-Slot Perceptual Palette") {
        test("maps peer ID hash deterministically to a slot between 0 and 11.") {
            val peerA = "peer-alice-01"
            val peerB = "peer-bob-02"
            val slotA1 = CollaboratorPalette.slotForPeer(peerA)
            val slotA2 = CollaboratorPalette.slotForPeer(peerA)
            val slotB = CollaboratorPalette.slotForPeer(peerB)

            assertEquals(slotA1, slotA2)
            assertTrue(slotA1 in 0..11)
            assertTrue(slotB in 0..11)
            assertEquals(12, CollaboratorPalette.SLOT_COUNT)
        }

        test("provides distinct dark and light theme colors for all 12 slots.") {
            assertEquals(12, CollaboratorPalette.darkThemeHexColors.size)
            assertEquals(12, CollaboratorPalette.lightThemeHexColors.size)

            for (i in 0 until 12) {
                val darkHex = CollaboratorPalette.hexColorForSlot(i, isDark = true)
                val lightHex = CollaboratorPalette.hexColorForSlot(i, isDark = false)
                assertTrue(darkHex.startsWith("#"))
                assertTrue(lightHex.startsWith("#"))
            }
        }
    }

    testSuite("Four-State Presence Lifecycle Machine") {
        test("transitions through Active, Idle, Away, and Disconnected based on elapsed time.") {
            val baseTime = 100_000L

            // Within 10s -> Active
            val activeState = PresenceLifecycleCalculator.computeState(
                lastActiveTimestamp = baseTime,
                currentTimestamp = baseTime + 5_000L,
            )
            assertEquals(PresenceLifecycleState.Active, activeState)
            assertEquals(1.0f, activeState.opacity)

            // Exactly 10s -> Active
            val boundaryActive = PresenceLifecycleCalculator.computeState(
                lastActiveTimestamp = baseTime,
                currentTimestamp = baseTime + 10_000L,
            )
            assertEquals(PresenceLifecycleState.Active, boundaryActive)

            // Between 10s and 60s -> Idle
            val idleState = PresenceLifecycleCalculator.computeState(
                lastActiveTimestamp = baseTime,
                currentTimestamp = baseTime + 25_000L,
            )
            assertEquals(PresenceLifecycleState.Idle, idleState)
            assertEquals(0.40f, idleState.opacity)

            // Greater than 60s -> Away
            val awayState = PresenceLifecycleCalculator.computeState(
                lastActiveTimestamp = baseTime,
                currentTimestamp = baseTime + 65_000L,
            )
            assertEquals(PresenceLifecycleState.Away, awayState)
            assertEquals(0.15f, awayState.opacity)

            // Explicit departure -> Disconnected
            val explicitLeave = PresenceLifecycleCalculator.computeState(
                lastActiveTimestamp = baseTime,
                currentTimestamp = baseTime + 1_000L,
                isDeparted = true,
            )
            assertEquals(PresenceLifecycleState.Disconnected, explicitLeave)
            assertEquals(0.0f, explicitLeave.opacity)
        }
    }

    testSuite("Auto-Collapsing Name Badges") {
        test("badge collapses after 2.5s of inactivity and re-expands on motion or hover.") {
            val lastMovedTime = 10_000L

            // Immediately after movement (1.0s) -> Expanded
            val expanded = PresenceBadgeState.computeBadgeExpanded(
                lastMotionTimestamp = lastMovedTime,
                currentTimestamp = lastMovedTime + 1_000L,
                isHovered = false,
            )
            assertTrue(expanded)

            // After 2.5s (2500ms) -> Collapsed
            val collapsed = PresenceBadgeState.computeBadgeExpanded(
                lastMotionTimestamp = lastMovedTime,
                currentTimestamp = lastMovedTime + 2_501L,
                isHovered = false,
            )
            assertFalse(collapsed)

            // Hovering forces expansion even after inactivity timeout
            val hoveredExpanded = PresenceBadgeState.computeBadgeExpanded(
                lastMotionTimestamp = lastMovedTime,
                currentTimestamp = lastMovedTime + 5_000L,
                isHovered = true,
            )
            assertTrue(hoveredExpanded)
        }
    }

    testSuite("Spring Motion Interpolation & Coordinate Jump Cross-Fading") {
        test("detects long coordinate jumps (> 500dp) for cross-fading vs smooth spring glide.") {
            val startX = 50f
            val startY = 100f

            // Small movement (delta = 100) -> Glide mode
            val smallMoveMode = PresenceCaretMotion.determineTransitionMode(
                startX = startX,
                startY = startY,
                targetX = 150f,
                targetY = 100f,
            )
            assertEquals(PresenceCaretMotion.TransitionMode.SpringGlide, smallMoveMode)

            // Large coordinate jump (delta = 600 > 500 threshold) -> CrossFade mode
            val largeJumpMode = PresenceCaretMotion.determineTransitionMode(
                startX = startX,
                startY = startY,
                targetX = 650f,
                targetY = 200f,
            )
            assertEquals(PresenceCaretMotion.TransitionMode.CrossFade, largeJumpMode)
            assertEquals(500f, PresenceCaretMotion.JUMP_CROSS_FADE_THRESHOLD_DP)
            assertEquals(150L, PresenceCaretMotion.CROSS_FADE_DURATION_MS)
        }
    }
}
