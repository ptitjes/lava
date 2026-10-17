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

- [UI Architecture, Circuit Presentation, and Reactive CRDT State Binding](issues/01-ui-architecture-and-crdt-state-binding.md): Domain repository abstraction between Circuit Presenters and Kuilt stores, unidirectional Circuit UDF contracts, tiered reactive state coalescing with frame-paced presence, off-main-thread intent dispatch, and reference-counted multi-window document session scoping.
- [Shell Layout, Workbench Topology, and Design System Integration](issues/02-shell-layout-workbench-and-design-system.md): Desktop-first JetBrains Jewel design system with adaptive multiplatform tokens (`LavaTheme`), 5-zone workbench anatomy, Binary Space Partitioning (BSP) split editor grid, multi-window tab tear-off with shared document session management, and persistent workspace geometry.
- [Hierarchical Document Tree Navigator and Workspace Management UX](issues/03-hierarchical-tree-navigator-and-workspace-ux.md): Virtualized multi-root tree projection backed by MovableTree and LWW metadata, direct drag-and-drop with client-side cycle prevention feedback, semantic differentiation of Folders/DocRefs/DocAliases with broken-alias resilience, offline Pinned Node and multi-user role badges, and keyboard-driven contextual operations.
- [Collaborative Rich-Text Editor Component and Interaction Model](issues/04-collaborative-rich-text-editor-component.md): Virtualized block-segmented Compose layout, dual Unicode/Entity caret mapping with Peritext boundary rules, local-only IME composition buffering, multi-modal formatting (floating bubble, shortcuts, markdown transforms, slash commands), and inline Linked Data semantic pills with live quad inspection.
- [Collaborative Presence, Remote Carets, and Multi-Peer Awareness UX](issues/05-collaborative-presence-and-multi-peer-awareness.md): Decoupled frame-paced PresenceOverlay with spring-interpolated remote carets and auto-collapsing badges, 4-state presence lifecycle with graceful partition healing, collaborative header roster with Jump/Follow navigation, and 3-tier cognitive density controls.
- [Omnisearch Command Palette, Backlinks Inspector, and Semantic Navigation](issues/06-omnisearch-backlinks-and-semantic-navigation.md): Circuit-driven Omnibar with composite FTS5 and recency ranking, 3-tier deterministic fragment deep-linking across Linked Data IRIs and heading slugs, secondary Quad Store backlink inspector with one-click entity conversion, and coalesced bidirectional navigation history.
- [Cryptographic Identity, Device Pairing, and Access Control Workflows](issues/07-identity-device-pairing-and-access-control-flows.md): Two-device ephemeral Pairing QR handshake with real-time countdown and SAS verification, camera scanner with manual fallback, Peer Keyring contact management with fingerprint verification, Root Access Policy dialog with role assignments and jargon-free Key Epoch forward-secrecy revocation feedback, and live Kuilt Sync Room network diagnostics drawer.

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
