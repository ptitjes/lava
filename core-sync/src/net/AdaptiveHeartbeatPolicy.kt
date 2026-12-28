package io.github.ptitjes.lava.core.net

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import us.tractat.kuilt.liveness.HeartbeatConfig

/** Liveness profile applied to a sync room's Kuilt [HeartbeatConfig]. */
public enum class RoomLivenessMode {
    /** Battery-efficient quiet background sync profile (ADR-0003 §6: 15s ping / 45s timeout). */
    Idle,

    /** Responsive active collaborative editing profile (ADR-0003 §6: 1s ping / 3s timeout). */
    Active,
}

/**
 * Adaptive heartbeat configuration aligned with ADR-0003 §6.
 *
 * Because Kuilt `0.7.9`'s `HeartbeatPartitionDetector` captures an immutable [HeartbeatConfig] per
 * `SeamRoom`, live mid-session switching requires tearing down and rebuilding the `SeamRoom` (which
 * disrupts active WebSocket editing sessions and can drop ephemeral presence frames). By default
 * [restartOnModeSwitch] is `false`: rooms start on [idle] (`15s / 45s`, preventing brief-pause
 * false positives), [RoomLivenessMode] still tracks [idle]/[active] transitions with
 * [rampDownHysteresis] and [minModeSwitchCooldown], and any room created or re-adopted while
 * [RoomLivenessMode.Active] picks up [active] (`1s / 3s`). Set [restartOnModeSwitch] to `true` only
 * when explicit live `SeamRoom` swaps are desired (or until Kuilt supports mutable heartbeat
 * configs in place).
 */
public data class AdaptiveHeartbeatConfig(
    public val idle: HeartbeatConfig = DEFAULT_IDLE,
    public val active: HeartbeatConfig = DEFAULT_ACTIVE,
    public val rampDownHysteresis: Duration = DEFAULT_RAMP_DOWN_HYSTERESIS,
    public val minModeSwitchCooldown: Duration = DEFAULT_MIN_MODE_SWITCH_COOLDOWN,
    public val restartOnModeSwitch: Boolean = false,
) {
    init {
        require(!rampDownHysteresis.isNegative()) {
            "rampDownHysteresis must be non-negative, was $rampDownHysteresis"
        }
        require(!minModeSwitchCooldown.isNegative()) {
            "minModeSwitchCooldown must be non-negative, was $minModeSwitchCooldown"
        }
    }

    public val isAdaptive: Boolean
        get() = idle != active

    public fun configFor(mode: RoomLivenessMode): HeartbeatConfig =
        when (mode) {
            RoomLivenessMode.Idle -> idle
            RoomLivenessMode.Active -> active
        }

    public companion object {
        public val DEFAULT_IDLE: HeartbeatConfig =
            HeartbeatConfig(
                interval = 15.seconds,
                timeout = 45.seconds,
                reconnectWindow = 45.seconds,
            )

        public val DEFAULT_ACTIVE: HeartbeatConfig =
            HeartbeatConfig(
                interval = 1.seconds,
                timeout = 3.seconds,
                reconnectWindow = 3.seconds,
            )

        public val DEFAULT_RAMP_DOWN_HYSTERESIS: Duration = 30.seconds

        public val DEFAULT_MIN_MODE_SWITCH_COOLDOWN: Duration = 10.seconds

        /** Returns a non-adaptive configuration that always applies [config] without restarts. */
        public fun fixed(config: HeartbeatConfig): AdaptiveHeartbeatConfig =
            AdaptiveHeartbeatConfig(
                idle = config,
                active = config,
                rampDownHysteresis = Duration.ZERO,
                minModeSwitchCooldown = Duration.ZERO,
            )
    }
}

internal data class ChannelLivenessUpdate(
    val appliedMode: RoomLivenessMode,
    val shouldRestart: Boolean,
    val nextCheckDelay: Duration?,
)

private data class ChannelState(
    val appliedMode: RoomLivenessMode = RoomLivenessMode.Idle,
    val lastActivityAt: Instant? = null,
    val lastAppliedAt: Instant? = null,
)

/**
 * Lock-free per-channel state machine governing adaptive [RoomLivenessMode] transitions.
 *
 * Uses immutable snapshots inside [AtomicReference] with CAS retry loops (no side effects inside
 * CAS blocks) so decisions returned to callers always reflect the committed transition.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class AdaptiveHeartbeatController(
    public val config: AdaptiveHeartbeatConfig = AdaptiveHeartbeatConfig(),
) {
    private val states = AtomicReference<Map<String, ChannelState>>(emptyMap())

    public fun modeFor(channelId: String): RoomLivenessMode =
        states.load()[channelId]?.appliedMode ?: RoomLivenessMode.Idle

    public fun heartbeatConfigFor(channelId: String): HeartbeatConfig =
        config.configFor(modeFor(channelId))

    public fun allModes(): Map<String, RoomLivenessMode> =
        states.load().mapValues { (_, state) -> state.appliedMode }

    public fun recordActivity(
        channelId: String,
        now: Instant,
        hasRemotePeers: Boolean,
    ): ChannelLivenessUpdate {
        if (!config.isAdaptive) {
            return ChannelLivenessUpdate(
                appliedMode = RoomLivenessMode.Idle,
                shouldRestart = false,
                nextCheckDelay = null,
            )
        }
        return updateChannel(channelId) { current ->
            val withActivity = current.copy(lastActivityAt = now)
            if (!hasRemotePeers) {
                if (current.appliedMode == RoomLivenessMode.Active) {
                    // Do not churn a solo room; wait for scheduled idle check to drop mode quietly.
                    withActivity to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Active,
                            shouldRestart = false,
                            nextCheckDelay = config.rampDownHysteresis,
                        )
                } else {
                    withActivity to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Idle,
                            shouldRestart = false,
                            nextCheckDelay = null,
                        )
                }
            } else if (current.appliedMode == RoomLivenessMode.Active) {
                withActivity to
                    ChannelLivenessUpdate(
                        appliedMode = RoomLivenessMode.Active,
                        shouldRestart = false,
                        nextCheckDelay = config.rampDownHysteresis,
                    )
            } else {
                val cooldownRemaining = cooldownRemaining(current.lastAppliedAt, now, config)
                if (cooldownRemaining <= Duration.ZERO) {
                    val next =
                        withActivity.copy(
                            appliedMode = RoomLivenessMode.Active,
                            lastAppliedAt = now,
                        )
                    next to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Active,
                            shouldRestart = config.restartOnModeSwitch,
                            nextCheckDelay = config.rampDownHysteresis,
                        )
                } else {
                    withActivity to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Idle,
                            shouldRestart = false,
                            nextCheckDelay = cooldownRemaining,
                        )
                }
            }
        }
    }

    public fun onRemotePeerJoined(channelId: String, now: Instant): ChannelLivenessUpdate {
        if (!config.isAdaptive) {
            return ChannelLivenessUpdate(
                appliedMode = RoomLivenessMode.Idle,
                shouldRestart = false,
                nextCheckDelay = null,
            )
        }
        return updateChannel(channelId) { current ->
            val lastActivity = current.lastActivityAt
            if (lastActivity == null) {
                return@updateChannel current to
                    ChannelLivenessUpdate(
                        appliedMode = current.appliedMode,
                        shouldRestart = false,
                        nextCheckDelay = null,
                    )
            }
            val idleFor = (now - lastActivity).coerceAtLeast(Duration.ZERO)
            val hysteresisRemaining = config.rampDownHysteresis - idleFor
            if (current.appliedMode == RoomLivenessMode.Active) {
                return@updateChannel current to
                    ChannelLivenessUpdate(
                        appliedMode = RoomLivenessMode.Active,
                        shouldRestart = false,
                        nextCheckDelay = hysteresisRemaining.coerceAtLeast(Duration.ZERO),
                    )
            }
            if (hysteresisRemaining <= Duration.ZERO) {
                current to
                    ChannelLivenessUpdate(
                        appliedMode = RoomLivenessMode.Idle,
                        shouldRestart = false,
                        nextCheckDelay = null,
                    )
            } else {
                val cooldownRemaining = cooldownRemaining(current.lastAppliedAt, now, config)
                if (cooldownRemaining <= Duration.ZERO) {
                    val next =
                        current.copy(
                            appliedMode = RoomLivenessMode.Active,
                            lastAppliedAt = now,
                        )
                    next to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Active,
                            shouldRestart = config.restartOnModeSwitch,
                            nextCheckDelay = hysteresisRemaining,
                        )
                } else {
                    current to
                        ChannelLivenessUpdate(
                            appliedMode = RoomLivenessMode.Idle,
                            shouldRestart = false,
                            nextCheckDelay = cooldownRemaining,
                        )
                }
            }
        }
    }

    public fun onScheduledCheck(
        channelId: String,
        now: Instant,
        hasRemotePeers: Boolean,
    ): ChannelLivenessUpdate {
        if (!config.isAdaptive) {
            return idleNoOp()
        }
        return updateChannel(channelId) { current ->
            val lastActivity =
                current.lastActivityAt
                    ?: return@updateChannel current to
                        ChannelLivenessUpdate(
                            appliedMode = current.appliedMode,
                            shouldRestart = false,
                            nextCheckDelay = null,
                        )
            val idleFor = (now - lastActivity).coerceAtLeast(Duration.ZERO)
            val hysteresisRemaining = config.rampDownHysteresis - idleFor
            if (hysteresisRemaining > Duration.ZERO) {
                evaluateActiveWindow(current, now, hasRemotePeers, hysteresisRemaining, config)
            } else {
                evaluateIdleWindow(current, now, hasRemotePeers, config)
            }
        }
    }

    public fun remove(channelId: String) {
        states.update { it - channelId }
    }

    public fun clear() {
        states.store(emptyMap())
    }

    private fun updateChannel(
        channelId: String,
        transform: (ChannelState) -> Pair<ChannelState, ChannelLivenessUpdate>,
    ): ChannelLivenessUpdate {
        while (true) {
            val snapshot = states.load()
            val current = snapshot[channelId] ?: ChannelState()
            val (nextState, update) = transform(current)
            val nextSnapshot =
                if (nextState == current) {
                    snapshot
                } else {
                    snapshot + (channelId to nextState)
                }
            if (nextSnapshot === snapshot || states.compareAndSet(snapshot, nextSnapshot)) {
                return update
            }
        }
    }
}

private fun evaluateActiveWindow(
    current: ChannelState,
    now: Instant,
    hasRemotePeers: Boolean,
    hysteresisRemaining: Duration,
    config: AdaptiveHeartbeatConfig,
): Pair<ChannelState, ChannelLivenessUpdate> {
    if (current.appliedMode == RoomLivenessMode.Active) {
        return current to
            ChannelLivenessUpdate(
                appliedMode = RoomLivenessMode.Active,
                shouldRestart = false,
                nextCheckDelay = hysteresisRemaining,
            )
    }
    if (!hasRemotePeers) {
        return current to idleNoOp()
    }
    return transitionWithCooldown(
        current = current,
        targetMode = RoomLivenessMode.Active,
        now = now,
        nextCheckDelayAfterSwitch = hysteresisRemaining,
        config = config,
    )
}

private fun evaluateIdleWindow(
    current: ChannelState,
    now: Instant,
    hasRemotePeers: Boolean,
    config: AdaptiveHeartbeatConfig,
): Pair<ChannelState, ChannelLivenessUpdate> {
    if (current.appliedMode == RoomLivenessMode.Idle) {
        return current to idleNoOp()
    }
    if (!hasRemotePeers) {
        return current.copy(appliedMode = RoomLivenessMode.Idle) to idleNoOp()
    }
    return transitionWithCooldown(
        current = current,
        targetMode = RoomLivenessMode.Idle,
        now = now,
        nextCheckDelayAfterSwitch = null,
        config = config,
    )
}

private fun transitionWithCooldown(
    current: ChannelState,
    targetMode: RoomLivenessMode,
    now: Instant,
    nextCheckDelayAfterSwitch: Duration?,
    config: AdaptiveHeartbeatConfig,
): Pair<ChannelState, ChannelLivenessUpdate> {
    val cooldownRemaining = cooldownRemaining(current.lastAppliedAt, now, config)
    return if (cooldownRemaining <= Duration.ZERO) {
        current.copy(appliedMode = targetMode, lastAppliedAt = now) to
            ChannelLivenessUpdate(
                appliedMode = targetMode,
                shouldRestart = config.restartOnModeSwitch,
                nextCheckDelay = nextCheckDelayAfterSwitch,
            )
    } else {
        current to
            ChannelLivenessUpdate(
                appliedMode = current.appliedMode,
                shouldRestart = false,
                nextCheckDelay = cooldownRemaining,
            )
    }
}

private fun cooldownRemaining(
    lastAppliedAt: Instant?,
    now: Instant,
    config: AdaptiveHeartbeatConfig,
): Duration {
    if (lastAppliedAt == null) return Duration.ZERO
    val elapsed = (now - lastAppliedAt).coerceAtLeast(Duration.ZERO)
    return (config.minModeSwitchCooldown - elapsed).coerceAtLeast(Duration.ZERO)
}

private fun idleNoOp(): ChannelLivenessUpdate =
    ChannelLivenessUpdate(
        appliedMode = RoomLivenessMode.Idle,
        shouldRestart = false,
        nextCheckDelay = null,
    )
