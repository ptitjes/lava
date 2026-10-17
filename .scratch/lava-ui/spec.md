Status: ready-for-agent

# Lava User Interface & Interaction Specification

## Problem Statement

Knowledge workers, researchers, and distributed teams require a high-throughput, distraction-free environment to author, organize, and synthesize complex ideas across personal devices and collaborative groups. Existing tools fall into two unsatisfactory extremes: centralized cloud platforms that compromise data sovereignty and introduce latency during network interruptions, or rudimentary local-first tools that suffer from severe usability, performance, and collaboration defects:

1. **Information Density & Workbench Ergonomics Deficits**: Modern multiplatform applications frequently adopt touch-heavy, whitespace-inflated mobile interfaces on desktop workstations, depriving professional users of essential high-density navigation, multi-window split editing, and keyboard-centric workflows.
2. **UI Thread Contention & Reactivity Jank**: Naively binding user interface components directly to high-frequency CRDT data structures and unthrottled disk queries causes severe UI thread starvation, dropped frames (jank), and sluggish typing responsiveness during rapid keystrokes or background peer synchronization bursts.
3. **Fragile Hierarchical Tree Manipulation**: Organizing large knowledge bases across nested folder structures is often prone to accidental structural loops (moving parent folders into child subfolders), broken document aliases, and ambiguity regarding whether shared folders are available offline.
4. **Collaborative Rich-Text Editing Friction**: Concurrent text editing in distributed systems frequently suffers from character interleaving, formatting boundary ambiguity (typing unstyled text that unintentionally inherits styles or vice versa), and catastrophic input method editor (IME) composition corruption when uncommitted CJK or accented phonetic strokes are broadcast to peers.
5. **Sensory Overload & Awareness Distraction**: Real-time collaborative presence indicators (remote cursors, selection highlights, and name tags) frequently jump erratically across the screen, blink continuously, and obscure text, causing cognitive fatigue and destroying deep-work authoring focus.
6. **Inefficient Information Retrieval & Broken Deep Links**: Keyword search across large document collections is often slow and lacks structural awareness, while sub-document deep links break when headings or semantic entities shift during concurrent edits.
7. **Cryptographic Identity & Group Sharing Intimidation**: Establishing decentralized cryptographic trust, pairing secondary devices, and managing group access policies typically requires intimidating manual key ceremonies, technical jargon, and opaque security states that risk user error and accidental data exposure.

## Solution

Lava provides a desktop-first, highly responsive, and ergonomic Compose Multiplatform user interface powered by Slack Circuit, delivering seamless local-first productivity, real-time peer-to-peer collaborative awareness, and intuitive cryptographic trust management:

1. **High-Density Desktop Workbench Shell**: Built on JetBrains Jewel for desktop JVM targets with adaptive multiplatform design tokens (`LavaTheme`), providing a coordinated five-zone workbench anatomy (Integrated Window Header, Activity Bar Navigation Rail, Primary Resizable Sidebar, Dynamic BSP Split-Screen Editor Grid, Secondary Collapsible Inspector, and Bottom Status Bar) with persistent workspace geometry and multi-window tab tear-off.
2. **Circuit Presentation & Domain Repository Architecture**: Unidirectional data flow (UDF) mediated by a dedicated Domain Repository layer in `core` (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`), isolating the Compose main UI thread from CRDT mutations, cryptographic signing, and disk I/O while delivering frame-paced ephemeral awareness (60fps) and debounced projection queries.
3. **Virtualized Multi-Root Tree Navigator**: A high-performance sidebar projecting independent `MovableTree` CRDT hierarchies and companion `LWWMap` metadata registries into a linearized item stream with real-time client-side cycle-prevention feedback, distinct semantic node treatments (`Root`, `Folder`, `DocRef`, `DocAlias`), broken-alias resilience, offline Pinned Node indicators, and comprehensive keyboard navigation.
4. **Virtualized Block-Segmented Rich-Text Editor**: A collaborative editing surface decomposing documents into independent block composables backed by `kuilt-ext-rich-text` (`Fugue`), featuring dual Unicode/Entity caret coordinate translation with Peritext boundary expansion rules, local-only ephemeral IME composition buffering, multi-modal direct formatting (floating selection bubble, accelerator shortcuts, Markdown inline transforms, slash commands), and interactive Linked Data (MD-LD) semantic pill annotations.
5. **Decoupled Multi-Peer Awareness & Presence Overlay**: A frame-paced presence layer streaming over volatile Kuilt `PresenceChannel` sub-channels (`EphemeralMap`), utilizing a deterministic 12-slot perceptual color palette, spring-interpolated remote carets with auto-collapsing name badges, a four-state presence lifecycle (`Active`, `Idle`, `Away`, `Disconnected`), collaborative document header participant rosters with interactive Jump and Follow viewport modes, and three-tier cognitive density controls.
6. **Keyboard-Driven Omnibar & Semantic Backlinks Inspector**: An ultra-responsive Quick Switcher (`Cmd+P` / `Cmd+K`) with utility-calibrated composite FTS5 ranking, deterministic 3-tier fragment deep-linking (`<docid>#<fragment>`), a secondary Quad Store inspector sidebar for bidirectional backlinks and semantic predicates with one-click entity conversion, and coalesced navigation history stacks.
7. **Zero-Trust Device Pairing & Jargon-Free Access Control**: An intuitive two-device ephemeral Pairing QR handshake with circular countdown timers and Short Authentication Code (SAS) verification, a decentralized Peer Keyring contact manager, a Root Access Policy dialog explaining forward secrecy and Key Epoch ratcheting in plain language, and a live Kuilt Sync Room network diagnostics drawer for real-time mesh inspection and self-healing.

## User Stories

### Workbench Shell, Windowing & Design System
1. As a knowledge worker on a high-resolution desktop display, I want a compact, high-density interface with native OS window controls and IntelliJ-grade typography, so that I maximize screen real estate for reading and authoring.
2. As a writer managing multiple research documents, I want to split the central editor grid horizontally and vertically into arbitrary panes, so that I can reference source notes side-by-side with my primary draft.
3. As a researcher using a multi-monitor workstation, I want to drag a document tab outside the window to tear it off into an independent desktop window, so that I can organize my workspace across multiple physical screens.
4. As a user working with multiple windows viewing the same document, I want all windows to share a single underlying CRDT session, so that edits synchronize instantaneously without duplicate network traffic or memory leaks.
5. As an author rearranging my workspace, I want to drag document tabs across split panes with visual quadrant drop targets, so that reorganizing editor layouts is fluid and intuitive.
6. As a user restarting the application, I want my window geometry, split pane ratios, active tabs, and sidebar states to restore exactly as I left them, so that I resume work without manual reconfiguration.
7. As a mobile or tablet user, I want the workbench sidebars and inspectors to collapse into modal navigation drawers and bottom sheets, so that the application adapts comfortably to touch screens.
8. As a tablet user with a hardware keyboard, I want all desktop keyboard shortcuts to remain fully operational, so that my typing productivity is unaffected by the mobile form factor.
9. As a power user, I want to toggle the primary sidebar with `Cmd+B` / `Ctrl+B` and the secondary inspector with `Cmd+Option+B` / `Ctrl+Alt+B`, so that I can switch instantly between full-screen writing and structural inspection.
10. As a writer working late at night, I want to switch between dark and light themes with consistent contrast and accessible color palettes, so that I minimize eye strain during long writing sessions.

### Document Tree Navigation & Hierarchy Management
11. As a researcher with thousands of nested documents across multiple Roots, I want the sidebar tree to render smoothly with virtualized scrolling, so that navigation remains lag-free regardless of repository size.
12. As a user navigating deep folder structures, I want subtle vertical indentation guidelines connecting sibling items to their parent folder, so that I maintain visual orientation in complex hierarchies.
13. As an organizer rearranging folders, I want to drag and drop items into preceding, inside, or succeeding positions with unambiguous visual feedback, so that moving notes is precise and error-free.
14. As an author attempting to drag a parent folder into one of its own subfolders, I want the interface to immediately show a forbidden drop cursor with an error tooltip, so that invalid circular moves are blocked before executing.
15. As a collaborator organizing cross-root materials, I want dragging a document to another Root to default to moving the document, while holding Option/Alt creates a non-canonical DocAlias, so that cross-root categorization is flexible.
16. As a reader browsing the tree, I want distinct visual icons for Folders, canonical DocRefs, and non-canonical DocAliases, so that I immediately recognize the nature of each item.
17. As an author navigating to a DocAlias whose target document was deleted by a peer, I want the alias to display a clear broken-link badge with repair options rather than crashing, so that my workspace remains stable.
18. As a commuter preparing to work offline, I want to pin specific Folders or Roots for guaranteed offline replication, with solid pin glyphs on roots and inherited indicators on children, so that I have absolute confidence my notes are cached locally.
19. As a team member collaborating in a Shared Root, I want to see role badges (Owner, Editor, Viewer) next to the Root header, so that I am always aware of my permissions in each workspace.
20. As an author organizing files, I want to press `F2` to rename any tree item with an inline text field that auto-selects the file name excluding the extension, so that renaming is swift and seamless.
21. As a keyboard-centric user, I want full arrow key navigation across the tree with expand/collapse, multi-selection, and clipboard cut/copy/paste, so that I can reorganize my entire hierarchy without touching a mouse.

### Collaborative Rich-Text Authoring & Formatting
22. As an author writing long manuscripts, I want typing and cursor movements to feel instantaneous and fluid, so that the editor never lags or drops frames during rapid keystrokes.
23. As a collaborative writer typing in the same paragraph as a peer, I want our simultaneous keystrokes to merge smoothly without character interleaving, so that collaborative authoring is dependable.
24. As a multilingual writer typing in Japanese, Chinese, or using accented dead keys, I want uncommitted IME composition strokes to remain buffered locally, so that intermediate phonetic candidates do not flood the network or corrupt peer text.
25. As a writer selecting text, I want a floating formatting toolbar to appear near my selection, so that I can toggle bold, italic, code, or links with a single click.
26. As a power user, I want standard keyboard accelerators (`Cmd+B`, `Cmd+I`, `Cmd+K`, `Cmd+Option+1..6`) to apply formatting instantly, so that I can style text without breaking my typing flow.
27. As a Markdown enthusiast, I want typing `# `, `- `, `1. `, `> `, or ```` ``` ```` at the start of a line to automatically convert the block to a heading, list, or quote, so that I can format documents at the speed of thought.
28. As an author who triggered a Markdown transform by mistake, I want pressing Backspace immediately after the transform to revert it to literal syntax, so that input transforms never get in my way.
29. As a writer structuring a document, I want typing `/` at the beginning of a block to open a fuzzy-searchable slash command menu, so that I can insert callouts, tables, code blocks, or dividers effortlessly.
30. As a collaborative author typing at the end of a formatted bold span, I want newly typed characters to inherit the bold style, so that styling continues naturally.
31. As an author pressing `Cmd+Z` / `Ctrl+Z`, I want undo to revert only my own recent keystroke bursts while leaving my co-author's concurrent additions intact, so that collaborative undo is non-destructive.

### Linked Data Semantic Annotations & Quad Inspection
32. As a semantic graph researcher, I want to annotate text with Linked Data concepts (`{=IRI}`, `{+IRI ?pred}`, `{.Class}`) rendered as subtle, colored semantic pills, so that rich semantic assertions blend aesthetically with prose.
33. As an author typing text immediately after a Linked Data semantic pill, I want newly typed characters to remain outside the entity span, so that my graph assertions are not accidentally polluted.
34. As a knowledge curator, I want to click an annotated semantic pill to open an inspector popover showing its full IRI, ontology class, and emitted RDF quads, so that I can verify and refine semantic data interactively.
35. As a researcher editing text, I want deleting all characters inside an annotated semantic entity to automatically tombstone the carrier and emit zero RDF quads, so that phantom graph assertions never pollute search results.

### Collaborative Presence & Multi-Peer Awareness
36. As a team member editing a shared document, I want to see my collaborators' remote cursors and selection ranges in distinct, accessible colors, so that I know where co-authors are working in real time.
37. As a collaborative author, I want remote carets to glide smoothly between text positions using spring physics rather than jumping abruptly, so that remote movement feels natural and non-distracting.
38. As a focused writer, I want collaborator name tags to automatically collapse into small flags after a few seconds of inactivity, so that my text is never obscured while reading.
39. As a reader in a collaborative document, I want to see participant avatars in the document header with connection halos and live ping latencies, so that I know who is actively viewing the document.
40. As an editor reviewing changes with a teammate, I want to click a collaborator's avatar to smoothly jump my viewport to their active block, so that we can coordinate quickly during reviews.
41. As a student following a presenter during a live walkthrough, I want to double-click their avatar to lock my viewport to their active scroll location ("Follow Mode"), so that I stay synchronized with their presentation.
42. As an observer in Follow Mode, I want scrolling or typing independently to softly disengage Follow Mode without modal prompts, so that I can explore freely whenever needed.
43. As a writer who needs deep focus, I want to toggle presence density from full awareness to subtle gutter indicators or distraction-free mode, so that I eliminate visual distraction when drafting complex arguments.
44. As a privacy-conscious reviewer, I want to enable Incognito Reading mode to read documents without broadcasting my cursor position to peers, so that I can review notes quietly.
45. As a collaborator when a peer closes their tab, I want their cursor to disappear immediately without lingering as a ghost caret, so that presence states are always truthful.

### Omnisearch, Backlinks & Navigation History
46: As a researcher looking for information across thousands of notes, I want to press `Cmd+P` / `Cmd+K` to open the Omnibar and get sub-millisecond search results as I type, so that searching never interrupts my workflow.
47. As a user searching with the Omnibar, I want results ranked by composite relevance combining title matches, full-text BM25 scores, recent visits, and pinned offline status, so that the most valuable notes appear first.
48. As an organizer navigating specific folder structures, I want to prefix my search with `@` or a path alias to restrict results to a specific Root or Folder, so that I can narrow down large collections quickly.
49. As a power user, I want to type `>` in the Omnibar to execute workbench commands (split panes, toggle theme, trigger anti-entropy sync), so that I can operate the entire app from the keyboard.
50. As a researcher clicking a cross-document deep link (`<docid>#<fragment>`), I want the target document to open and smoothly scroll to the exact paragraph, heading, or entity with a brief highlight pulse, so that I gain immediate spatial context.
51. As an author citing a note, I want one-click actions to copy immutable Canonical URLs (`lava:doc:<docId>`) or human-friendly Path Aliases (`lava:<userId>/<root>/<path>`), so that I can share resilient references.
52. As a knowledge builder inspecting a note, I want a secondary inspector sidebar displaying all incoming backlinks, outgoing references, and semantic assertions grouped by predicate, so that I discover associative connections across my knowledge base.
53. As a writer reviewing unlinked text mentions of other document titles, I want one-click actions to convert mentions into canonical links or semantic entities, so that I can interlink my notes with minimal effort.
54. As a user navigating between multiple documents, I want `Cmd+[` / `Ctrl+[` (Back) and `Cmd+]` / `Ctrl+]` (Forward) to retrace my navigation history while coalescing minor scroll movements, so that history backtracking is predictable and clean.
55. As an author scrolling through a long document, I want the header breadcrumb to dynamically update with the current section heading, and clicking breadcrumb segments to show dropdowns of sibling notes, so that hierarchical navigation is always one click away.

### Identity, Pairing & Access Control Workflows
56. As a user setting up Lava on a new laptop or phone, I want to pair it with my primary device by scanning a temporary Pairing QR code displaying an active countdown timer, so that enrollment is fast, secure, and authenticated without typing private keys.
57. As a user pairing a device without a working camera, I want to enter an 8-character Short Authentication Code (SAS) displayed on the new device, so that pairing succeeds on any hardware.
58. As a user authorizing a new device from my primary machine, I want to see the incoming device fingerprint, verify the SAS match, assign a friendly device name, and authorize it with one click, so that access is delegated safely without exposing my master identity key.
59. As a user who lost a phone, I want to open Settings on my laptop and revoke the lost device with a single click, so that the revoked device is immediately barred from future updates.
60. As a collaborator connecting with a colleague, I want to exchange contact cards via QR code or invite link and view verified public key fingerprints in my Peer Keyring, so that we establish mutual trust without centralized directories.
61. As a project owner sharing a Root with a team, I want to open the Share Root dialog, add collaborator identities, and assign roles (Owner, Editor, Viewer), so that access boundaries are transparent and strictly enforced.
62. As a project owner revoking an ex-member's access to a Shared Root, I want the system to explain in plain language that a fresh security key is generated and future edits are blocked while past synced notes remain, so that forward secrecy is completely clear without confusing jargon.
63. As a user experiencing synchronization lag, I want to open the Network Diagnostics drawer from the status bar to inspect connected peers, transport mode (Direct P2P vs Relay), round-trip ping latency, and sync channel metrics, so that network health is completely transparent.
64. As a user troubleshooting a corrupted search index, I want a one-click "Rebuild Derived Projections" button in the diagnostics drawer to reconstruct all SQLite indices from authoritative CRDT snapshots, so that my search capabilities self-heal automatically.

## Implementation Decisions

### 1. Modules Modified and Architectural Boundaries
- **`app/shared`**: Contains all platform-agnostic Compose Multiplatform UI components, Circuit Presenters, `UiState` models, `UiEvent` sealed hierarchies, and the unified `LavaTheme` design token system.
- **`app/desktopApp`**: Implements the desktop JVM application entry point, integrating JetBrains Jewel (`IntUiTheme`), native OS window title bar styling (`TitleBar`), multi-window desktop window management, and desktop-specific keyboard accelerators.
- **`app/androidApp`**, **`app/iosApp`**, **`app/webApp`**: Platform-specific entry points wrapping `app/shared` composables within adaptive mobile and web shells.
- **`core`**: Contains the Domain Repository layer (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`, `AccessRepository`, `NetworkRepository`) and the reference-counted `DocumentSessionManager`, encapsulating all background dispatching, CRDT store mutations, cryptographic signing, and SQLite SQLDelight queries.

### 2. Circuit Presentation Architecture & Unidirectional Data Flow (UDF)
- **Separation of Concerns**: Strictly enforces Circuit multiplatform contracts across all screens:
  - **`Screen`**: Immutable, serializable routing value models (e.g. `DocumentEditorScreen(rootId, docId, initialFragment)`).
  - **`UiState`**: Immutable state data classes exposing read-only UI models and a single typed `eventSink: (UiEvent) -> Unit` lambda.
  - **`Presenter`**: Composable `present()` functions that collect repository `StateFlow` streams via lifecycle-aware collectors and dispatch UI events to coroutines.
  - **`Ui`**: Pure, side-effect-free composable functions that recompose strictly upon `UiState` value changes.
- **Domain Repository Isolation**: Presenters never access Kuilt CRDT stores (`Room`, `Quilter`, `Fugue`, `MovableTree`) directly. Repositories manage background threading (`Dispatchers.Default` / `Dispatchers.IO`), Lamport clocks, cryptographic operations, and transactional batching, ensuring the Compose main UI thread remains strictly free of blocking work.

### 3. Tiered State Ingestion & Coalescing Pipeline
- **Ephemeral Presence Path**: High-frequency remote cursor and selection updates from Kuilt's `PresenceChannel` (`EphemeralMap`) are frame-paced to 16ms (60fps vsync windows), rendering in an isolated `PresenceOverlay` canvas to eliminate text recomposition.
- **Authoritative CRDT Path**: Document sequence mutations emit immutable snapshot flows on background dispatchers, ensuring typing and remote synchronization merge without blocking the UI.
- **Secondary Projection Path**: Reactive SQLite queries (FTS5 search, Quad Store backlinks, tree metadata) via SQLDelight `asFlow()` are debounced (50ms for search keystrokes, 150ms for background projections) to prevent disk write-lock contention.

### 4. Reference-Counted Multi-Window Document Scoping
- **Centralized `DocumentSessionManager`**: Multiple desktop tabs, split panes, or separate detached `ComposeWindow` instances viewing the same `DocId` share a single underlying `DocumentSession` (single CRDT instance and sync channel subscription).
- **Graceful Cache Eviction**: When the last tab viewing a document is closed, a 30-second graceful eviction timer runs before disposing of the session and releasing the network channel, eliminating reconnection and reload churn during frequent tab switching.

### 5. Desktop-First Workbench Shell & JetBrains Jewel Integration
- **Five-Zone Anatomy**:
  - Integrated Title Bar (36dp): Blends OS window controls, root breadcrumbs, Quick Switcher omnibar trigger, and real-time sync badge.
  - Activity Bar Navigation Rail (48dp): Leading vertical rail for switching between Tree Explorer, Search, Keyring/Sharing, Backlinks, and Settings.
  - Primary Resizable Sidebar (240–480dp): Dockable tool window for tree navigation and search with draggable splitter handle and `Cmd+B` toggle.
  - Central Split Editor Grid: Dynamic Binary Space Partitioning (BSP) tree (`PaneNode.Split`, `PaneNode.Leaf`) supporting arbitrary splits, multi-tab stacks, pinned tabs, and drag-and-drop quadrant docking.
  - Secondary Collapsible Inspector (260–380dp): Trailing panel for document properties, RDF quad assertions, outline, and collaborator rosters.
  - Bottom Status Bar (24dp): Utility strip displaying connection mode, collaborator count, Lamport epoch, cursor offset, and word count.
- **Design Token Layer (`LavaTheme`)**: Unified semantic tokens for colors, typography scales, and spacing. Maps 1:1 to Jewel's `IntUiTheme` on Desktop JVM and to Compose Foundation primitives on Android, iOS, and Web.
- **Workspace Geometry Persistence**: Debounced (500ms) serialization of window bounds, splitter ratios, and tab hierarchies to local storage, restored automatically upon startup.

### 6. Virtualized Multi-Root Tree Navigator
- **Flattened Linear Projection**: `TreePresenter` transforms active `MovableTree` CRDTs and companion `LWWMap` registries into a linearized `ImmutableList<TreeItemRow>` consumed by `LazyColumn` / Jewel `Tree`. Only nodes whose ancestors are expanded are projected, ensuring constant-time layout measurements and 60fps scrolling.
- **Visual Nesting Guidelines**: 16dp horizontal indentation per depth level with subtle 1dp vertical guideline strokes connecting siblings to their parent folder.
- **Direct Manipulation Drag & Drop**: Three-zone vertical hit testing (Above 0–25%, Into 25–75% with 500ms hover auto-expand, Below 75–100%).
- **Synchronous Cycle Prevention**: Client-side ancestor path traversal synchronously intercepts attempts to drag a folder into its own subtree, displaying a forbidden cursor, red error border, and tooltip (`"Circular move prevented"`).
- **Semantic Differentiation & Broken Alias Resilience**: Distinct visual glyphs for Folders, DocRefs, and DocAliases. Broken aliases display an amber broken-link badge (`🔗⚠️`), strikethrough styling, and repair actions without crashing.

### 7. Virtualized Block-Segmented Collaborative Rich-Text Editor
- **Structural Block Decomposition**: Documents are segmented into discrete block composables (Paragraph, Heading, ListItem, CodeBlock, Blockquote, Callout, Table) rendered within a virtualized `LazyColumn`.
- **Incremental Block Invalidation**: Each block caches its `TextLayoutResult`. Keystrokes or remote peer updates invalidate only the affected block ($O(1)$ layout calculation), preventing full-document recomposition.
- **Dual-Coordinate Caret Translation**: Synchronous bidirectional mapping between Unicode Caret Index ($U$) and internal CRDT Entity Index ($E$) via `unicodeToEntity(u, bias)` and `entityToUnicode(e)`.
- **Peritext Boundary Expansion**: Formatting styles expand (`ExpandBehavior.Both` / `After`), while Linked Data semantic annotations enforce strict `ExpandBehavior.None`, forcing caret insertions at trailing boundaries outside the anchor end.
- **Local IME Composition Buffering**: Uncommitted IME phonetic candidates and dead-key states are buffered locally in transient Compose UI state with composition underlines. Zero intermediate CRDT operations are broadcast until candidate confirmation (`CommitText`), which dispatches an atomic insertion batch.
- **Multi-Modal Formatting & Commands**: Floating selection bubble (150ms debounce after selection), zero-latency keyboard shortcuts (`Cmd+B`, `Cmd+I`, `Cmd+K`), Markdown inline auto-transforms with immediate Backspace reversion, and interactive `/` slash command popup.
- **Linked Data (MD-LD) Annotation UX**: Semantic pills (Purple Subject `{=IRI}`, Blue Predicate `{+IRI ?pred}`, Green Class `{.Class}`) with interactive popover quad inspectors. Empty entity carriers tombstone automatically to emit zero RDF quads.

### 8. Frame-Paced Collaborative Presence & Multi-Peer Awareness
- **Deterministic 12-Slot Perceptual Palette**: Collaborator colors derive deterministically from `PeerId` hashes mapped to an accessible 12-slot Oklab color space with calibrated luminance and saturation, ensuring WCAG 3:1 contrast across light and dark themes.
- **Spring-Interpolated Caret & Overlay**: Remote carets render as a 2dp vertical bar with a 4dp anchor flag within an isolated `PresenceOverlay` canvas layer above text blocks. Caret movements glide via damped physics spring interpolation (`stiffness = Spring.StiffnessMediumLow, dampingRatio = 1.0f`), while jumps >500dp cross-fade over 150ms.
- **Auto-Collapsing Name Badges**: Collaborator name tags appear upon typing or cursor leaping, smoothly collapsing to a 4dp flag after 2.5 seconds of inactivity and re-expanding on hover.
- **Four-State Presence Lifecycle**:
  - `Active`: Full opacity (100%).
  - `Idle`: Dimmed to 40% opacity after 10s inactivity.
  - `Away`: Dimmed to 15% opacity after 60s window blur.
  - `Disconnected`: 500ms alpha fade-out upon TTL expiry (3s active / 45s idle). Tab closures send an immediate `Leave` frame for 0ms instant departure.
- **Collaborative Header Roster & Navigation Modes**: Document toolbar hosts up to 4 circular participant avatars with activity halos and an overflow counter. Single-clicking triggers "Jump to Collaborator"; double-clicking engages continuous "Follow Collaborator" viewport locking with seamless soft-detachment upon local interaction.
- **Cognitive Density Controls**: Three user-selectable awareness modes: *Full Awareness* (default), *Subtle Gutter Indicators* (colored margin pips), and *Distraction-Free Focus Mode* (in-canvas presence suppressed, participant counts preserved in status bar). Supports Incognito Reading mode for silent observation.

### 9. Omnisearch, Backlinks Inspector & Semantic Navigation
- **Circuit-Driven Omnibar**: Centered modal dialog (`Cmd+P` / `Cmd+K`) mediated by `SearchRepository` with 50ms keystroke debounce, executing composite searches over `fts_documents` (FTS5 full-text), `tree_nodes` (prefix title), and path aliases (`@`).
- **Utility-Calibrated Ranking Algorithm**: Combines title prefix (+1000), word-boundary match (+500), path alias match (+300), normalized BM25 score (0–300), exponential recency decay ($\tau = 7\text{ days}$, up to +200), and Pinned Node boost (+150).
- **Deterministic 3-Tier Fragment Deep-Linking**: Sub-document links (`<docid>#<fragment>`) resolve in strict priority:
  1. Linked Data Entity IRIs & Anchors (`#=IRI` or local `#=entity-id`).
  2. CommonMark Heading Slugs (`#heading-slug`) with numeric disambiguation.
  3. CRDT Span / Fugue Anchor Identifiers (`#a:peerId-seq`).
- **Target Attention Pulse**: Viewport smoothly scrolls to the resolved block with an accent highlight pulse (300ms fade-in, 1200ms hold, 500ms fade-out).
- **Secondary Backlinks & Linked Data Inspector**: Right-hand panel querying `ld_quads` and `fts_documents`, organized into Incoming References (backlinks with block snippets), Outgoing References, Semantic Assertions by Predicate (`?pred`), and Unlinked Mentions with one-click conversion to canonical links or semantic entities.
- **Coalesced Navigation History**: In-memory `backStack` and `forwardStack` (`Cmd+[` / `Cmd+]`) coalescing scrolls within 10 seconds or 3 adjacent blocks into single navigation points, paired with interactive header breadcrumbs.

### 10. Cryptographic Identity, Device Pairing & Access Control
- **Two-Device Ephemeral Pairing Handshake**:
  - *New Device (Host)*: Generates ephemeral keypair, opens local subnet rendezvous listener, and displays compact Base64URL Pairing QR with a 180-second circular countdown timer, animated liveness sweep, and 8-character Short Authentication Code (`SAS Code`) fallback.
  - *Existing Device (Scanner)*: Camera viewfinder overlay with torch and manual SAS tabs, prompts for device name and fingerprint confirmation, and completes authorization with single-click `DeviceCertificate` signing without exposing the User Master Identity private key.
- **Peer Keyring Contact Management**: Contact directory listing trusted collaborators with visual identicon hashes, local aliases, and formatted 16-character hexadecimal fingerprints (`XXXX-XXXX-XXXX-XXXX`), supporting contact QR scanning and invite URIs.
- **Root Access Policy & Sharing Dialog**: Scoped strictly to the Root, managing members and roles (Owner, Editor, Viewer). Revoking a collaborator triggers a jargon-free confirmation explaining forward secrecy, ratchets the Key Epoch, re-encapsulates Encrypted Key Boxes for remaining members, and updates the access policy CRDT asynchronously.
- **Live Sync Room Diagnostics Drawer**: Accessible slide-out panel from the status bar showing connected peers, transport medium (Direct P2P vs Relay), round-trip ping latencies (RTT in ms), and per-channel replication metrics, with non-destructive "Force Anti-Entropy Resync" and "Rebuild Derived Projections" self-healing actions.

## Testing Decisions

### 1. What Makes a Good Test
Tests in Lava must verify observable external behavior and state transitions rather than implementation details:
- **Presenter State Flow Assertions**: Tests must verify that given a sequence of UI events, the Circuit Presenter emits the expected immutable `UiState` models and triggers appropriate domain repository mutations.
- **No Mocking of Data Structures**: Use real in-memory implementations or lightweight repository fakes rather than brittle mocking frameworks.
- **Empirical Multi-Peer Convergence**: Collaborative presence, editor caret mapping, and tree projections must be tested with simulated concurrent multi-peer interactions over virtual in-memory transports.
- **Persistence & Crash Recovery Invariants**: Ensure that workspace layout geometry, tree expansion sets, and editor sessions restore faithfully across process restart simulations.

### 2. Modules Tested
- **`app/shared`**: Unit and component tests for Circuit Presenters (`WorkbenchPresenter`, `TreePresenter`, `DocumentEditorPresenter`, `PresencePresenter`, `OmnibarPresenter`, `BacklinksPresenter`, `DevicePairingPresenter`, `ShareRootPresenter`, `NetworkDiagnosticsPresenter`), dual-coordinate caret translators, and Peritext boundary expansion rules.
- **`core`**: Integration tests for domain repositories (`DocumentRepository`, `TreeRepository`, `IdentityRepository`, `SearchRepository`, `AccessRepository`, `NetworkRepository`) and `DocumentSessionManager` reference-counting semantics.

### 3. Testing Seams & Prior Art
The primary testing seam is established at the **Circuit Presenter Boundary**:
- **Primary Seam (Circuit Presenter Level)**: Presenters are tested natively as pure coroutine state transformers using TestBalloon and Molecule / Turbine flows. This allows comprehensive verification of UI logic, event handling, debouncing, and state coalescing without spinning up graphical UI display surfaces.
- **Secondary Seam (Compose Multiplatform Component Level)**: Targeted Compose UI tests verify rendering, focus management, drag-and-drop hit testing, and keyboard navigation.
- **Multi-Peer Virtual Transport Seam**: Collaborative editor and presence interactions are tested across multiple virtual presenter instances connected via in-memory virtual Kuilt room channels.
- **Prior Art**: Follows existing TestBalloon DSL conventions and testing patterns established in `core` and `kuilt-ext-*` modules (as documented in `docs/agents/testing.md`).

## Out of Scope

The following capabilities are explicitly excluded from the current UI specification:
1. **Centralized Cloud Account Logins & SaaS Billing**: Lava is strictly local-first and peer-to-peer; no web account login screens, SaaS subscription paywalls, or centralized user registries are supported.
2. **Proprietary Hosted Relay Infrastructure**: All P2P synchronization and diagnostics rely on open Kuilt protocols without proprietary hosted relay dashboards.
3. **Canvas / Infinite Whiteboard Visual Editor (`lava:type:canvas`)**: Visual diagramming and spatial whiteboard editors will be specified in a dedicated follow-up effort.
4. **Local Vector Embedding Models & ML Semantic Ranking**: Automated local neural embedding generation and semantic vector search UI components are deferred to future search enhancements.
5. **Interactive Force-Directed Graph Visualization**: A full-screen 2D/3D force-directed graph view of the Quad Store will be addressed in a separate knowledge graph effort.
6. **Mobile Home-Screen Widgets & Watch Companions**: Scope is focused exclusively on the core multiplatform application workbench across Desktop, Tablet/Mobile, and Web.
7. **Audio Recording, Live Speech-to-Text Transcription & Media Streaming**: Rich audio/video recording and streaming cache indicators are excluded.

## Further Notes

- **Frame Budget & Performance Invariants**: All UI interactions (keystrokes, caret spring animations, tree drag-and-drop hover updates) must complete within a 16ms frame budget (60fps). Expensive operations (CRDT sequence indexing, SQLite queries, cryptographic signing) must execute off the main thread on `Dispatchers.Default` or `Dispatchers.IO`.
- **Accessibility & Contrast**: All colors in `LavaTheme` and `CollaboratorPalette` conform to WCAG 2.1 AA standards (minimum 3:1 contrast ratio for UI components and 4.5:1 for body text) across both dark and light display modes.
- **Keyboard-First Workflow**: Every user action supported via mouse or touch must have a first-class keyboard shortcut or Omnibar command alternative to maximize knowledge-worker velocity.
