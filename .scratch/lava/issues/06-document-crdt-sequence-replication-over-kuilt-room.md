# 06: Document CRDT Sequence Replication over Kuilt Room

**What to build:** Collaborators can co-author document prose in real time across devices, typing simultaneously without characters interleaving or duplicating, with full persistence in durable storage.

**Blocked by:** 04: P2P Tree Channel Replication over Kuilt Room

**Status:** resolved

- [x] Document content is managed as a sequence CRDT using Kuilt's `Fugue<Char>` and replicated over dedicated document channels (`"lava:doc:<docId>:content"`).
- [x] Document states and causal operation histories are persisted durably in `DurableStore`.
- [x] Concurrent typing by multiple peers converges to identical text sequences across all peers without character interleaving anomalies.
- [x] Offline edits authored during network partitions merge automatically and cleanly upon peer reconnection.
- [x] Multi-peer tests verify character-level convergence under randomized concurrent typing traces.

## Resolution

### Summary of Changes
- Implemented `DocumentSequence` wrapping Kuilt's `Fugue<Char>` CRDT for character-level sequence management with deterministic merge via `piece()`.
- Implemented `DocumentReplicator` for replicating document content over Kuilt `Room` instances using the `"lava:doc:<docId>:content"` channel namespace.
- Added `openDocument()`, `connectDocumentChannel()`, and `disconnectDocumentChannel()` APIs to `LavaEngine` for document lifecycle management.
- Document state is persisted in `DurableStore` under `docs/<docId>/content.txt` and `docs/<docId>/content.crdt` keys.

### Key Files Touched
- `core/src/DocumentSequence.kt`: Fugue<Char> wrapper with merge, text extraction, and DurableStore persistence
- `core/src/DocumentReplicator.kt`: Room-based document content replication following TreeReplicator pattern
- `core/src/LavaEngine.kt`: Added document management APIs (openDocument, connectDocumentChannel, disconnectDocumentChannel)
- `core/test/DocumentSequenceTest.kt`: Multi-peer convergence, persistence, partition/reconnection, and replicator tests

### Verification Evidence
- Command: `./kotlin test`
- Result: All 41 JVM test suites passed without regressions (32 core tests including 8 new DocumentSequenceTest tests, 5 kuilt-ext-tree tests, 3 server tests, 1 shared test).
- Note: WASM tests failed due to missing Playwright/Chromium browser (environmental issue, not code-related).
