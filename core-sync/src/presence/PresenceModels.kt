package io.github.ptitjes.lava.core.presence

import kotlin.math.hypot
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.ReplicaId

/**
 * Deterministic 12-slot perceptual color palette for collaborator presence.
 *
 * Provides calibrated color slots ensuring consistent WCAG 3:1 contrast against both dark and light
 * surfaces in LavaTheme.
 */
internal typealias CollaboratorPalette = io.github.ptitjes.lava.core.foundation.CollaboratorPalette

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
    private const val IDLE_THRESHOLD_MS: Long = 10_000L
    private const val AWAY_THRESHOLD_MS: Long = 60_000L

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
    private const val JUMP_CROSS_FADE_THRESHOLD_DP: Float = 500f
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
    val personaId: String? = null,
    val actingForPersonaId: String? = null,
    val actingForDisplayName: String? = null,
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
