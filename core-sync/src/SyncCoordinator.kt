package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.tree.RootItemState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * Top-level coordinator for reactive replication and sync room weaving across the service DAG.
 *
 * Observes [IdentityStore], [DeviceRegistryStore], [ContactStore], [TreeStore],
 * [AccessPolicyStore], and active [DocumentStore] leases to weave personal and shared root rooms,
 * binding entity-scoped replication services to MuxSeam channels.
 */
public interface SyncCoordinator : AutoCloseable {
    public fun start() {}

    public val syncState: StateFlow<NetworkSyncState>
        get() = MutableStateFlow(NetworkSyncState())

    public val commitAttributions: StateFlow<Map<DocId, List<CommitAttribution>>>
        get() = MutableStateFlow(emptyMap())

    public fun observeLatestCommitAttribution(docId: DocId): Flow<CommitAttribution?> =
        commitAttributions.map {
            it[docId]?.lastOrNull()
        }

    public suspend fun triggerAntiEntropyResync(rootId: RootId) {}

    public suspend fun hostSharedRoot(
        rootId: RootId,
        wsEndpoint: String = "ws://localhost:8080",
    ): String

    public suspend fun joinSharedRoot(invite: LavaRendezvous.ParsedRootInviteUri): RootItemState

    public suspend fun rotateSharedRootEpoch(rootId: RootId, roomKey: String)

    public fun disconnectSharedRootRoom(rootId: RootId)

    override fun close() {}
}
