package io.github.ptitjes.lava.core.sync

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Configuration for [KeyedQuilter]. */
internal data class KeyedQuilterConfig(
    public val channelTag: Byte = 0x00.toByte(),
    public val antiEntropyInterval: Duration = 500.milliseconds,
    public val maxAntiEntropyInterval: Duration = 30.seconds,
    public val syncRequestTimeout: Duration = 10.seconds,
    public val ackBatchInterval: Duration = 50.milliseconds,
    public val deliveredGossipInterval: Duration = 250.milliseconds,
    public val resendRetryInterval: Duration = 100.milliseconds,
    public val maxPendingDeltaEntries: Int = 256,
    public val maxPendingDeltaBytes: Long = 4L * 1024L * 1024L,
    public val maxPendingDeltaEntryBytes: Int = 256 * 1024,
    public val maxPendingInboundEntries: Int = 256,
    public val maxConcurrentOutboundSyncs: Int = 4,
    public val maxConcurrentInboundSyncs: Int = 4,
    public val maxNoopSlicesBeforeFullSync: Int = 2,
)
