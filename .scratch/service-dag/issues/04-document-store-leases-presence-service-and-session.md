# 04: Self-Contained DocumentStore, Zero-Dependency PresenceService, and UI DocumentSession

**What to build:** Make `DocumentStore` a self-contained `DurableStore`-only `Domain Store` that persists document type metadata and manages reference-counted `Document` leases (with a 30-second eviction grace period) shared between UI sessions and background replication, extract a zero-dependency `PresenceService` for collaborator awareness, and turn `Document Session` into a UI editing handle combining a `DocumentStore` lease with `PresenceService` `CaretAnchor` resolution and unlinked-mention conversion.

**Blocked by:** 03: Extract TreeStore, TreeViewStateStore, and Read-Only SearchQueryService

**Status:** resolved

- [x] `DocumentStore` depends only on `DurableStore` (no `TreeStore` or network reference), persists `docTypeId` in per-document metadata alongside CRDT state, manages reference-counted leases (`acquireLease` / close with 30-second eviction timer) over canonical in-memory `Document` instances, and automatically persists to `DurableStore` and emits `DocumentChangeEvent`s on both local `edit` and remote `piece` mutations.
- [x] `PresenceService` manages per-document ephemeral `PeerPresence` state (`CaretAnchor` + fallback character offset) and exposes `Frame-Paced Presence Flow`s with zero dependency on `DocumentStore` or `TreeStore`.
- [x] `Document Session` wraps a leased `Document` from `DocumentStore` and `PresenceService`, resolving remote collaborator `CaretAnchor`s against the leased document's `Rope` and providing text mutation helpers including unlinked-mention conversion.
- [x] The Document Editor, Editor Grid, and Workbench presenters and their tests use `DocumentStore`, `Document Session`, `PresenceService`, and `TreeStore` (for tab titles and renames) with zero mutable `syncRepository` back-references.

## Resolution

### Summary of Changes
- Created `DocumentStore` / `LavaDocumentStore` managing reference-counted canonical `Document` leases, 30-second eviction timer, `docTypeId` metadata persistence in `docs/<docId>/meta.json`, and automatic reactive `DocumentChangeEvent` emission on local edits and remote pieces.
- Created `PresenceService` / `LavaPresenceService` managing ephemeral collaborator presence (`CaretAnchor` + character offsets) and exposing 16ms frame-paced presence streams with zero dependency on storage or trees.
- Refactored `DocumentSession` to wrap `DocumentStore` leases and `PresenceService`, resolving collaborator `CaretAnchor`s drift-free against the active `Rope`, and added unlinked-mention conversion helpers.
- Updated `DocumentSessionManager`, `TestLavaWorkspace`, and UI presenters (`DocumentEditorPresenter`, `EditorGridPresenter`, `WorkbenchPresenter`) to decouple from mutable `syncRepository` references.

### Key Files Touched
- `core/src/document/DocumentStore.kt`: Self-contained domain store for document leases, metadata, and persistence.
- `core/src/presence/PresenceService.kt`: Zero-dependency service for collaborator awareness and frame-paced presence flows.
- `core/src/session/DocumentSession.kt`: UI editing handle combining document leases, anchor resolution, and mention conversion.
- `core/src/session/DocumentSessionManager.kt`: Session lifecycle manager acquiring leases from `DocumentStore` and wiring `PresenceService`.
- `core/src/TestLavaWorkspace.kt`: Test workspace wiring for `DocumentStore` and `PresenceService`.
- `core/test/document/DocumentStoreTest.kt`: Unit tests for lease lifecycle, ref counting, eviction timers, and persistence.
- `core/test/presence/PresenceServiceTest.kt`: Unit tests for ephemeral presence and frame-paced flow throttling.
- `core/test/session/DocumentSessionIntegrationTest.kt`: Integration tests for lease wrapping, anchor resolution, and mention conversion.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='.*(DocumentStoreTest|PresenceServiceTest|DocumentSessionIntegrationTest).*' ./kotlin test -m core -p jvm` -> All 10 unit tests passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='.*(DocumentEditorCircuitTest|EditorGridCircuitTest|WorkbenchCircuitTest).*' ./kotlin test -m shared -p jvm` -> All 19 Circuit presenter tests passed.
- Command: `./kotlin build -p jvm` -> JVM build passed cleanly without errors.
