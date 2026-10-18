# 17: Peer Keyring Contact Management and Shared Root Access Policy

**What to build:** A decentralized Peer Keyring contact manager displaying verified public key fingerprints, contact card sharing via QR or invite link, and a Root Access Policy dialog managing member roles with jargon-free Key Epoch rotation explaining forward secrecy upon revocation.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** resolved

- [x] Peer Keyring displays trusted collaborators with avatars, local display aliases, and formatted 16-character hexadecimal fingerprints.
- [x] Users can share Contact Cards via QR code or invite link and import contacts directly.
- [x] Root-scoped Sharing Dialog manages collaborator membership and assigns roles (Owner, Editor, Viewer).
- [x] Revoking a collaborator displays a jargon-free confirmation explaining forward secrecy, rotates the Key Epoch, and re-encapsulates root keys for remaining members.

## Resolution

### Summary of Changes
- Implemented `PeerKeyringContract` and `PeerKeyringPresenter` managing local user contact card URIs (`lava:user?id=...&name=...&key=...`), formatted 16-character hexadecimal fingerprints (`XXXX-XXXX-XXXX-XXXX`), and contact card sharing and importing workflows.
- Implemented `RootAccessPolicyContract` and `RootAccessPolicyPresenter` managing collaborator membership across Owner, Editor, and Viewer roles, with confirmation dialogs explaining forward secrecy upon collaborator revocation.
- Integrated `LavaAccessRepository` with thread-safe mutex synchronization, key encapsulation tracking, and automatic key epoch ratcheting.
- Created `PeerKeyringAndAccessPolicyTest` and `PeerKeyringAndAccessPolicyUiTest` covering all contract events, search filtering, contact parsing, and forward secrecy epoch progressions.

### Key Files Touched
- `core/src/circuit/PeerKeyringContract.kt`: Peer Keyring presentation models, event definitions, formatted fingerprint helper, and contact card URI parser.
- `core/src/circuit/RootAccessPolicyContract.kt`: Root Access Policy presentation models, member management events, and revocation confirmation flow.
- `core/src/repository/AccessRepository.kt`: Access repository implementation with thread-safe mutex and encapsulated member tracking.
- `core/src/repository/DomainModels.kt`: Domain models for RootAccessPolicyState and KeyRatchetState.
- `core/test/PeerKeyringAndAccessPolicyTest.kt`: Integration test suite for keyring and root access policy contracts.
- `app/shared/test/PeerKeyringAndAccessPolicyUiTest.kt`: UI presentation test suite for keyring and access policy interactions.

### Verification Evidence
- Command: `./kotlin test -m core -p jvm`
- Command: `./kotlin test -m shared -p jvm`
- Result: All tests passed with zero failures across all test suites.
