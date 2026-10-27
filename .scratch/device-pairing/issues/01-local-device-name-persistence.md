## 01: Local Device Name Persistence & Top Header Card

**What to build:**
Enable users to inspect and edit the local device's name at the top of `DevicePairingScreen`, persisting changes into `IdentityRepository` and `identity/devices.json` with automatic fallback to `"Lava Device"` if blank.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] Add `getCurrentDeviceName(): String` and `updateCurrentDeviceName(name: String)` to `IdentityRepository` and `LavaIdentityRepository`.
- [x] Implement persistence of updated device names to `identity/devices.json` and update `_enrolledDevices`.
- [x] Add `currentDeviceName` to `DevicePairingScreen.State` and `UpdateCurrentDeviceName` to `DevicePairingScreen.Event`.
- [x] Create `CurrentDeviceNameHeaderCard` in `DevicePairingUi` rendered at the top of the screen above mode navigation tabs.
- [x] Author unit tests in `IdentityRepositoryTest` verifying name persistence, reactive flow updates, and blank name fallback.

## Resolution
- Added `getCurrentDeviceName(): String` and `updateCurrentDeviceName(name: String)` to `IdentityRepository` and `LavaIdentityRepository`, persisting updates to `identity/devices.json` and falling back to `"Lava Device"` when input is blank.
- Added `currentDeviceName` property to `DevicePairingScreen.State` and `UpdateCurrentDeviceName(name)` event to `DevicePairingScreen.Event`.
- Implemented `CurrentDeviceNameHeaderCard` composable in `DevicePairingUi.kt` placed at the top above the mode navigation header.
- Wired `DevicePairingPresenter` to reactively supply `currentDeviceName` and dispatch updates via `UpdateCurrentDeviceName`.
- Added unit tests in `DualTierPersistenceAndIdentityBootstrappingTest.kt` verifying device name persistence, disk reloads, and blank string fallback. Verified with `./kotlin test -m core -p jvm`.
