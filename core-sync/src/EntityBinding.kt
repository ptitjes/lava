package io.github.ptitjes.lava.core.sync

public typealias EntitySyncSummary = io.github.ptitjes.lava.core.foundation.sync.EntitySyncSummary

public typealias MergeOutcome = io.github.ptitjes.lava.core.foundation.sync.MergeOutcome

public typealias KeyedDelta<K> = io.github.ptitjes.lava.core.foundation.sync.KeyedDelta<K>

public typealias EntityBinding = io.github.ptitjes.lava.core.foundation.sync.EntityBinding

public typealias KeyedEntityProvider<K> =
    io.github.ptitjes.lava.core.foundation.sync.KeyedEntityProvider<K>

internal typealias TypedEntityBinding<S> =
    io.github.ptitjes.lava.core.foundation.sync.TypedEntityBinding<S>

public val DefaultKeyedQuiltCbor: kotlinx.serialization.cbor.Cbor =
    io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
