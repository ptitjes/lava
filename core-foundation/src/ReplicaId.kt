package io.github.ptitjes.lava.core.foundation

import us.tractat.kuilt.crdt.ReplicaId

public fun String.toReplicaId(): ReplicaId = ReplicaId(this)
