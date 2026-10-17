# 26: Enable Multi-Peer Document Sync via RoomReplicator

**What to build:** Collaborative document authoring synchronizes character insertions and deletions in real time across peers using `RoomReplicator` over document Content Channels, applying remote delta operations directly to local sequences rather than discarding remote network frames.

**Blocked by:** 24: First-Class Fugue Wire Serialization and Deserialization

**Status:** ready-for-agent

- [ ] `DocumentReplicator` manages a `RoomReplicator` instance bound to the document's Content Channel (`lava:doc:<docId>:content`) within the Sync Room.
- [ ] Local text mutations produce incremental delta operations transmitted across the channel, and remote delta frames apply directly to the local `Fugue` sequence.
- [ ] Out-of-order network frames are causally buffered, missing sequence numbers trigger automated resends, and diverging states reconcile via Merkle anti-entropy.
- [ ] The incoming remote frame loop processes received operations instead of discarding them as placeholder frames.
- [ ] Multi-peer typing tests verify that two or more peers editing concurrently in the same document converge to identical text content and character ordering without lost updates.
