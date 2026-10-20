# 05: Peer Keyring Navigation, Extended Contact Cards, and Shared Root Sync over Live Sync Rooms

**What to build:** Two collaborators running separate Lava instances can exchange `Contact Card`s via the `Peer Keyring` screen, share a `Root` via the `Sharing Dialog` with role-based access control and an invite link (`lava:root?...`), join the `Shared Root` from the tree navigator, and collaborate in real time as folder structures, rich-text document edits, and live cursor/selection presence synchronize automatically across both instances.

**Blocked by:** 04: Live Multi-Instance Device Pairing Handshake and Certificate Delegation

**Status:** ready-for-agent

- [ ] Selecting `ActivityItem.KEYRING` in the `Workbench Shell` Activity Bar renders `PeerKeyringView`, while `ActivityItem.SETTINGS` continues to render `DevicePairingView`.
- [ ] `Contact Card` (`lava:user?...`) formatting and parsing include the user's Ed25519 master signing public key, X25519 encryption public key (`encryptionPublicKeyHex`), and optional local network `rendezvousHint` so imported contacts can receive `Encrypted Key Box`es and be reached over LAN or direct WebSocket.
- [ ] `TreeNavigatorView` exposes a **"Share Root"** action that opens `RootAccessPolicyView` (`Sharing Dialog`) for the selected `Root`, allowing the owner to grant `Editor` (`WRITER`) or `Viewer` (`READER`) access to a contact from the `Peer Keyring` and to copy a `lava:root?id=<rootId>&name=<name>&addr=<wsEndpoint>&key=<roomKey>` invite link.
- [ ] `TreeNavigatorView` exposes a **"Join Shared Root"** action where a collaborator can submit a `lava:root?...` invite URI (in addition to automatic LAN/contact discovery), mounting the `Shared Root` locally and connecting a live `Sync Room` (`SeamRoom`) to the host instance.
- [ ] When a `Shared Root` session connects in `LavaSyncRepository`, both instances bind `connectTreeChannel`, `connectDocumentChannel` (for opened and pinned documents), and `connectPresenceChannel` over the shared `Sync Room`, converging tree hierarchy mutations, character-by-character document edits, and ephemeral collaborator presence in real time.
- [ ] Revoking a collaborator in `RootAccessPolicyView` (confirmed via the `Key Epoch Rotation Dialog`) increments the `Key Epoch` and rotates the `Root Content Key` and derived `roomKey`, re-encapsulating key boxes exclusively for remaining members.
- [ ] TestBalloon multi-instance and UI verification suites validate `ActivityItem.KEYRING` navigation, extended `Contact Card` round-tripping, "Share Root" / "Join Shared Root" UI flows, end-to-end tree + document + presence convergence between two live `AppGraph` instances, and `Key Epoch` rotation upon collaborator revocation.
