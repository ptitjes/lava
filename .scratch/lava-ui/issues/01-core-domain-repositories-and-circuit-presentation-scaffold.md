# 01: Core Domain Repositories and Circuit Presentation Scaffold

**What to build:** A foundational unidirectional presentation layer that isolates user interface components from low-level CRDT stores, cryptographic signing, and disk I/O. Circuit presenters bind to clean Domain Repositories exposing reactive state flows while dispatching user intents asynchronously off the main UI thread.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Domain Repositories provide read-optimized reactive flows and non-blocking mutation operations for documents, tree hierarchies, identity, search, access control, and network synchronization.
- [ ] Presenters communicate with repositories without directly referencing low-level CRDT replication actors or raw storage instances.
- [ ] User actions and input intents dispatch asynchronously on background coroutine dispatchers, keeping the main UI thread responsive.
- [ ] Circuit screen routing contracts and immutable UI state models provide deterministic state emissions verified via coroutine flow testing.
