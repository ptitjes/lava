# 17: Peer Keyring Contact Management and Shared Root Access Policy

**What to build:** A decentralized Peer Keyring contact manager displaying verified public key fingerprints, contact card sharing via QR or invite link, and a Root Access Policy dialog managing member roles with jargon-free Key Epoch rotation explaining forward secrecy upon revocation.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Peer Keyring displays trusted collaborators with avatars, local display aliases, and formatted 16-character hexadecimal fingerprints.
- [ ] Users can share Contact Cards via QR code or invite link and import contacts directly.
- [ ] Root-scoped Sharing Dialog manages collaborator membership and assigns roles (Owner, Editor, Viewer).
- [ ] Revoking a collaborator displays a jargon-free confirmation explaining forward secrecy, rotates the Key Epoch, and re-encapsulates root keys for remaining members.
