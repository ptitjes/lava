# 02: Reference-Counted Document Session Manager and Tiered State Coalescing

**What to build:** A centralized document session lifecycle manager that coordinates active document instances across multiple tabs or windows, accompanied by a tiered state ingestion pipeline that conflates high-frequency presence updates to display refresh rates and debounces secondary disk projections.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold

**Status:** ready-for-agent

- [ ] Multiple tabs or detached windows viewing the same document share a single underlying Document Session without redundant network subscriptions or duplicate CRDT instances.
- [ ] Closing the last tab viewing a document initiates a 30-second graceful eviction timer before releasing the session, avoiding reload churn during rapid tab switching.
- [ ] Volatile collaborator presence updates are conflated into a 16ms frame-paced flow aligned with 60fps display refresh cycles.
- [ ] Secondary SQLite projection queries are debounced to eliminate disk write-lock contention during rapid user input and background replication.
