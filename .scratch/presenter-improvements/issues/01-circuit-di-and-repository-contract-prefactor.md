# 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor

**What to build:** All Circuit screens and presenters resolve exclusively through Metro `@CircuitInject` multi-bindings in `AppGraph` without redundant manual composite factories or duplicate manual factory classes, unused dependencies are removed from presenter constructors, and presenters interact solely with domain repository contracts without downcasting to concrete implementations.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `AppGraph` builds the `Circuit` instance solely from Metro-injected `Presenter.Factory` and `Ui.Factory` multi-bound sets without manually constructing composite presenter or UI factory wrappers.
- [x] Redundant manual `Presenter.Factory` and `Ui.Factory` classes on the Network Diagnostics screen/presenter are removed in favor of `@CircuitInject` generation.
- [x] Unused constructor dependencies (`AccessRepository` and `IdentityRepository`) and dead share-root dialog state are removed from the Tree Navigator presenter.
- [x] Domain repository interfaces expose the methods required by presenters (synchronous cached title lookup, `DocumentSession` acquisition, and `Root Content Key` provisioning for shared roots) so no presenter performs unsafe or safe downcasts (`as? Lava*`) to concrete repository classes.
- [x] Multiplatform dependency graph verification and all existing Circuit presenter test suites pass.

## Resolution

### Summary of Changes
- Ensured `AppGraph` builds `Circuit` solely from Metro-injected `Presenter.Factory` and `Ui.Factory` multibound sets.
- Verified Network Diagnostics relies on `@CircuitInject` generation for screen/presenter resolution without manual factory duplicates.
- Removed unused constructor dependencies and dead share-root dialog state (`sharingRootId`, `DismissShareRoot`) from `TreeNavigatorPresenter` and `TreeNavigatorScreen`.
- Eliminated concrete downcasts (`as? LavaTreeStore`) in `EditorGridPresenter` to operate exclusively via `TreeStore.peekDocumentTitle`.
- Removed leftover concrete store imports from `RootAccessPolicyPresenter`.

### Key Files Touched
- `app/shared/src/ui/screens/tree/TreeNavigatorScreen.kt`: Removed dead `DismissShareRoot` event and `sharingRootId` state property.
- `app/shared/src/ui/screens/tree/TreeNavigatorPresenter.kt`: Removed dead `sharingRootId` state and event handling.
- `app/shared/src/ui/screens/grid/EditorGridPresenter.kt`: Removed `LavaTreeStore` downcasting, interacting directly with `TreeStore`.
- `app/shared/src/ui/screens/access/RootAccessPolicyPresenter.kt`: Removed unused concrete store imports.
- `.scratch/presenter-improvements/issues/01-circuit-di-and-repository-contract-prefactor.md`: Documented resolution and marked criteria complete.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  Result: 93/93 tests passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm`
  Result: 529/529 tests passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MetroAppGraphHierarchyTest*' ./kotlin test -m shared -p jvm`
  Result: Circuit DI multibindings for all screens passed.
