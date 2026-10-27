# 01: Encapsulate LavaRoot Inside TreeRepository with Reactive treeEvents and In-Place Root Rename

**What to build:** Make `TreeRepository` the sole authoritative domain module for **Root** manifests, `MovableTree` CRDT hierarchies, and **Pinned Node** designations over the **Durable Store**. Encapsulate `LavaRoot` as an `internal` implementation detail whose **Root** rename mutates the manifest in place (preserving instance identity and active observers), expose reactive `treeEvents: Flow<TreeChangeEvent>` for all structural and pin mutations, and provide high-level tree and URL queries (`docIdsForRoot`, `getEagerDocIds`, `findDocTitle`, `resolveCanonicalUrl`, `resolvePathAlias`) plus replication/compaction hooks (`encodeTreeState`, `mergeRemoteTreeState`, `compactRoot`) so callers never access `LavaRoot` or raw `ReplicatedTree` directly.

```kotlin
// Reactive event contract from ADR 0018 / spec design:
public sealed interface TreeChangeEvent {
    public val rootId: String
    public data class RootOpened(override val rootId: String, val manifest: RootManifest, val nodes: List<LavaTreeNode>) : TreeChangeEvent
    public data class RootRenamed(override val rootId: String, val newName: String) : TreeChangeEvent
    public data class NodeMutated(
        override val rootId: String,
        val nodeId: String,
        val docId: String?,
        val title: String?,
        val causalWatermark: Int,
        val isLocal: Boolean,
    ) : TreeChangeEvent
    public data class DocRefCreated(override val rootId: String, val nodeId: String, val docId: String, val title: String) : TreeChangeEvent
    public data class PinChanged(override val rootId: String, val nodeId: String, val pinned: Boolean) : TreeChangeEvent
}
```

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `TreeRepository` loads and persists **Root** manifests (`root:<rootId>:manifest`), `MovableTree` CRDT snapshots (`root:<rootId>:tree`), and **Pinned Node** designations directly against the **Durable Store** without delegating to an external engine cache.
- [ ] `LavaRoot` is `internal` to the tree domain module, stripped of SQLite projection, replication channel lists, and access policy fields, and never appears on any public repository signature.
- [ ] `TreeRepository.renameRoot(rootId, newName)` mutates the **Root**'s manifest in place without replacing the in-memory `LavaRoot` instance, preserving active observers and emitting `TreeChangeEvent.RootRenamed`.
- [ ] Creating, renaming, moving, relinking, or deleting a **Tree Node** (`Folder`, **DocRef**, or **DocAlias**), as well as toggling a **Pinned Node**, atomically persists to the **Durable Store**, updates `TreeRepository.roots` / `observeTree(rootId)`, and emits the corresponding `TreeChangeEvent` on `TreeRepository.treeEvents`.
- [ ] `TreeRepository` exposes `docIdsForRoot`, `getEagerDocIds`, `findDocTitle`, `resolveCanonicalUrl`, and `resolvePathAlias` so callers resolve **DocId**s, **Canonical URL**s, and **Path Alias**es without inspecting raw `ReplicatedTree` state.
- [ ] `TreeRepository` exposes `encodeTreeState(rootId)`, `mergeRemoteTreeState(rootId, remoteBytes)` (emitting `TreeChangeEvent.NodeMutated(..., isLocal = false)` for merged nodes), and `compactRoot(rootId, maxOpsThreshold)` for replication and causal garbage collection.
- [ ] Multiplatform tests verify in-place **Root** rename identity preservation, reactive `treeEvents` emission across local and remote tree merges, **Pinned Node** eager document resolution, and URL/path resolution with `./kotlin test` passing.
