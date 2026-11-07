# 04: Shared ContactsStateProducer & Peer Keyring Dialog Decomposition

**What to build:** A shared, composable `ContactsStateProducer` provides reactive local identity and formatted `Contact Card` items from the Peer Keyring across screens, while the Peer Keyring presenter replaces flat modal boolean flags, dead pairing fields, and un-memoized contact filtering with a sealed dialog state and a retained import form state holder.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] A reusable `@Inject class ContactsStateProducer` composable producer observes the local User Master Identity and trusted Peer Keyring contacts, producing formatted fingerprints and `ContactCardItemState` lists without duplicating mapping logic across presenters.
- [x] The Peer Keyring presenter memoizes contact search filtering with `remember` so opening dialogs or editing import text does not recompute the filtered contact list on every recomposition.
- [x] Dead device-pairing fields (`isPairingActive`, `pairingPayload`) and redundant raw `contacts` lists are removed from the Peer Keyring screen state.
- [x] Flat dialog flags and form fields (`isShareDialogOpen`, `isImportDialogOpen`, `importInputText`, `importErrorMessage`) are replaced by a sealed dialog sub-state (`ShareCard` and `ImportCard`) backed by a retained import form state holder that encapsulates URI validation and submission.
- [x] Molecule/Circuit presenter tests verify `ContactsStateProducer` output, memoized search filtering, Share Contact Card dialog state, and Import Contact Card validation and error handling.

## Resolution

### Summary of Changes
- Implemented reusable `@Inject class ContactsStateProducer` in `ContactsStateProducer.kt`, observing local user master identity and trusted peer keyring contacts while producing formatted fingerprints and `ContactCardItemState` lists.
- Refactored `PeerKeyringScreen.kt` to replace flat modal boolean flags (`isShareDialogOpen`, `isImportDialogOpen`, `importInputText`, `importErrorMessage`), dead pairing fields (`isPairingActive`, `pairingPayload`), and redundant raw `contacts` lists with a sealed `PeerKeyringScreen.Dialog` hierarchy (`ShareCard` and `ImportCard`).
- Created retained `ImportContactFormState` encapsulating contact card URI validation, error messaging, reactive inputs, and asynchronous store submission.
- Updated `PeerKeyringPresenter.kt` to consume `ContactsStateProducer`, retain `ImportContactFormState`, and memoize contact search filtering with `remember(contactsState.contactItems, searchQuery)`.
- Updated `PeerKeyringUi.kt` to pattern-match on `state.dialog`.
- Updated and expanded `PeerKeyringCircuitTest.kt` verifying `ContactsStateProducer` output, `ShareCard` and `ImportCard` dialog state transitions, validation error handling, and memoized search filtering.

### Key Files Touched
- `app/shared/src/ui/screens/keyring/ContactsStateProducer.kt`: Composable state producer observing identity and trusted contacts.
- `app/shared/src/ui/screens/keyring/ImportContactFormState.kt`: Retained state holder managing URI validation and submission.
- `app/shared/src/ui/screens/keyring/PeerKeyringScreen.kt`: Sealed dialog sub-states and streamlined contract.
- `app/shared/src/ui/screens/keyring/PeerKeyringPresenter.kt`: Presenter integration with producer, retained form state, and memoized filtering.
- `app/shared/src/ui/screens/keyring/PeerKeyringUi.kt`: UI dialog rendering based on sealed dialog state.
- `app/shared/test/ui/screens/keyring/PeerKeyringCircuitTest.kt`: Molecule/Circuit presenter and UI tests.

### Verification Evidence
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*PeerKeyringCircuitTest*' ./kotlin test -m shared -p jvm`
  - Result: 6/6 test suites passed.
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*MetroAppGraphHierarchyTest*' ./kotlin test -m shared -p jvm`
  - Result: 3/3 test suites passed (Circuit presenter construction verified across all 9 screens).
- Command: `TESTBALLOON_INCLUDE_PATTERNS='*' ./kotlin test -m shared -p jvm`
  - Result: 99/99 tests passed across all shared module suites.
