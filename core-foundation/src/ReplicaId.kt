package io.github.ptitjes.lava.core.foundation

import us.tractat.kuilt.crdt.ReplicaId

internal fun String.toReplicaId(): ReplicaId = ReplicaId(this)
