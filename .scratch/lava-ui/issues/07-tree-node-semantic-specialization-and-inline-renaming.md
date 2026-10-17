# 07: Tree Node Semantic Specialization, Broken Alias Handling, and Inline Renaming

**What to build:** Distinct semantic visual treatments for Folders, canonical DocRefs, and non-canonical DocAliases, graceful handling and repair of broken alias targets, offline Pinned Node badges, Shared Root access role indicators, and inline keyboard renaming.

**Blocked by:** 05: Virtualized Multi-Root Tree Navigator and Expansion State

**Status:** ready-for-agent

- [ ] Tree rows render distinct visual glyphs for Folders, canonical DocRefs, and DocAliases with target path tooltips.
- [ ] DocAliases whose target document has been deleted display an amber warning badge, strikethrough styling, and repair actions ("Relink" / "Remove Alias") without crashing.
- [ ] Explicitly pinned Roots and Folders display solid pin glyphs, while descendant documents show inherited pin indicators to confirm offline availability.
- [ ] Shared Roots display multi-user role badges (Owner, Editor, Viewer) reflecting active permissions.
- [ ] Pressing F2 triggers extension-aware inline renaming, auto-selecting the base name and persisting changes upon confirmation.
