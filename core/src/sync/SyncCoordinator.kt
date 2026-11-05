package io.github.ptitjes.lava.core.sync

/**
 * Top-level coordinator for reactive replication and sync room weaving across the service DAG.
 *
 * Observes [IdentityStore], [DeviceRegistryStore], [ContactStore], [TreeStore], [AccessPolicyStore],
 * and active [DocumentStore] leases to weave personal and shared root rooms, binding entity-scoped
 * replication services to MuxSeam channels.
 */
public interface SyncCoordinator : AutoCloseable {
    public fun start() {}
    public val activeUserReplicationServices: Map<String, UserCatalogReplicationService> get() = emptyMap()
    public val activeTreeReplicationServices: Map<String, TreeReplicationService> get() = emptyMap()
    public val activeAccessPolicyReplicationServices: Map<String, AccessPolicyReplicationService> get() = emptyMap()
    public val activeDocumentReplicationServices: Map<String, DocumentReplicationService> get() = emptyMap()

    public suspend fun triggerAntiEntropyResync(rootId: String) {}

    override fun close() {}
}
