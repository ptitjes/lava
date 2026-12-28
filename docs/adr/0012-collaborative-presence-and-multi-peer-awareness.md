# Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX

Lava establishes a decoupled, frame-paced multi-peer awareness architecture streaming over Kuilt's `PresenceChannel` (`EphemeralMap`), featuring deterministic 12-slot perceptual color palette assignment, spring-interpolated remote caret and selection overlays with auto-collapsing name badges, a four-state presence lifecycle state machine with graceful partition healing, collaborative document header participant rosters with interactive Jump and Follow viewport modes, and three-tier cognitive density toggles with incognito privacy controls.

## Status

Accepted

## Context

Real-time collaborative editing in decentralized peer-to-peer environments requires immediate awareness of co-authors' locations and activities to prevent edit conflicts and foster mutual coordination. However, naive presence implementations introduce critical engineering and usability defects:
1. **Visual Fatigue & Distraction**: Continuous cursor blinking, erratic teleportation between distant network frames, and permanent name tags obscure text and generate sensory overload, degrading deep-work focus.
2. **Layout Thrashing & Recomposition**: Blending ephemeral cursor updates directly into document text models forces full-document recomposition, destroying 60fps typing responsiveness.
3. **Network & Battery Drain**: Unthrottled cursor broadcasting drains mobile batteries and congests local mesh transports during idle periods.
4. **Transient Partition & Departure Ambiguity**: Without deterministic lifecycle transitions, network blips cause jarring cursor disappearance, while closed tabs risk leaving persistent ghost carets on peer screens.
5. **Rigid Social Ergonomics**: Authors require flexible controls to calibrate presence density according to their task (from synchronized pair writing to solitary deep drafting) and preserve privacy during review.

## Decisions

1. **Deterministic Perceptual Palette & Layered Remote Caret Visuals**:
   - **Deterministic Palette**: Collaborator colors derive deterministically from `PeerId` hashes mapped to an accessible 12-slot perceptual color palette (Oklab color space with calibrated luminance and saturation), ensuring constant WCAG 3:1 contrast against both dark and light `LavaTheme` surfaces.
   - **Caret Geometry & Anchor Flag**: Remote carets render as a 2dp solid vertical bar matching font line height with 1dp rounded caps, topped with a 4dp triangular anchor flag.
   - **Auto-Collapsing Name Badges**: Displays collaborator names in a compact pill above the caret, appearing upon typing or cursor motion and smoothly collapsing to a minimal 4dp flag after 2.5 seconds of inactivity to protect focus. Proximity hover immediately re-expands the badge.
   - **Selection Overlays**: Semi-transparent rounded highlight rectangles (18% alpha in light theme, 24% in dark theme) render behind text glyphs across multi-line selections.

2. **Decoupled `PresenceOverlay` & Spring Motion Interpolation**:
   - Remote carets and selections render within an isolated Compose `Canvas` overlay layer (`PresenceOverlay`) positioned above virtualized blocks, decoupling presence animation from text layout measurement.
   - Cursor transitions between sequential coordinate updates use critically damped spring interpolation (`Spring.StiffnessMediumLow`, `dampingRatio = 1.0f`), converting stepped network updates into fluid, natural cursor gliding. Long jumps (>500dp) cross-fade smoothly over 150ms.

3. **Four-State Presence Lifecycle & Graceful Partition Healing**:
   - **State Machine**: Maps Kuilt's dual-rate heartbeats (1s active vs. 15s idle) and receive-time TTL into four deterministic states: `Active` (100% opacity), `Idle` (dimmed to 40% opacity after 10s inactivity, motionless), `Away` (dimmed to 15% opacity after 60s window blur), and `Disconnected` (500ms alpha fade-out upon TTL expiration: 3s active / 45s idle).
   - **Immediate Departure**: Explicit tab closure broadcasts a high-priority `Leave` frame, purging presence instantly (0ms) to eliminate ghost carets.
   - **Semantic-Activity State Emission (#295)**: Raw heartbeat `updatedAt` timestamps remain on `PresenceService.observePresence(docId)` for liveness tracking, while `PresenceService` suppresses emitting a new `PresenceState` on heartbeat-only timestamp bumps when cursor position, selection, display name, persona, and delegation metadata are unchanged. `PresenceCaret.lastActiveTimestamp` therefore reflects the last semantic activity rather than the latest heartbeat, and UI lifecycle evaluation remains event-driven with no periodic UI timer.
   - **Implementation Note (Heartbeat Interval Discrepancy)**: `RoomPresenceReplicator` currently uses `ACTIVE_HEARTBEAT_MS = 100L` (during `ACTIVE_WINDOW_MS = 2_000L` after activity), `IDLE_HEARTBEAT_MS = 15_000L`, and `DEFAULT_TTL_MS = 30_000L`, differing from the 1s active interval and 3s/45s TTL originally stated above. Heartbeat tuning is intentionally kept out of scope for #295.

4. **Collaborative Header Roster & Viewport Navigation Modes**:
   - **Avatar Cluster**: Document toolbar hosts up to 4 overlapping 24dp circular participant avatars with activity halos, plus an overflow counter (`+N`) opening a participant popover with latency metrics and current block locations.
   - **"Jump to Collaborator"**: Single-clicking an avatar smoothly animates the viewport to center on that peer's active block with a temporary highlight pulse.
   - **"Follow Collaborator" Mode**: Double-clicking an avatar engages continuous viewport synchronization, automatically locking scroll offsets to the leader's active block during paired authoring or presentations. Any independent scrolling or typing by the follower immediately soft-detaches follow mode without interrupting flow.
   - **Scrollbar Awareness Markers**: Miniature colored pips on the editor scrollbar track remote peer positions along the document length.

5. **Three-Tier Visual Density & Incognito Privacy Controls**:
   - **Visual Density Modes**:
     - *Full Awareness* (default): Full in-canvas carets, selections, badges, and header avatars.
     - *Subtle Gutter Indicators*: Replaces in-text carets with 4dp colored dots in the left margin beside active blocks, preserving clean reading flow.
     - *Distraction-Free Focus Mode*: Completely suppresses in-canvas presence cues, preserving deep authoring flow while maintaining ambient participant counts in the status bar.
   - **Incognito Reading**: Allows reviewers to observe documents without broadcasting outgoing cursor packets. Presence streams strictly through volatile `PresenceChannel` flows, leaving zero historical footprint in CRDT storage or SQLite databases.
