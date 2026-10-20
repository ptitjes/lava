# 04: Live Multi-Instance Device Pairing Handshake and Certificate Delegation

**What to build:** A user running two Lava instances can pair a secondary device end-to-end from the `Device Pairing Screen` (`ActivityItem.SETTINGS`). Generating a `Pairing QR` (`lava:pair?...`) opens a live rendezvous listener on the enrolling device's `CompositeLoom`; pasting or scanning that URI on the authorizing device connects over the live pairing `Sync Room`, verifies the 8-character `Short Authentication Code`, and delivers the signed `Device Certificate` and master identity delegation back to the enrolling device so both instances persist the newly enrolled device in `FileSystemDurableStore`.

**Blocked by:** 03: Platform `CompositeLoom` Fabrics, `kuilt-nw` Adapters, and Dynamic Ply Seeding

**Status:** ready-for-agent

- [ ] Initiating pairing on the `Device Pairing Screen` starts a live rendezvous listener over the platform `Loom` and produces a `lava:pair?...` URI containing a reachable rendezvous endpoint, ephemeral public key, and `rendezvousToken` from which the pairing `roomKey` is derived.
- [ ] Submitting the `lava:pair?...` URI on the authorizing device establishes a live pairing `Room` to the enrolling device, surfaces the 8-character `Short Authentication Code` (SAS) and device fingerprint for verification, and allows the user to assign a device name and confirm authorization.
- [ ] Upon authorization, the authorizing device signs a `Device Certificate` with its `User Master Identity`, transmits the certificate and delegation payload over the live pairing `Room` to the enrolling device, and records the new device in its persistent enrolled devices list.
- [ ] The enrolling device receives the delegation payload over the pairing `Room`, persists the authorized `User Master Identity` binding and `Device Certificate` in `FileSystemDurableStore`, and transitions its `Device Pairing Screen` state to completed/enrolled.
- [ ] TestBalloon verification suites across two independent `AppGraph` instances verify the complete live `lava:pair?...` handshake over loopback transport and confirm that the enrolled device relationship and delegated certificate survive restarting both instances.
