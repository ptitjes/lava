# 13: Lazy Key Epoch Ratcheting and Dual-Tier Access Enforcement

**What to build:** When an ex-collaborator is evicted from a shared Root, the engine advances the key epoch so the evicted user cannot read future edits (forward secrecy), while honest peers reject any unauthorized mutations or unauthorized attempts by Viewers to write.

**Blocked by:** 11: Device Certificate Revocation and Peer Keyring, 12: Replicated Root Access Policy CRDT and Key Encapsulation

**Status:** ready-for-agent

- [ ] Revoking a collaborator ratchets the `KeyEpoch`, generating a fresh Root Content Key encrypted only for remaining active members.
- [ ] New document commits and tree operations are encrypted under the new epoch key, while historical commits remain decryptable with their original epoch keys without full re-encryption.
- [ ] Kuilt `Room` admission handshakes reject peer connection attempts from non-members.
- [ ] CRDT replicators verify author signatures against the replicated policy and reject any commit signed by a Viewer or revoked member.
- [ ] End-to-end tests verify forward secrecy: an evicted peer can read historical documents up to eviction but cannot decrypt subsequent edits or inject new mutations.
