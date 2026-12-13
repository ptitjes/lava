package io.github.ptitjes.lava.core.foundation.di

import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import us.tractat.kuilt.crdt.ReplicaId

@ContributesTo(CoreScope::class)
@BindingContainer
public object CoreGraphModule {
    @SingleIn(CoreScope::class)
    @Provides
    public fun provideReplicaId(peerId: String): ReplicaId = ReplicaId(peerId)
}
