# 01: Extract IdentityStore, DeviceRegistryStore, and ContactStore

**What to build:** Split local identity credentials, the enrolled `Device Registry`, and the `Peer Keyring` into three independent, network-free `Domain Store`s (`IdentityStore`, `DeviceRegistryStore`, and `ContactStore`) backed by `DurableStore`, and wire the Peer Keyring UI to read and mutate local identity and trusted contacts directly through `IdentityStore` and `ContactStore` while keeping existing callers compiling and green.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `IdentityStore` manages local `User Master Identity`, `Device Key`, `Device Certificate`, and personal sync secret persistence and reactive state in `DurableStore` with zero networking or pairing dependencies.
- [ ] `DeviceRegistryStore` models the enrolled `Device Registry` as an immutable `Quilted` `LWWMap` CRDT supporting device enrollment, revocation, and causal merging, persisted atomically to `DurableStore`.
- [ ] `ContactStore` models the `Peer Keyring` as an immutable `Quilted` `LWWMap` CRDT supporting adding, removing, and causally merging verified contact cards, persisted atomically to `DurableStore`.
- [ ] The Peer Keyring presenter and its UI tests operate directly against `IdentityStore` and `ContactStore` (plus `InviteService` or contact URI helpers), and legacy `IdentityRepository` delegates to the three new stores so all existing test suites remain green.
