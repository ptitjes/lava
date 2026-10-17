package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.StoreKey
import us.tractat.kuilt.session.Room

@Serializable
public data class RootManifest(
    public val rootId: String,
    public val name: String,
    public val createdAt: Long = 0L,
)

public class LavaEngine(
    public val store: DurableStore,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    public val projectionDriver: SqlDriver? = null,
) : AutoCloseable {
    private val openRoots = mutableMapOf<String, LavaRoot>()
    private val json = Json { ignoreUnknownKeys = true }

    // Active tree replicators keyed by rootId
    private val replicators = mutableMapOf<String, TreeReplicator<LavaNodeKind, LavaNodeMetadata>>()

    private val engineScope = CoroutineScope(SupervisorJob())

    /**
     * Establish a peer connection via a [Room] and start replicating the specified Root's
     * tree hierarchy over the dedicated channel `"lava:root:<rootId>:tree"`.
     *
     * The [Room] must already be connected and admitted.  The replicator broadcasts
     * the full local state immediately so that late joiners converge.
     *
     * @param room the admitted Room instance for peer communication
     * @param rootId the Root to replicate
     * @return the [TreeReplicator] for the specified root, or null if the root is not open
     */
    public fun connectTreeChannel(room: Room, rootId: String): TreeReplicator<LavaNodeKind, LavaNodeMetadata>? {
        val root = openRoots[rootId] ?: return null
        val replicator = TreeReplicator(
            replicatedTree = root.tree,
            room = room,
            rootId = rootId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
            scope = engineScope,
        )
        replicators[rootId] = replicator
        root.setReplicator(replicator)
        return replicator
    }

    /**
     * Disconnect the tree replication channel for the specified root.
     */
    public fun disconnectTreeChannel(rootId: String) {
        replicators.remove(rootId)?.close()
        openRoots[rootId]?.clearReplicator()
    }

    public suspend fun createRoot(name: String, rootId: String = generateRootId(name)): LavaRoot {
        val manifest = RootManifest(rootId = rootId, name = name)
        store.write(
            StoreKey("roots/$rootId/manifest.json"),
            json.encodeToString(RootManifest.serializer(), manifest).encodeToByteArray(),
        )

        val tree = ReplicatedTree(
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )
        tree.save(store, "roots/$rootId")

        val projection = projectionDriver?.let { driver ->
            TreeProjection(driver = driver, rootId = rootId, userId = userId)
        }

        val root = LavaRoot(rootId = rootId, name = name, tree = tree, store = store, projection = projection)
        openRoots[rootId] = root
        return root
    }

    public suspend fun openRoot(rootId: String): LavaRoot? {
        openRoots[rootId]?.let { return it }

        val manifestBytes = store.read(StoreKey("roots/$rootId/manifest.json")) ?: return null
        val manifest = json.decodeFromString(RootManifest.serializer(), manifestBytes.decodeToString())

        val tree = ReplicatedTree.load(
            store = store,
            keyPrefix = "roots/$rootId",
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        ) ?: ReplicatedTree(
            replicaId = peerId,
            kindSerializer = LavaNodeKind.serializer(),
            metadataSerializer = LavaNodeMetadata.serializer(),
        )

        val projection = projectionDriver?.let { driver ->
            val proj = TreeProjection(driver = driver, rootId = rootId, userId = userId)
            // Rebuild projection from authoritative CRDT state on open
            proj.rebuildFromTree(tree)
            proj
        }

        val root = LavaRoot(rootId = rootId, name = manifest.name, tree = tree, store = store, projection = projection)
        openRoots[rootId] = root
        return root
    }

    public suspend fun listRoots(): List<RootManifest> {
        val keys = store.list("roots/")
        val manifests = mutableListOf<RootManifest>()
        for (key in keys) {
            if (key.path.endsWith("/manifest.json")) {
                val bytes = store.read(key) ?: continue
                try {
                    val manifest = json.decodeFromString(RootManifest.serializer(), bytes.decodeToString())
                    manifests.add(manifest)
                } catch (_: Exception) {}
            }
        }
        return manifests.sortedBy { it.name }
    }

    override fun close() {
        engineScope.cancel()
        replicators.values.forEach { it.close() }
        replicators.clear()
        openRoots.clear()
        store.close()
    }

    private fun generateRootId(name: String): String {
        val clean = name.lowercase().replace(Regex("[^a-z0-9]"), "-").trim('-')
        val suffix = (1..6).map { ('a'..'z').random() }.joinToString("")
        return if (clean.isNotBlank()) "$clean-$suffix" else "root-$suffix"
    }
}
