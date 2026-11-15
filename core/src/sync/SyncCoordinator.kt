package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.tree.LavaNodeKind
import io.github.ptitjes.lava.core.tree.LavaNodeMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import us.tractat.kuilt.session.Room

/**
 * Top-level coordinator for reactive replication and sync room weaving across the service DAG.
 *
 * Observes [IdentityStore], [DeviceRegistryStore], [ContactStore], [TreeStore],
 * [AccessPolicyStore], and active [DocumentStore] leases to weave personal and shared root rooms,
 * binding entity-scoped replication services to MuxSeam channels.
 */
public interface SyncCoordinator : AutoCloseable {
    public fun start() {}

    public val activeUserReplicationServices: Map<String, UserCatalogReplicationService>
        get() = emptyMap()

    public val activeTreeReplicationServices: Map<String, TreeReplicationService>
        get() = emptyMap()

    public val activeAccessPolicyReplicationServices: Map<String, AccessPolicyReplicationService>
        get() = emptyMap()

    public val activeDocumentReplicationServices: Map<String, DocumentReplicationService>
        get() = emptyMap()

    public val syncState: StateFlow<NetworkSyncState>
        get() = MutableStateFlow(NetworkSyncState())

    public suspend fun triggerAntiEntropyResync(rootId: RootId) {}

    public suspend fun hostSharedRoot(
        rootId: RootId,
        wsEndpoint: String = "ws://localhost:8080",
    ): String

    public suspend fun joinSharedRoot(invite: LavaRendezvous.ParsedRootInviteUri): RootItemState

    public suspend fun rotateSharedRootEpoch(rootId: RootId, roomKey: String)

    public fun disconnectSharedRootRoom(rootId: RootId)

    public suspend fun connectDocumentReplication(
        room: Room,
        docId: DocId,
        rootId: RootId = RootId(""),
    ): DocumentReplicator<*>

    public fun connectTreeReplication(
        room: Room,
        rootId: RootId,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>

    public fun connectPresenceChannel(room: Room, docId: DocId): PresenceChannel?

    public fun getPresenceChannel(docId: DocId): PresenceChannel? = null

    public fun disconnectPresenceChannel(docId: DocId)

    override fun close() {}
}
