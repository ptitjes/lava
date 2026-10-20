# 05: Peer Keyring Navigation, Extended Contact Cards, and Shared Root Sync over Live Sync Rooms

**What to build:** Two collaborators running separate Lava instances can exchange `Contact Card`s via the `Peer Keyring` screen, share a `Root` via the `Sharing Dialog` with role-based access control and an invite link (`lava:root?...`), join the `Shared Root` from the tree navigator, and collaborate in real time as folder structures, rich-text document edits, and live cursor/selection presence synchronize automatically across both instances.

**Blocked by:** 04: Live Multi-Instance Device Pairing Handshake and Certificate Delegation

**Status:** resolved

- [x] Selecting `ActivityItem.KEYRING` in the `Workbench Shell` Activity Bar renders `PeerKeyringView`, while `ActivityItem.SETTINGS` continues to render `DevicePairingView`.
- [x] `Contact Card` (`lava:user?...`) formatting and parsing include the user's Ed25519 master signing public key, X25519 encryption public key (`encryptionPublicKeyHex`), and optional local network `rendezvousHint` so imported contacts can receive `Encrypted Key Box`es and be reached over LAN or direct WebSocket.
- [x] `TreeNavigatorView` exposes a **"Share Root"** action that opens `RootAccessPolicyView` (`Sharing Dialog`) for the selected `Root`, allowing the owner to grant `Editor` (`WRITER`) or `Viewer` (`READER`) access to a contact from the `Peer Keyring` and to copy a `lava:root?id=<rootId>&name=<name>&addr=<wsEndpoint>&key=<roomKey>` invite link.
- [x] `TreeNavigatorView` exposes a **"Join Shared Root"** action where a collaborator can submit a `lava:root?...` invite URI (in addition to automatic LAN/contact discovery), mounting the `Shared Root` locally and connecting a live `Sync Room` (`SeamRoom`) to the host instance.
- [x] When a `Shared Root` session connects in `LavaSyncRepository`, both instances bind `connectTreeChannel`, `connectDocumentChannel` (for opened and pinned documents), and `connectPresenceChannel` over the shared `Sync Room`, converging tree hierarchy mutations, character-by-character document edits, and ephemeral collaborator presence in real time.
- [x] Revoking a collaborator in `RootAccessPolicyView` (confirmed via the `Key Epoch Rotation Dialog`) increments the `Key Epoch` and rotates the `Root Content Key` and derived `roomKey`, re-encapsulating key boxes exclusively for remaining members.
- [x] TestBalloon multi-instance and UI verification suites validate `ActivityItem.KEYRING` navigation, extended `Contact Card` round-tripping, "Share Root" / "Join Shared Root" UI flows, end-to-end tree + document + presence convergence between two live `AppGraph` instances, and `Key Epoch` rotation upon collaborator revocation.

## Resolution

### Summary of Changes
- Integrated `ActivityItem.KEYRING` in the `WorkbenchShell` sidebar navigation, presenting `PeerKeyringView` for contact management and `DevicePairingView` for `ActivityItem.SETTINGS`.
- Extended `ContactCardState` and URI serialization (`lava:user?...`) to support X25519 encryption public keys (`enc`) and network rendezvous hints (`rendezvous`).
- Implemented `RootAccessPolicyView` (Sharing Dialog) and `KeyEpochRotationDialog` for role-based access control (Owner, Editor, Viewer), invite URI generation (`lava:root?...`), and forward-secrecy key rotation with member re-encapsulation upon revocation.
- Added "Share Root" and "Join Shared Root" actions and dialogs to `TreeNavigatorView` and `TreeNavigatorPresenter`.
- Implemented `connectSharedRootRoom` and `disconnectSharedRootRoom` in `LavaSyncRepository` to automatically bind tree, document, and presence channels over live sync rooms.
- Added comprehensive TestBalloon verification suites validating UI interactions, URI round-tripping, and live multi-instance CRDT tree + rich-text document + presence caret convergence.

### Key Files Touched
- `core/src/repository/DomainModels.kt`: Extended `ContactCardState` with `encryptionPublicKeyHex` and `rendezvousHint`.
- `core/src/net/LavaRendezvous.kt`: Added `RootInviteState`, `generateRootInviteUri`, and `parseRootInviteUri`.
- `core/src/circuit/PeerKeyringContract.kt`: Updated contact card URI formatting/parsing and item state mappings.
- `core/src/circuit/RootAccessPolicyContract.kt`: Added invite link generation, keyring contact picker, and forward secrecy epoch rotation state.
- `core/src/circuit/TreeNavigatorContract.kt`: Added Share Root and Join Root dialog events and URI parsing.
- `core/src/repository/AccessRepository.kt`: Implemented `getRootInviteUri` and `revokeAccess` key ratchet calculations.
- `core/src/repository/SyncRepository.kt`: Implemented `connectSharedRootRoom` and `disconnectSharedRootRoom`.
- `app/shared/src/ui/keyring/PeerKeyringView.kt`: Created Peer Keyring Compose UI.
- `app/shared/src/ui/access/RootAccessPolicyView.kt`: Created Root Access Policy (Sharing Dialog & Key Epoch Rotation Dialog) Compose UI.
- `app/shared/src/ui/tree/TreeNavigatorView.kt` & `TreeItemRowView.kt`: Added Share Root and Join Shared Root buttons and dialog overlays.
- `app/shared/src/App.kt`: Wired Peer Keyring Presenter into Workbench sidebar content.
- `core/test/PeerKeyringAndAccessPolicyTest.kt`: Added multi-instance live convergence and forward-secrecy rotation tests.
- `app/shared/test/PeerKeyringAndAccessPolicyUiTest.kt`: Added UI state and event verification for keyring, access policy, and tree sharing/joining.

### Verification Evidence
- Command: `./kotlin test -m core -p jvm && ./kotlin test -m shared -p jvm`
- Result: 317 core tests and 63 shared tests passed with 0 failures, validating multi-instance CRDT convergence, URI generation/parsing, and UI state flows.
