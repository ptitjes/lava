## 01: Local Device Name Persistence & Top Header Card

**What to build:**
Enable users to inspect and edit the local device's name at the top of `DevicePairingScreen`, persisting changes into `IdentityRepository` and `identity/devices.json` with automatic fallback to `"Lava Device"` if blank.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Add `getCurrentDeviceName(): String` and `updateCurrentDeviceName(name: String)` to `IdentityRepository` and `LavaIdentityRepository`.
- [ ] Implement persistence of updated device names to `identity/devices.json` and update `_enrolledDevices`.
- [ ] Add `currentDeviceName` to `DevicePairingScreen.State` and `UpdateCurrentDeviceName` to `DevicePairingScreen.Event`.
- [ ] Create `CurrentDeviceNameHeaderCard` in `DevicePairingUi` rendered at the top of the screen above mode navigation tabs.
- [ ] Author unit tests in `IdentityRepositoryTest` verifying name persistence, reactive flow updates, and blank name fallback.
