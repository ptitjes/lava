package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.NetworkSyncState
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.repository.RootItemState
import io.github.ptitjes.lava.core.repository.toDocId
import io.github.ptitjes.lava.core.repository.toRootId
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

    public suspend fun triggerAntiEntropyResync(rootId: String) {
        triggerAntiEntropyResync(rootId.toRootId())
    }

    public suspend fun hostSharedRoot(
        rootId: RootId,
        wsEndpoint: String = "ws://localhost:8080",
    ): String

    public suspend fun hostSharedRoot(
        rootId: String,
        wsEndpoint: String = "ws://localhost:8080",
    ): String = hostSharedRoot(rootId.toRootId(), wsEndpoint)

    public suspend fun joinSharedRoot(invite: LavaRendezvous.ParsedRootInviteUri): RootItemState

    public suspend fun rotateSharedRootEpoch(rootId: RootId, roomKey: String)

    public suspend fun rotateSharedRootEpoch(rootId: String, roomKey: String) {
        rotateSharedRootEpoch(rootId.toRootId(), roomKey)
    }

    public fun disconnectSharedRootRoom(rootId: RootId)

    public fun disconnectSharedRootRoom(rootId: String) {
        disconnectSharedRootRoom(rootId.toRootId())
    }

    public suspend fun connectDocumentReplication(
        room: Room,
        docId: DocId,
        rootId: RootId = RootId(""),
    ): DocumentReplicator<*>

    public suspend fun connectDocumentReplication(
        room: Room,
        docId: String,
        rootId: String = "",
    ): DocumentReplicator<*> = connectDocumentReplication(room, docId.toDocId(), rootId.toRootId())

    public fun connectTreeReplication(
        room: Room,
        rootId: RootId,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata>

    public fun connectTreeReplication(
        room: Room,
        rootId: String,
    ): TreeReplicator<LavaNodeKind, LavaNodeMetadata> =
        connectTreeReplication(room, rootId.toRootId())

    public fun connectPresenceChannel(room: Room, docId: DocId): PresenceChannel?

    public fun connectPresenceChannel(room: Room, docId: String): PresenceChannel? =
        connectPresenceChannel(room, docId.toDocId())

    public fun getPresenceChannel(docId: DocId): PresenceChannel? = null

    public fun getPresenceChannel(docId: String): PresenceChannel? =
        getPresenceChannel(docId.toDocId())

    public fun disconnectPresenceChannel(docId: DocId)

    public fun disconnectPresenceChannel(docId: String) {
        disconnectPresenceChannel(docId.toDocId())
    }

    override fun close() {}
}
