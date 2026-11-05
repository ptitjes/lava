# 04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession

**What to build:** Make `DocumentStore` a self-contained `DurableStore`-only `Domain Store` that persists document type metadata and manages reference-counted `Document` leases (with a 30-second eviction grace period) shared between UI sessions and background replication, extract a zero-dependency `PresenceService` for collaborator awareness, and turn `Document Session` into a UI editing handle combining a `DocumentStore` lease with `PresenceService` `CaretAnchor` resolution and unlinked-mention conversion.

**Blocked by:** 03: Extract TreeStore, TreeViewStateStore, and Read-Only SearchQueryService

**Status:** ready-for-agent

- [ ] `DocumentStore` depends only on `DurableStore` (no `TreeStore` or network reference), persists `docTypeId` in per-document metadata alongside CRDT state, manages reference-counted leases (`acquireLease` / close with 30-second eviction timer) over canonical in-memory `Document` instances, and automatically persists to `DurableStore` and emits `DocumentChangeEvent`s on both local `edit` and remote `piece` mutations.
- [ ] `PresenceService` manages per-document ephemeral `PeerPresence` state (`CaretAnchor` + fallback character offset) and exposes `Frame-Paced Presence Flow`s with zero dependency on `DocumentStore` or `TreeStore`.
- [ ] `Document Session` wraps a leased `Document` from `DocumentStore` and `PresenceService`, resolving remote collaborator `CaretAnchor`s against the leased document's `Rope` and providing text mutation helpers including unlinked-mention conversion.
- [ ] The Document Editor, Editor Grid, and Workbench presenters and their tests use `DocumentStore`, `Document Session`, `PresenceService`, and `TreeStore` (for tab titles and renames) with zero mutable `syncRepository` back-references.
