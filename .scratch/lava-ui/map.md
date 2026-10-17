# Lava UI Architecture and Interaction Specification Map

## Destination

A comprehensive User Interface and interaction specification for Lava, establishing the Compose Multiplatform UI architecture (Circuit presenters, reactive CRDT state binding, and screen topology), desktop-first design system integration (Jewel/Nucleus shell), rich-text collaborative editor UX, hierarchical document tree navigation, and cryptographic pairing/collaboration workflows.

## Notes

- Domain: Local-first, peer-to-peer collaborative knowledge workspace and rich-text editing UI.
- Frameworks and libraries: Compose Multiplatform (`$compose.*`), Slack Circuit (`com.slack.circuit:circuit-foundation`), Kotlin Coroutines/Flows, Kuilt (`kuilt-ext-rich-text`, `kuilt-ext-tree`, `kuilt-ext-identity`, `kuilt-ext-access`, `kuilt-ext-projector`), Jewel / Nucleus desktop workbench components, SQLDelight / SQLite reactive query extensions.
- Key reference ADRs & architecture:
  - [ADR 0001: Document Tree CRDT and Addressing Scheme](../../docs/adr/0001-document-tree-crdt-and-addressing.md)
  - [ADR 0002: Cryptographic Identity and Pairing Protocol](../../docs/adr/0002-cryptographic-identity-and-pairing.md)
  - [ADR 0003: Kuilt Session Topology and Sync Channels](../../docs/adr/0003-kuilt-session-topology-and-sync-channels.md)
  - [ADR 0004: Access Control and Group Sharing Model](../../docs/adr/0004-access-control-and-group-sharing.md)
  - [ADR 0005: Local Storage Engine and Incremental Projection](../../docs/adr/0005-local-storage-and-incremental-projection.md)
  - [ADR 0006: Collaborative Rich Text Undo/Redo Model](../../docs/adr/0006-collaborative-rich-text-undo-redo-model.md)
  - [ADR 0007: Kuilt Extension Modules and Dual-CRDT Extensibility](../../docs/adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md)
  - [ADR 0008: UI Architecture, Circuit Presentation, and Reactive CRDT State Binding](../../docs/adr/0008-ui-architecture-circuit-and-crdt-state-binding.md)
  - [ADR 0009: Shell Layout, Workbench Topology, and Design System Integration](../../docs/adr/0009-shell-layout-workbench-and-design-system.md)
  - [ADR 0010: Hierarchical Document Tree Navigator and Workspace Management UX](../../docs/adr/0010-document-tree-navigator-and-workspace-ux.md)
  - [ADR 0011: Collaborative Rich-Text Editor Component and Interaction Model](../../docs/adr/0011-collaborative-rich-text-editor-component.md)
  - [ADR 0012: Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX](../../docs/adr/0012-collaborative-presence-and-multi-peer-awareness.md)
  - [ADR 0013: Omnisearch Command Palette, Backlinks Inspector, and Semantic Navigation](../../docs/adr/0013-omnisearch-backlinks-and-semantic-navigation.md)
  - [ADR 0014: Cryptographic Identity, Device Pairing, and Access Control Workflows](../../docs/adr/0014-identity-device-pairing-and-access-control-flows.md)
  - Headless core specification map at [.scratch/lava/map.md](../lava/map.md)
  - Domain glossary in [CONTEXT.md](../../CONTEXT.md)
- Standing preferences: Optimize for maximum user productivity and aggregate utility: prioritize keyboard-centric, distraction-free desktop workflows; decouple UI rendering from CRDT replication via unidirectional Circuit architectures; maintain deterministic, lag-free UI reactivity; minimize cognitive friction for collaborative awareness and cryptographic identity management.

## Decisions so far

<!-- the index: one line per closed ticket, enough to judge relevance, then zoom the link for the detail the ticket holds -->

- [Core Domain Repositories and Circuit Presentation Scaffold](issues/01-core-domain-repositories-and-circuit-presentation-scaffold.md): Domain Repository abstraction between Circuit Presenters and Kuilt stores, unidirectional Circuit UDF contracts, and off-main-thread intent dispatch.
- [Reference-Counted Document Session Manager and Tiered State Coalescing](issues/02-reference-counted-document-session-manager-and-tiered-state-coalescing.md): Reference-counted multi-window document session scoping, 30s graceful tab eviction, frame-paced presence flow ingestion (16ms/60fps), and debounced SQLite projection queries.
- [Workbench Shell Layout and Multiplatform Design Tokens](issues/03-workbench-shell-layout-and-multiplatform-design-tokens.md): Desktop-first JetBrains Jewel design system with adaptive multiplatform tokens (`LavaTheme`) across a 5-zone workbench anatomy.
- [Binary Space Partitioning Editor Grid, Tab Docking, and Multi-Window Tear-Off](issues/04-bsp-editor-grid-tab-docking-and-multi-window-tear-off.md): Dynamic BSP split editor grid, visual quadrant drag-and-drop tab docking, multi-window `ComposeWindow` tab tear-off with shared document session management, and persistent workspace geometry.
- [Virtualized Multi-Root Tree Navigator and Expansion State](issues/05-virtualized-multi-root-tree-navigator-and-expansion-state.md): Virtualized multi-root tree projection backed by MovableTree and LWW metadata, indentation guidelines, persistent SQLite expansion geometry, and arrow keyboard navigation.
- [Direct Manipulation Tree Drag-and-Drop with Synchronous Cycle Prevention](issues/06-direct-manipulation-tree-drag-and-drop-with-cycle-prevention.md): Three-zone drop hit testing (Above, Into, Below), client-side ancestor cycle-prevention with error feedback, and Option/Alt modifier for cross-root moves vs DocAlias creation.
- [Tree Node Semantic Specialization, Broken Alias Handling, and Inline Renaming](issues/07-tree-node-semantic-specialization-and-inline-renaming.md): Visual differentiation for Folders, DocRefs, and DocAliases with broken-link repair, offline Pinned Node indicators, Shared Root role badges, and F2 extension-aware inline renaming.
- [Virtualized Block-Segmented Rich-Text Editor and Dual-Coordinate Caret Translation](issues/08-virtualized-block-rich-text-editor-and-dual-coordinate-caret.md): Virtualized block-segmented Compose layout, incremental TextLayoutResult caching, dual Unicode/Entity caret mapping, and Peritext boundary expansion rules.
- [Local Ephemeral IME Composition Buffering and Multi-Modal Formatting Controls](issues/09-local-ime-composition-buffering-and-formatting-controls.md): Local-only IME composition buffering with zero CRDT flooding during composition, floating formatting toolbar, keyboard shortcuts, and inline Markdown auto-transforms with backspace reversion.
- [Slash Command Palette and Linked Data Semantic Pill Annotations](issues/10-slash-command-palette-and-linked-data-semantic-pills.md): Caret-anchored slash command popup with fuzzy block insertion, inline Linked Data semantic pills, interactive popover quad inspectors, and empty carrier tombstoning.
- [Frame-Paced Remote Caret Overlay and Spring Motion Interpolation](issues/11-frame-paced-remote-caret-overlay-and-spring-interpolation.md): Decoupled PresenceOverlay canvas with deterministic 12-slot perceptual color palette, spring-interpolated remote carets with auto-collapsing badges, and 4-state presence lifecycle.
- [Collaborative Header Roster, Follow Mode, and Cognitive Presence Density](issues/12-collaborative-header-roster-follow-mode-and-presence-density.md): Collaborative header avatar cluster with ping metrics, Jump to Collaborator, continuous Follow Mode with soft detachment, scrollbar awareness markers, and 3-tier cognitive density controls with Incognito reading mode.
- [Circuit-Driven Omnibar with Utility-Calibrated Composite Search](issues/13-circuit-driven-omnibar-and-composite-search.md): Modal Omnibar (`Cmd+P`/`Cmd+K`) with 50ms keystroke debounce, composite scoring (FTS5 BM25, title, path alias, recency, pinned boosts), and command palette mode (`>`).
- [Deterministic 3-Tier Fragment Deep-Linking and Coalesced Navigation History](issues/14-deterministic-fragment-deep-linking-and-navigation-history.md): 3-tier deterministic fragment deep-linking across Linked Data IRIs, heading slugs, and CRDT sequence anchors with target highlight pulse, and bidirectional navigation history with 10s/3-block coalescing.
- [Secondary Backlinks and Linked Data Quad Store Inspector](issues/15-secondary-backlinks-and-linked-data-quad-store-inspector.md): Secondary inspector panel querying `ld_quads` and `fts_documents` for incoming backlinks with block snippets, outgoing references, predicate groups, and unlinked mentions with one-click conversion.
- [Two-Device Ephemeral Pairing QR Handshake and Device Delegation](issues/16-two-device-ephemeral-pairing-qr-handshake.md): Two-device ephemeral Pairing QR handshake with 180s countdown and Short Authentication Code (SAS) verification, camera scanner with manual fallback, and one-click DeviceCertificate delegation without master key exposure.
- [Peer Keyring Contact Management and Shared Root Access Policy](issues/17-peer-keyring-contact-management-and-shared-root-access-policy.md): Decentralized Peer Keyring contact management with formatted public key fingerprints, contact card sharing, and Root Access Policy dialog with role assignments and jargon-free Key Epoch forward-secrecy revocation feedback.
- [Live Sync Room Network Diagnostics Drawer and Self-Healing Projections](issues/18-live-sync-room-network-diagnostics-drawer.md): Slide-out telemetry drawer showing mesh peers, transport mode (Direct P2P vs Relay), RTT latencies, per-channel sync telemetry, force anti-entropy resync, and one-click SQLite projection rebuild.

## Not yet specified

<!-- see "Fog of war": in-scope fog you can't ticket yet; graduates as the frontier advances -->

- Canvas / infinite whiteboard visual editor (`lava:type:canvas`) for spatial diagramming and visual knowledge mapping.
- Local vector embedding generation models and semantic search result ranking UI.
- Interactive force-directed Linked Data graph visualization component.
- Mobile-optimized gesture navigation, touch-friendly floating action sheets, and camera-integrated attachment capture.
- Structural merge inspection and interactive resolution UI for concurrent diverging tree roots.
- Audio recording, transcription, and rich media streaming cache indicators.

## Out of scope

<!-- see "Out of scope": work ruled beyond the destination; closed, never graduates -->

- Centralized cloud account login portals, web billing, or SaaS user management dashboards (Lava is strictly local-first and peer-to-peer).
- Proprietary hosted cloud relay infrastructure or vendor lock-in sync services.
- Native mobile system home-screen widgets and watch companion apps (scope is focused on the core application workbench across Desktop, Tablet/Mobile, and Web).
- Custom native OS window frame decoration hacks outside Compose Multiplatform capabilities.
