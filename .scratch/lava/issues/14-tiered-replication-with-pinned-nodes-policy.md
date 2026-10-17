# 14: Tiered Replication with Pinned Nodes Policy

**What to build:** Mobile and bandwidth-constrained devices sync full document content only for explicitly opened documents or designated Pinned Nodes (such as favorite folders or roots for travel), while unopened documents synchronize only lightweight metadata, saving mobile data and battery life.

**Blocked by:** 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**Status:** ready-for-agent

- [ ] Kuilt Room multiplexes tree metadata, document content, and presence over a single peer connection.
- [ ] By default, tree metadata syncs eagerly, but document content channels (`lava:doc:<docId>:content`) are opened on-demand only when a user opens the document.
- [ ] Users can mark Folders or Roots as "Pinned Nodes", causing all enclosed documents to sync eagerly in the background for guaranteed offline availability.
- [ ] Unpinning a folder returns its documents to lazy on-demand replication.
- [ ] Multi-device simulation tests verify that unopened unpinned documents consume zero content bandwidth, while pinned documents are fully replicated offline.
