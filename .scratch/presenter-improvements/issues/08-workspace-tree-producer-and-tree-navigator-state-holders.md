# 08: Shared WorkspaceTreeStateProducer & Tree Navigator State Holders

**What to build:** A shared `WorkspaceTreeStateProducer` centralizes reactive `Root` and `Tree Node` hierarchy observation across screens, while `TreeNavigatorPresenter` replaces its 16 flat retained variables and 580-line `present()` method with structured sub-states (`RenamingState`, `TreeDragState`, `JoinRootDialogState`), retained interaction state holders, and extracted domain operations for drag-and-drop and joining a Shared Root.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**Status:** ready-for-agent

- [ ] `WorkspaceTreeStateProducer` encapsulates reactive observation of `Root` manifests and per-root `TreeNodeItemState` hierarchies (including synchronous/live document title lookup) for reuse across the Tree Navigator and Editor Grid.
- [ ] `TreeNavigatorScreen.State` groups inline rename fields into `RenamingState?`, drag-and-drop fields into `TreeDragState?`, and Join Shared Root modal fields into `JoinRootDialogState?`, and derives `pinnedDocIds` via `remember(treeNodesByRoot)` rather than a secondary `LaunchedEffect` state copy.
- [ ] Tree selection, multi-select, keyboard arrow navigation (`NavigateUp/Down/Left/Right`), and inline node renaming are encapsulated in a retained state holder class, and Join Shared Root dialog form state is encapsulated in its own retained state holder.
- [ ] Complex multi-branch tree drop execution (resolving target parent folders and dispatching intra-root moves, cross-root moves, `DocAlias` creation, and cross-root aliases) and `Root Invite URI` joining are extracted out of the presenter's inline `eventSink`.
- [ ] Tree Navigator UI and Circuit presenter tests verify tree hierarchy rendering, keyboard navigation, smart stem-selection rename, intra- and cross-root drag-and-drop (`Drop Zone` Above/Into/Below), and joining a Shared Root via `Root Invite URI`.
