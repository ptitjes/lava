# 11: Frame-Paced Remote Caret Overlay and Spring Motion Interpolation

**What to build:** A decoupled presence overlay canvas that renders remote collaborator carets, selection highlights, and auto-collapsing name badges using a deterministic 12-slot perceptual color palette, smooth spring physics interpolation, and a four-state presence lifecycle.

**Blocked by:** 02: Reference-Counted Document Session Manager and Tiered State Coalescing, 08: Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation

**Status:** ready-for-agent

- [ ] Collaborator colors derive deterministically from peer identity hashes mapped to an accessible 12-slot perceptual color palette.
- [ ] Remote carets and selections render on an isolated canvas overlay above text blocks without invalidating text layout measurements.
- [ ] Remote caret movements glide between positions using spring physics interpolation, while large coordinate jumps cross-fade smoothly.
- [ ] Collaborator name badges display upon movement or typing and collapse into small flags after 2.5 seconds of inactivity.
- [ ] Presence transitions follow a four-state lifecycle (Active, Idle, Away, Disconnected) with immediate departure removal upon tab closure.
