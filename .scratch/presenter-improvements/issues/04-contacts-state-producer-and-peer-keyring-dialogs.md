# 04: Shared ContactsStateProducer & Peer Keyring Dialog Decomposition

**What to build:** A shared, composable `ContactsStateProducer` provides reactive local identity and formatted `Contact Card` items from the Peer Keyring across screens, while the Peer Keyring presenter replaces flat modal boolean flags, dead pairing fields, and un-memoized contact filtering with a sealed dialog state and a retained import form state holder.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] A reusable `@Inject class ContactsStateProducer` composable producer observes the local User Master Identity and trusted Peer Keyring contacts, producing formatted fingerprints and `ContactCardItemState` lists without duplicating mapping logic across presenters.
- [ ] The Peer Keyring presenter memoizes contact search filtering with `remember` so opening dialogs or editing import text does not recompute the filtered contact list on every recomposition.
- [ ] Dead device-pairing fields (`isPairingActive`, `pairingPayload`) and redundant raw `contacts` lists are removed from the Peer Keyring screen state.
- [ ] Flat dialog flags and form fields (`isShareDialogOpen`, `isImportDialogOpen`, `importInputText`, `importErrorMessage`) are replaced by a sealed dialog sub-state (`ShareCard` and `ImportCard`) backed by a retained import form state holder that encapsulates URI validation and submission.
- [ ] Molecule/Circuit presenter tests verify `ContactsStateProducer` output, memoized search filtering, Share Contact Card dialog state, and Import Contact Card validation and error handling.
