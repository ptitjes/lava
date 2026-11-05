# 05: Root Access Policy Sealed Dialog State & Reactive Invite URI Resolution

**What to build:** The Sharing Dialog (`RootAccessPolicyPresenter`) reuses `ContactsStateProducer`, memoizes collaborator policy rows, reactively updates the `Root Invite URI` across `Key Epoch` rotations, and replaces flat add-member and Key Epoch Rotation Dialog flags with a sealed dialog state hierarchy.

**Blocked by:** 01: Metro CircuitInject Factory Cleanup & Repository Contract Prefactor, 04: Shared ContactsStateProducer & Peer Keyring Dialog Decomposition

**Status:** ready-for-agent

- [ ] `RootAccessPolicyPresenter` consumes `ContactsStateProducer` and memoizes the enrichment of `Root Access Policy` member rows with `remember(policy, contacts, currentUserId)`.
- [ ] Duplicate role-granting and unused direct-revocation events are consolidated so collaborator addition and Key Epoch Rotation Dialog confirmation follow a single clear event contract.
- [ ] The 7 flat dialog and revocation properties on `RootAccessPolicyScreen.State` (`isAddMemberDialogOpen`, `addMemberUserIdInput`, `addMemberRole`, `selectedContactToAdd`, `revocationTarget`, `isRevoking`, `lastRatchetResult`) are replaced by a sealed dialog state (`AddMember` and `ConfirmRevoke`) and structured epoch rotation feedback.
- [ ] Shared Root hosting and `Root Invite URI` resolution are unified in a single reactive effect keyed on `rootId` and `policy.epoch`, ensuring the invite capability URI refreshes automatically whenever collaborator revocation advances the `Key Epoch`.
- [ ] Sharing Dialog UI and Circuit presenter tests verify contact selection, role assignment, Key Epoch rotation confirmation, and automatic `Root Invite URI` refresh.
