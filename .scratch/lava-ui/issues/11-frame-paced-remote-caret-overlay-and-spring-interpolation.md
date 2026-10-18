# 11: Frame-Paced Remote Caret Overlay and Spring Motion Interpolation

**What to build:** A decoupled presence overlay canvas that renders remote collaborator carets, selection highlights, and auto-collapsing name badges using a deterministic 12-slot perceptual color palette, smooth spring physics interpolation, and a four-state presence lifecycle.

**Blocked by:** 02: Reference-Counted Document Session Manager and Tiered State Coalescing, 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**Status:** resolved

- [x] Collaborator colors derive deterministically from peer identity hashes mapped to an accessible 12-slot perceptual color palette.
- [x] Remote carets and selections render on an isolated canvas overlay above text blocks without invalidating text layout measurements.
- [x] Remote caret movements glide between positions using spring physics interpolation, while large coordinate jumps cross-fade smoothly.
- [x] Collaborator name badges display upon movement or typing and collapse into small flags after 2.5 seconds of inactivity.
- [x] Presence transitions follow a four-state lifecycle (Active, Idle, Away, Disconnected) with immediate departure removal upon tab closure.

## Resolution

### Summary of Changes
- Implemented decoupled `PresenceOverlay` canvas overlay rendering remote collaborator carets, selection highlights, and auto-collapsing name badges.
- Created deterministic 12-slot perceptual color palette in `CollaboratorPalette` with high-contrast accessibility across light and dark themes.
- Implemented smooth spring physics interpolation and cross-fading for remote caret movements, with four-state presence lifecycle management (Active, Idle, Away, Disconnected).
- Added comprehensive unit and UI tests in `RemotePresenceLifecycleAndMotionTest` and `RemotePresenceOverlayUiTest`.

### Key Files Touched
- `app/shared/src/theme/CollaboratorPalette.kt`: Deterministic 12-slot perceptual color palette and peer hash mapping.
- `app/shared/src/ui/editor/PresenceOverlay.kt`: Presence overlay canvas, remote carets, selection boxes, and name badges.
- `core/src/presence/PresenceModels.kt`: Presence models, motion state, and four-state presence lifecycle.
- `app/shared/test/RemotePresenceOverlayUiTest.kt`: UI tests verifying presence rendering, badge collapse, and palette assignment.
- `core/test/RemotePresenceLifecycleAndMotionTest.kt`: Unit test suite verifying presence lifecycle transitions and spring motion interpolation.

### Verification Evidence
- Command: `./kotlin test -m shared -p jvm`
- Command: `./kotlin test -m core -p jvm`
- Result: All tests passed with zero failures across all test suites.
