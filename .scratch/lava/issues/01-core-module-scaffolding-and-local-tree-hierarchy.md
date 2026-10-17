# 01: Core Module Scaffolding and Local Tree Hierarchy

**What to build:** Users can initialize a local-first workspace and organize their knowledge base into isolated Root hierarchies containing nested Folders. Tree state persists durably across application restarts so work is never lost.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Project build configuration is updated with Kuilt, cryptography, and persistence dependencies without breaking existing modules.
- [ ] `kuilt-ext-tree` is scaffolded and provides hierarchical tree manipulation wrapping `MovableTree` backed by `DurableStore`.
- [ ] `LavaEngine` facade provides APIs to create and open independent Roots.
- [ ] Users can create nested Folders within a Root and list their direct children in deterministic order.
- [ ] Restarting the engine restores all created Roots and Folder hierarchies from durable storage with zero data loss.
