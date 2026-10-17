# 12: Replicated Root Access Policy CRDT and Key Encapsulation

**What to build:** Root owners can share an entire workspace Root with team members, assigning specific roles (Owner, Editor, Viewer), distributing symmetric Root Content Keys via secure pairwise encrypted key boxes without a central server.

**Blocked by:** 06: Document CRDT Sequence Replication over Kuilt Room, 09: Two-Tier Cryptographic Identity and Device Delegation

**Status:** ready-for-agent

- [ ] `kuilt-ext-access` implements `RootAccessPolicy` CRDT in the root's metadata channel recording member public keys and assigned roles (`Owner`, `Editor`, `Viewer`).
- [ ] Symmetric Root Content Key (ChaCha20-Poly1305) is encrypted for each member into a pairwise X25519 `EncryptedKeyBox`.
- [ ] Adding a member updates the access policy and publishes a new key box encrypted to the member's User Master Public Key.
- [ ] Authorized members can decrypt the key box and read root content, while non-members cannot decrypt content.
- [ ] Multi-peer tests verify policy replication and key box decryption across invited collaborators.
