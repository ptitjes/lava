# 11: Device Certificate Revocation and Peer Keyring

**What to build:** Users can revoke lost or compromised devices so they are immediately excluded from future replication, and maintain a trusted local keyring of collaborator contact cards exchanged out-of-band.

**Blocked by:** 10: Interactive Ephemeral QR Pairing Handshake

**Status:** ready-for-agent

- [ ] User Master Identity can publish a signed `DeviceRevocation` statement designating a revoked device public key.
- [ ] Replicators verify incoming operations against the active revocation list and immediately drop mutations from revoked devices.
- [ ] A local append-only `PeerKeyring` stores verified public identity cards exchanged via contact QR codes or URIs (`lava:user?...`).
- [ ] End-to-end tests verify that revoking a device immediately prevents it from contributing further updates to connected peers.
