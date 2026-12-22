# 0036: Default Personal Root and Opaque Identifiers

- **Status:** Accepted
- **Date:** 2026-12-22

## Context

Previously, `TreeStore.createRoot(name)` generated a `RootId` from the sanitized root name plus a 4-digit random suffix (`Random.nextInt(1000, 9999)`). When two devices independently initialized their initial vault before pairing, they received different `RootId` keys in the `LWWMap` personal root catalog (`roots/catalog.crdt`), causing roots to accumulate instead of merging on pairing.

In addition, `WorkbenchPresenter` and `TreeNavigatorPresenter` still contained `"doc-${Random.nextInt(1000, 9999)}"` fallbacks instead of `DocId.random()`.

## Decision

1. **Fixed Shared Constant for the Base Personal Root:**
   - Define `RootId.DEFAULT_PERSONAL = RootId("personal")` in `core-foundation`.
   - Use `RootId.DEFAULT_PERSONAL` (with default display name `"Personal"`) for initial workspace bootstrapping and fallbacks so that paired devices share the same key in `roots/catalog.crdt` and merge cleanly.

2. **Non-Sharable Base Personal Root (Core + UI):**
   - Because `RootId.DEFAULT_PERSONAL` is a global constant, two different users sharing their personal roots would collide on `RootId`.
   - Enforce that `RootId.DEFAULT_PERSONAL` cannot be shared in both `TreeStore.setRootShared` and `LavaSyncCoordinator.hostSharedRoot` (throwing `IllegalArgumentException`), and hide/disable sharing controls for it in the UI.

3. **Deferred Creation:**
   - Defer creation of the base personal root until after onboarding/pairing so a device joining an existing persona adopts the host's personal root directly.

4. **Opaque Random Identifiers:**
   - Remove `TreeStore.generateRootId(name)` and generate non-default `RootId`s with `RootId.random()` (64-bit random hex, decoupled from root name/renames).
   - Replace `"doc-${Random.nextInt(1000, 9999)}"` fallbacks in `WorkbenchPresenter` and `TreeNavigatorPresenter` with `DocId.random()`.

## Consequences

- Pairing two devices that both created a default personal root merges them into a single `"personal"` root entry and merges their CRDT trees cleanly.
- Existing vaults that used `"MainWorkspace"` as their initial root ID are not migrated automatically and will appear as a separate root unless migrated explicitly.
