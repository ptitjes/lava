package io.github.ptitjes.lava.core.presence

import kotlin.jvm.JvmName
import kotlin.math.hypot
import kotlinx.serialization.Serializable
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

    @JvmName("slotForPeerString")
    public fun slotForPeer(peerId: String): Int = slotForPeer(ReplicaId(peerId))

    public fun hexColorForSlot(slot: Int, isDark: Boolean = true): String {
        val normalizedSlot = ((slot % SLOT_COUNT) + SLOT_COUNT) % SLOT_COUNT
        val palette = if (isDark) darkThemeHexColors else lightThemeHexColors
        return palette[normalizedSlot]
    }
}

/** Four-state presence lifecycle states. */
@Serializable
public enum class PresenceLifecycleState(public val opacity: Float) {
    Active(1.0f),
    Idle(0.40f),
    Away(0.15f),
    Disconnected(0.0f),
}

/** Computes deterministic presence lifecycle transitions. */
public object PresenceLifecycleCalculator {
    public const val IDLE_THRESHOLD_MS: Long = 10_000L
    public const val AWAY_THRESHOLD_MS: Long = 60_000L

    public fun computeState(
        lastActiveTimestamp: Long,
        currentTimestamp: Long,
        isDeparted: Boolean = false,
    ): PresenceLifecycleState {
        if (isDeparted) {
            return PresenceLifecycleState.Disconnected
        }

        val elapsed = (currentTimestamp - lastActiveTimestamp).coerceAtLeast(0L)
        return when {
            elapsed <= IDLE_THRESHOLD_MS -> PresenceLifecycleState.Active
            elapsed <= AWAY_THRESHOLD_MS -> PresenceLifecycleState.Idle
            else -> PresenceLifecycleState.Away
        }
    }
}

/** Auto-collapsing collaborator name badge logic. */
public object PresenceBadgeState {
    public const val AUTO_COLLAPSE_TIMEOUT_MS: Long = 2_500L

    public fun computeBadgeExpanded(
        lastMotionTimestamp: Long,
        currentTimestamp: Long,
        isHovered: Boolean = false,
    ): Boolean {
        if (isHovered) return true
        val elapsed = (currentTimestamp - lastMotionTimestamp).coerceAtLeast(0L)
        return elapsed <= AUTO_COLLAPSE_TIMEOUT_MS
    }
}

/** Spring motion and coordinate transition configuration and evaluation. */
public object PresenceCaretMotion {
    public const val JUMP_CROSS_FADE_THRESHOLD_DP: Float = 500f
    public const val CROSS_FADE_DURATION_MS: Long = 150L

    public enum class TransitionMode {
        SpringGlide,
        CrossFade,
    }

    public fun determineTransitionMode(
        startX: Float,
        startY: Float,
        targetX: Float,
        targetY: Float,
        thresholdDp: Float = JUMP_CROSS_FADE_THRESHOLD_DP,
    ): TransitionMode {
        val distance = hypot((targetX - startX).toDouble(), (targetY - startY).toDouble()).toFloat()
        return if (distance > thresholdDp) {
            TransitionMode.CrossFade
        } else {
            TransitionMode.SpringGlide
        }
    }
}

/** Three-tier cognitive presence density controls. */
@Serializable
public enum class PresenceDensity {
    FullAwareness,
    SubtleGutter,
    DistractionFree,
}

/** Collaborator roster item representing an active participant in the document session. */
@Serializable
public data class CollaboratorRosterItem(
    val peerId: ReplicaId,
    val displayName: String,
    val colorSlot: Int,
    val pingLatencyMs: Long = 0L,
    val activeBlockId: String? = null,
    val cursorOffset: Int = 0,
    val lastActiveTimestamp: Long = 0L,
    val lifecycleState: PresenceLifecycleState = PresenceLifecycleState.Active,
    val isFollowed: Boolean = false,
)

/** Scrollbar awareness marker positioning miniature colored pips on the editor scrollbar track. */
@Serializable
public data class ScrollbarMarker(
    val peerId: ReplicaId,
    val colorSlot: Int,
    val normalizedPosition: Float,
    val blockId: String? = null,
)

/** Utility calculator for scrollbar awareness markers. */
public object ScrollbarMarkerCalculator {
    public fun calculateNormalizedPosition(offset: Int, totalLength: Int): Float {
        if (totalLength <= 0) return 0f
        return (offset.toFloat() / totalLength.toFloat()).coerceIn(0f, 1f)
    }

    public fun calculateBlockNormalizedPosition(
        blockIndex: Int,
        totalBlocks: Int,
        offsetInBlock: Int = 0,
        blockLength: Int = 1,
    ): Float {
        if (totalBlocks <= 0) return 0f
        val blockProgress =
            if (blockLength > 0) (offsetInBlock.toFloat() / blockLength.toFloat()).coerceIn(0f, 1f)
            else 0f
        return ((blockIndex.toFloat() + blockProgress) / totalBlocks.toFloat()).coerceIn(0f, 1f)
    }
}

/** Coordinator for continuous Follow Mode viewport synchronization and soft detachment rules. */
public object FollowModeCoordinator {
    /** Determines whether a local interaction should softly disengage follow mode. */
    public fun shouldDisengage(isLocalAction: Boolean): Boolean {
        return isLocalAction
    }

    /** Finds the target block ID for a given collaborator's cursor offset. */
    public fun findTargetBlockId(
        cursorOffset: Int,
        blockRanges: List<Pair<String, IntRange>>,
    ): String? {
        val matching = blockRanges.firstOrNull { (_, range) -> cursorOffset in range }
        return matching?.first ?: blockRanges.lastOrNull()?.first
    }
}
