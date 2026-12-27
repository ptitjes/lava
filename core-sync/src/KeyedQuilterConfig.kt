package io.github.ptitjes.lava.core.sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Configuration for [KeyedQuilter]. */
internal data class KeyedQuilterConfig(
    public val channelTag: Byte = 0x00.toByte(),
    public val antiEntropyInterval: Duration = 500.milliseconds,
    public val ackBatchInterval: Duration = 50.milliseconds,
    public val deliveredGossipInterval: Duration = 250.milliseconds,
    public val resendRetryInterval: Duration = 100.milliseconds,
    public val maxPendingDeltaEntries: Int = 256,
    public val maxPendingDeltaBytes: Long = 4L * 1024L * 1024L,
    public val maxPendingInboundEntries: Int = 256,
    public val maxConcurrentOutboundSyncs: Int = 4,
    public val maxConcurrentInboundSyncs: Int = 4,
)
