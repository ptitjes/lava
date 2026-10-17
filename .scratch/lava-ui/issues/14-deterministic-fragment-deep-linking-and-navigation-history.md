# 14: Deterministic 3-Tier Fragment Deep-Linking and Coalesced Navigation History

**What to build:** Deterministic 3-tier sub-document deep-link resolution across Linked Data entity IRIs, heading slugs, and CRDT sequence anchors with animated focus highlight pulses, paired with a coalesced bidirectional navigation history stack and dynamic breadcrumb trails.

**Blocked by:** 04: Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off, 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation, 13: Circuit-Driven Omnibar with Utility-Calibrated Composite Search

**Status:** ready-for-agent

- [ ] Sub-document deep links (`<docid>#<fragment>`) resolve in strict priority order: Linked Data entity IRIs, heading slugs with duplicate disambiguation, and CRDT sequence anchors.
- [ ] Navigating to a deep link smoothly centers the target block in the viewport with a non-intrusive accent highlight pulse.
- [ ] Quick-copy actions provide permanent Canonical URLs (`lava:doc:<docId>#<fragment>`) and human-readable Path Aliases.
- [ ] Back and Forward navigation (`Cmd+[` / `Cmd+]`) traverses history while coalescing minor scroll movements into single logical navigation steps.
- [ ] Window header displays interactive breadcrumb trails with lateral dropdowns for sibling tree nodes and live heading tracking.
