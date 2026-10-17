# 02: Cycle-Safe Tree Moves, LWW Renames and DocRef Leaves

**What to build:** Users can freely move folders and document references to new locations in the tree without risking circular folder loops, rename any node instantly without causing heavy move-log churn, and place documents as lightweight reference leaves.

**Blocked by:** 01: Core Module Scaffolding and Local Tree Hierarchy

**Status:** ready-for-agent

- [ ] Moving a parent folder into one of its own descendants is prevented or rejected deterministically, ensuring tree invariants remain unbroken.
- [ ] Node renames are recorded in a companion Last-Write-Wins (LWW) metadata registry rather than recreating tree nodes or flooding the structural move-log.
- [ ] Lightweight `DocRef` leaves can be created and attached under folders, pointing to target documents via stable identifiers without embedding full document histories into the tree CRDT.
- [ ] Folders and DocRefs maintain user-specified or fractional sort orders within their parent folders.
- [ ] End-to-end tests verify that reorganizing deep folder hierarchies and renaming nodes preserve structural integrity across restarts.
