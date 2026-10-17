package io.github.ptitjes.lava.core

import app.cash.sqldelight.db.SqlDriver
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import us.tractat.kuilt.ext.tree.DurableStore
import us.tractat.kuilt.ext.tree.ReplicatedTree
import us.tractat.kuilt.ext.tree.StoreKey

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
        openRoots.clear()
        store.close()
    }

    private fun generateRootId(name: String): String {
        val clean = name.lowercase().replace(Regex("[^a-z0-9]"), "-").trim('-')
        val suffix = (1..6).map { ('a'..'z').random() }.joinToString("")
        return if (clean.isNotBlank()) "$clean-$suffix" else "root-$suffix"
    }
}
