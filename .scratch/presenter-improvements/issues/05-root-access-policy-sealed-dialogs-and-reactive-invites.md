# 05: Root Access Policy Sealed Dialog State & Reactive Invite URI Resolution

**What to build:** The Sharing Dialog (`RootAccessPolicyPresenter`) reuses `ContactsStateProducer`, memoizes collaborator policy rows, reactively updates the `Root Invite URI` across `Key Epoch` rotations, and replaces flat add-member and Key Epoch Rotation Dialog flags with a sealed dialog state hierarchy.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor, 04: Shared ContactsStateProducer & Peer Keyring Dialog Decomposition

**Status:** resolved

- [x] `RootAccessPolicyPresenter` consumes `ContactsStateProducer` and memoizes the enrichment of `Root Access Policy` member rows with `remember(policy, contacts, currentUserId)`.
- [x] Duplicate role-granting and unused direct-revocation events are consolidated so collaborator addition and Key Epoch Rotation Dialog confirmation follow a single clear event contract.
- [x] The 7 flat dialog and revocation properties on `RootAccessPolicyScreen.State` (`isAddMemberDialogOpen`, `addMemberUserIdInput`, `addMemberRole`, `selectedContactToAdd`, `revocationTarget`, `isRevoking`, `lastRatchetResult`) are replaced by a sealed dialog state (`AddMember` and `ConfirmRevoke`) and structured epoch rotation feedback.
- [x] Shared Root hosting and `Root Invite URI` resolution are unified in a single reactive effect keyed on `rootId` and `policy.epoch`, ensuring the invite capability URI refreshes automatically whenever collaborator revocation advances the `Key Epoch`.
- [x] Sharing Dialog UI and Circuit presenter tests verify contact selection, role assignment, Key Epoch rotation confirmation, and automatic `Root Invite URI` refresh.

## Resolution

### Summary of Changes
- Integrated `ContactsStateProducer` into `RootAccessPolicyPresenter` to eliminate duplicated identity and keyring contact mapping, memoizing member policy row enrichment with `remember(policy, contacts, currentUserId)`.
- Consolidated the event hierarchy by removing the unused `RevokeRole` direct revocation event while retaining cohesive, explicit events for role granting, contact selection, add member dialog actions, and revocation confirmation.
- Refactored `RootAccessPolicyScreen.State` to replace 7 flat dialog and revocation properties with the sealed `RootAccessPolicyScreen.Dialog` interface (`AddMember` and `ConfirmRevoke`) and structured `EpochRotationFeedback`, providing backward-compatible accessors.
- Unified shared root hosting and invite URI resolution into a single reactive `LaunchedEffect(screen.rootId, policy.epoch)` effect, guaranteeing that collaborator revocation advancing the security epoch automatically refreshes the root invite capability URI.
- Updated `RootAccessPolicyUi.kt` to pattern-match on `state.dialog`.
- Updated and expanded `RootAccessPolicyCircuitTest.kt` to verify contact selection from keyring, role assignments, sealed dialog transitions, epoch rotation feedback, and automatic invite URI refresh upon collaborator revocation.

### Key Files Touched
- `app/shared/src/ui/screens/access/RootAccessPolicyScreen.kt`: Defined sealed `Dialog` hierarchy (`AddMember`, `ConfirmRevoke`), `EpochRotationFeedback`, cleaned events, and refactored state.
- `app/shared/src/ui/screens/access/RootAccessPolicyPresenter.kt`: Integrated `ContactsStateProducer`, memoized member rows, reactive invite URI effect keyed on epoch, and sealed dialog management.
- `app/shared/src/ui/screens/access/RootAccessPolicyUi.kt`: Updated UI composition to handle the sealed dialog hierarchy.
- `app/shared/test/ui/screens/access/RootAccessPolicyCircuitTest.kt`: Added end-to-end tests covering sealed dialogs, keyring contact selection, role updates, key epoch rotation, and invite URI updates.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*RootAccessPolicyCircuitTest*' ./kotlin test -m shared -p jvm`
  - Result: 2/2 test suites (Presenter state emissions and intents, Stateless UI event sink) passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MetroAppGraphHierarchyTest*' ./kotlin test -m shared -p jvm`
  - Result: 3/3 test suites passed (verified presenter factory and Circuit multi-binding across all 9 screens).
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  - Result: All 99 tests passed across the shared module.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m core -p jvm`
  - Result: All 263 tests passed across the core module.
