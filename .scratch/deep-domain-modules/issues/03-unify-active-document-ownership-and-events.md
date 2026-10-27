# 03: Unify Active Document Ownership and Reactive documentEvents in DocumentSession and DocumentRepository

**What to build:** Make **Document Session** (managed by `DocumentSessionManager` and `DocumentRepository`) the sole in-memory owner of active document CRDT sequences over the **Durable Store** and `TreeRepository`, eliminating duplicate open-document maps and dual mutation code paths. Encapsulate **Undo Group** flushing, atomic **Durable Store** persistence, `DocumentState` updates, and reactive `DocumentChangeEvent` publication inside **Document Session** and `DocumentRepository` mutations so every local edit, undo/redo, programmatic mutation, or remote CRDT merge is handled in a single locality.

```kotlin
// Reactive event contract from ADR 0018 / spec design:
public sealed interface DocumentChangeEvent {
    public val docId: String
    public val rootId: String?
    public data class ContentChanged(
        override val docId: String,
        override val rootId: String?,
        val title: String,
        val markdownText: String,
        val causalWatermark: Int,
        val isLocal: Boolean,
    ) : DocumentChangeEvent
    public data class TitleChanged(
        override val docId: String,
        override val rootId: String?,
        val newTitle: String,
        val markdownText: String,
    ) : DocumentChangeEvent
}
```

**Blocked by:** 02: Isolate RootAccessPolicy and Root Content Key Management in AccessRepository

**Status:** ready-for-agent

- [ ] `DocumentSessionManager` and `DocumentRepository` own all in-memory document CRDT instances (`doc:<docId>:state` in the **Durable Store**), removing `openDocuments` and `docRootIds` caching from `LavaEngine` and eliminating dual `if (existingSession != null)` vs engine fallback paths.
- [ ] `DocumentRepository` exposes `activeSessions: StateFlow<Map<String, DocumentSession>>` and `documentEvents: Flow<DocumentChangeEvent>`.
- [ ] Interactive mutations on `DocumentSession` (`insertText`, `deleteText`, `replaceRange`, `undo`, `redo`) and programmatic mutations via `DocumentRepository.applyChange(docId, mutation)` internally coalesce/flush the active **Undo Group**, persist the snapshot to the **Durable Store**, update `DocumentState`, and emit `DocumentChangeEvent.ContentChanged(isLocal = true)` on `documentEvents`.
- [ ] `DocumentRepository.readDocumentText(docId)`, `encodeDocumentState(docId)`, `mergeRemoteDocumentState(docId, rootId, remoteBytes)`, and `compactDocument(docId, maxOpsThreshold)` operate through the active `DocumentSession` if open or load/persist directly against the **Durable Store** if closed, emitting `DocumentChangeEvent.ContentChanged(isLocal = false)` when remote operations change document content.
- [ ] `DocumentRepository` observes `TreeRepository.treeEvents` so that renaming a **DocRef** updates the title of any active `DocumentSession` and emits `DocumentChangeEvent.TitleChanged` for both open and closed documents.
- [ ] Releasing the last reference via `DocumentRepository.releaseSession(docId)` flushes any pending **Undo Group** to the **Durable Store** and removes the session from `activeSessions`.
- [ ] Multiplatform tests verify single-locality session editing, undo/redo persistence, unopened document mutations/merges, and reactive `documentEvents` emission with `./kotlin test` passing.
