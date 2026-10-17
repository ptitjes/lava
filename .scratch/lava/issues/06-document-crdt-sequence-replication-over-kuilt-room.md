# 06: Document CRDT Sequence Replication over Kuilt Room

**What to build:** Collaborators can co-author document prose in real time across devices, typing simultaneously without characters interleaving or duplicating, with full persistence in durable storage.

**Blocked by:** 04: P2P Tree Channel Replication over Kuilt Room

**Status:** ready-for-agent

- [ ] Document content is managed as a sequence CRDT using Kuilt's `Fugue<Char>` and replicated over dedicated document channels (`"lava:doc:<docId>:content"`).
- [ ] Document states and causal operation histories are persisted durably in `DurableStore`.
- [ ] Concurrent typing by multiple peers converges to identical text sequences across all peers without character interleaving anomalies.
- [ ] Offline edits authored during network partitions merge automatically and cleanly upon peer reconnection.
- [ ] Multi-peer tests verify character-level convergence under randomized concurrent typing traces.
