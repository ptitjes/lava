# 07: Tree Node Semantic Specialization, Broken Alias Handling, and Inline Renaming

**What to build:** Distinct semantic visual treatments for Folders, canonical DocRefs, and non-canonical DocAliases, graceful handling and repair of broken alias targets, offline Pinned Node badges, Shared Root access role indicators, and inline keyboard renaming.

**Blocked by:** 05: Virtualized Multi-Root Tree Navigator and Expansion State

**Status:** resolved

- [x] Tree rows render distinct visual glyphs for Folders, canonical DocRefs, and DocAliases with target path tooltips.
- [x] DocAliases whose target document has been deleted display an amber warning badge, strikethrough styling, and repair actions ("Relink" / "Remove Alias") without crashing.
- [x] Explicitly pinned Roots and Folders display solid pin glyphs, while descendant documents show inherited pin indicators to confirm offline availability.
- [x] Shared Roots display multi-user role badges (Owner, Editor, Viewer) reflecting active permissions.
- [x] Pressing F2 triggers extension-aware inline renaming, auto-selecting the base name and persisting changes upon confirmation.

## Resolution

### Summary of Changes
- Implemented semantic visual differentiation in tree item rows for Folders, canonical DocRefs (Markdown vs Canvas), and DocAliases with target path resolution.
- Added broken alias detection and graceful handling with warning badge, strikethrough styling, and "Relink" and "Remove Alias" repair actions.
- Added solid pin glyphs for explicitly pinned roots and folders, with inherited pin indicators for descendant documents to confirm offline availability.
- Added multi-user role indicators on shared roots (Owner, Editor, Viewer).
- Implemented F2 extension-aware inline renaming with base name auto-selection and Enter/Escape persistence/cancel handling.

### Key Files Touched
- `core/src/circuit/TreeNavigatorContract.kt`: Added `isInheritedPin`, target path calculation, broken alias detection, renaming selection helper (`calculateBaseNameSelection`), and events/state/presenter support for inline renaming and alias repair.
- `core/src/repository/TreeRepository.kt`: Added `relinkAlias` and pin support on root manifests.
- `core/src/LavaRoot.kt`: Added atomic alias relinking and metadata update.
- `kuilt-ext/kuilt-ext-tree/src/ReplicatedTree.kt`: Added `updateKind` to support alias repair.
- `app/shared/src/ui/tree/TreeIcons.kt`: Added semantic icons for canvas docs, broken alias warning, solid/inherited pins, and shared user badges.
- `app/shared/src/ui/tree/TreeItemRowView.kt`: Integrated semantic icons, role badges, pin indicators, broken alias styling/repair buttons, and inline rename text editing.
- `app/shared/src/ui/tree/TreeNavigatorView.kt`: Added F2 shortcut listener and connected renaming & alias repair event sinks.
- `app/shared/test/TreeNavigatorUiTest.kt`: Added unit test coverage for all acceptance criteria.

### Verification Evidence
- `./kotlin test -p jvm -m shared`: 30/30 tests passed.
- `./kotlin test -p jvm -m core`: 214/214 tests passed.
- `./kotlin test -p jvm -m kuilt-ext-tree -m kuilt-ext-access -m kuilt-ext-identity -m kuilt-ext-rich-text`: all tests passed.
