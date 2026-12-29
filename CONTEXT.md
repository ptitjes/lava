# Lava Domain Context

Lava is a local-first, peer-to-peer knowledge and document collaboration system combining CRDT-driven rich-text editing, hierarchical document tree organization, and Linked Data semantic graph projections.

## Language

**Root**:
A top-level organizational and peer-to-peer replication boundary containing a single `MovableTree` CRDT hierarchy and its companion node metadata registry.
_Avoid_: Workspace, vault, repository

**Tree Node**:
A structural position within a Root's hierarchy, representing either an interior Folder, a leaf DocRef, or a secondary DocAlias.
_Avoid_: File, directory entry, vertex

**Folder**:
An interior Tree Node that contains other Tree Nodes and defines hierarchical categorization.
_Avoid_: Directory, collection, category

**DocRef**:
A leaf Tree Node referencing a distinct Document by its immutable DocId and DocTypeId without embedding the document's content.
_Avoid_: File leaf, document pointer, item

**DocAlias**:
A non-canonical leaf Tree Node referencing an existing Document located elsewhere, preserving single-parent tree invariants without DAG cycles.
_Avoid_: Symlink, shortcut, soft link

**Document**:
A reactive, undo-managed collaborative sequence entity (`Document<S, R, E>`) wrapping a `Quilted` sequence CRDT (`TextCrdt` or `RichTextCrdt<Block, Span>`), maintaining an in-memory augmented B-tree Rope (`R`) for $O(\log N)$ coordinate and block/span queries, and exposing `StateFlow<S>` state, `StateFlow<R>` (`Flow<R>`) rope snapshots, `SharedFlow<Patch<S>>` delta patches, and transactional `edit { ... }` mutations via `E` (`TextEditor` or `RichTextEditor<Block, Span>`).
_Avoid_: DocumentSequence, text buffer, file content

**Rope (`BlockRope` / `TextRope` / `RichTextRope`)**:
An in-memory, non-persisted, persistent (path-copied) augmented B-tree over a document's `UndoableFugue` sequence—tracking both visible items and zero-weight tombstones/markers—that translates in $O(\log N)$ between `Entity Index`, `Unicode Caret Index`, `Position` `(line, column)` coordinates, `BlockRange`s, and `SpanRange`s without maintaining a duplicate `activeSequence` CRDT or requiring `Quilted` bounds on `Block`/`Span` at the rope/editor interface layer.
_Avoid_: Persisted tree, string buffer, character array

**Position**:
A first-class 0-based `(line, column)` coordinate pair used alongside character `index: Int` across `BlockRope`, `TextEditor`, and `RichTextEditor` for line-and-column queries and overloaded editing operations.
_Avoid_: LineColumn, CursorPoint, RowCol

**TextEditor / RichTextEditor**:
The scoped, transactional editing receiver exposed by `Document.edit { ... }` (`Text.edit` / `RichText.edit`) that translates high-level `index: Int`, `position: Position`, `BlockId`, and `SpanId` mutations into topological CRDT operations, updates the Rope incrementally, and records a single coalesced `UndoGroup` and `Patch`.
_Avoid_: TextBuffer, TextMutator, raw CRDT mutator

**BlockId**:
The stable identifier of a document block: in plain `Text`, the `FugueId` of the block's leading `\n` delimiter (or `FugueId.HEAD` for the first block); in `RichText`, the `FugueId` of the block's leading `BlockBreak` delimiter (or `BlockId.HEAD` for the first block) keying the block's attributes in `AttributeMap<BlockId, Block>`.
_Avoid_: Line number, paragraph index, block UUID

**BlockBreak**:
A single `RichTextItem.BlockBreak` entity in `RichTextCrdt<Block, Span>` representing a block-splitting `\n` character (with visible character `'\n'` and `openedBlockId = BlockId(id)`), distinguishing block boundaries from intra-block `RichTextItem.Text('\n')` line breaks without requiring a separate zero-length marker entity.
_Avoid_: BlockMarker, block tag, paragraph container, trailing newline format

**WrapperId**:
An equivalence-class identifier carried by each `BlockWrapper` entry (`Blockquote`, `Callout`, `ListItem`) in a block's ancestor wrapper stack, where contiguous blocks sharing the same `WrapperId` at depth $d$ belong to the same container instance without foreign-key pointer dependencies.
_Avoid_: Parent pointer, list node ID, container foreign key

**DocId**:
The globally unique, immutable identifier for a Document, serving as its permanent link target across reorganizations.
_Avoid_: Document UUID, doc key

**DocTypeId**:
The semantic URN specifying a Document's data model and compatible editor plugins (e.g., `lava:type:markdown-ld`, `lava:type:canvas`).
_Avoid_: File extension, MIME type, doc kind

**Canonical URL**:
An immutable URI of the form `lava:doc:<docId>` that resolves deterministically to a document regardless of moves, renames, or path adjustments.
_Avoid_: File path, permanent link, doc locator

**Path Alias**:
A human-friendly, hierarchical URI of the form `lava:<personaId>/<root>/<path>` dynamically resolved against the active tree index.
_Avoid_: File URL, path link, slug

**Fragment**:
A sub-document target in `<docid>#<fragment>` resolved in deterministic priority order across Linked Data entity IRIs, heading slugs, or CRDT span anchor identifiers.
_Avoid_: Hash tag, sub-anchor, section ref

**Persona**:
A user's or agent's permanent cryptographic identity, identified by a `PersonaId` derived from its causal `PersonaGraph` of endorsed device keys rather than a single master private key.
_Avoid_: User Master Identity, account name, username, user UUID

**Agent Persona**:
A distinct `Persona` representing an AI assistant or automated tool acting on behalf of a human Persona under an explicit `Agent Delegation`.
_Avoid_: Bot user, service account, shadow key

**Agent Delegation**:
A one-hop, root-scoped cryptographic grant signed by a human Persona authorizing an `Agent Persona` to read or edit a specific Root within the delegating Persona's own `AccessRole` ceiling.
_Avoid_: API key, bot token, agent pass

**Ephemeral Room**:
A `Sync Room` joined under an in-memory, throwaway `ActAs.Ephemeral` persona with no durable storage and an unlinkable derived `PeerId`, used for device pairing sessions and ad-hoc throwaway sessions.
_Avoid_: Anonymous socket, temp channel, guest lobby

**Recovery Phrase**:
A 24-word mnemonic secret paired with a non-secret public `Inception` bundle (exportable offline or fetchable from a peer's `PersonaCache`) that derives a Persona's P-256 recovery key to endorse a replacement device.
_Avoid_: Backup password, master password, seed string

**Local Vault**:
The device-scoped, optionally encrypted on-disk persistence container holding the local Persona, Device Key, and replicated Roots and Documents—distinct from an individual Root.
_Avoid_: Root, workspace, account database

**Device Key**:
A physical device's local, non-exportable P-256 Persona device key (identified by a W3C `DidKey` and signing application payloads via domain-separated `signApp`/`verifyApp`), paired with a local non-exportable P-256 sealing key for `Encrypted Key Box` decryption.
_Avoid_: User key, session token, client secret

**DidKey**:
A W3C `did:key` (`did:key:zDn…`) identifier representing a physical device's P-256 `DeviceKey` in `kuilt-identity`, verified on every `Sync Room` `Member` and hashed (16-hex `SHA-256` prefix) to derive the device's compact CRDT `ReplicaId`.
_Avoid_: Device UUID, raw pubkey hex, peer token

**Device Seal Announcement**:
A device-signed attestation binding an active Persona device's `DidKey` to its per-device sealing public key and friendly display name.
_Avoid_: Device Certificate, API token, bearer token, auth header

**Device Registry**:
A replicated metadata projection over a Persona's active devices in its `PersonaGraph`, associating each valid device key with its friendly display name and `Device Seal Announcement`.
_Avoid_: Device list, active sessions, client table

**Peer Keyring**:
A replicated registry of trusted collaborator Personas and verified Contact Cards synchronized across a user's enrolled devices.
_Avoid_: User directory, contacts database, address book

**Contact Card**:
A portable, verifiable identity bundle for a Persona carrying its `PersonaId`, public `Inception` statement, display name, and optional rendezvous hint, exchanged via QR code or URI to add a collaborator to a `Peer Keyring`.
_Avoid_: Business card, user profile link, vCard, friend code

**Pairing QR**:
An ephemeral, high-utility QR code containing a short-lived rendezvous token and public key used to enroll secondary devices.
_Avoid_: Login barcode, auth code, sync link

**Sync Room**:
A Kuilt `SeamRoom` instance bound to either a Persona's paired personal devices (`lava:user:<personaId>`) or a specific Shared Root (`lava:root:<rootId>`), authenticating members by proven `PersonaId` under `HostAdmission`, converging symmetrically via priority-weighted `electLobby` with automatic re-election on host loss, and multiplexing entity-scoped `RoomChannel`s.
_Avoid_: Sync socket, collaboration session, network hub

**RoomAdmissionPolicy**:
The `HostAdmission` seam in `core-sync` controlling which newcomers a `Sync Room` host admits: matching the local `PersonaId` for `Personal Sync Room`s, and enforcing active `Root Access Policy` `PersonaId` membership plus persisted `RevocationList` checks for `Shared Root Sync Room`s.
_Avoid_: Auth filter, socket gatekeeper, room ACL

**Personal Sync Room**:
The shared `Sync Room` (`lava:user:<personaId>`) woven across all of a Persona's enrolled devices, multiplexing the User Channel (`lava:user:<personaId>`), per-root channels (`lava:root:<rootId>`), and per-document channels (`lava:doc:<docId>`) across all personal Roots.
_Avoid_: Account room, device hub, cloud sync socket

**Shared Root Sync Room**:
A dedicated `Sync Room` (`lava:root:<rootId>`) woven symmetrically by all collaborators whose `PersonaId` is authorized in the Root's `Root Access Policy` and holding the epoch-bound capability, isolating admission, transport bearer secrets (`roomKey`), and multiplexed root and document channels to that Root.
_Avoid_: Workspace room, host server room, folder session

**User Channel**:
An entity-scoped channel (`lava:user:<personaId>`) within a Personal Sync Room multiplexed via a `MuxSeam` into a personal root catalog sub-seam, a Persona graph sub-seam, a device metadata sub-seam, and a peer keyring sub-seam.
_Avoid_: Personal roots socket, account channel, device poll loop

**Personal Root Catalog**:
A replicated `LWWMap` registry of personal `RootManifest`s synchronized across a user's enrolled devices over the User Channel.
_Avoid_: Workspace list, root poll payload, folder index

**Root Channel**:
An entity-scoped channel (`lava:root:<rootId>`) within a Sync Room multiplexed via a `MuxSeam` into a structural tree sub-seam and an access policy sub-seam.
_Avoid_: Tree socket, root pipe, workspace stream

**Document Channel**:
An entity-scoped channel (`lava:doc:<docId>`) within a Sync Room multiplexed via a `MuxSeam` into a durable content sub-seam and an ephemeral presence sub-seam.
_Avoid_: Document socket, file stream, editor pipe

**Content Sub-Seam**:
A durable multiplexed sub-seam replicating `Document` mutations, `MovableTree` hierarchies, or `RootAccessPolicy` state via `Quilter` with causal stability and Merkle anti-entropy.
_Avoid_: Data stream, CRDT channel, sync pipe

**Presence Sub-Seam**:
An ephemeral, high-frequency multiplexed sub-seam within a Document Channel replicating volatile collaborator awareness (cursor positions, selection ranges, viewports) via `EphemeralMap`.
_Avoid_: Cursor socket, awareness channel, UI stream

**Pinned Node**:
A Folder or Root pinned by a user in the UI for quick access and navigation—unrelated to replication scope, since all documents sync automatically.
_Avoid_: Offline favorite, synced folder, downloaded item

**Shared Root**:
A Root explicitly configured with multi-peer access permissions and encrypted with a shared root content key.
_Avoid_: Shared folder, shared vault, collaborative workspace

**Root Access Policy**:
A root-level replicated access control declaration defining authorized Personas, their assigned roles (`Owner`, `Editor`, `Viewer`), member-published `Device Seal Announcement`s, and per-device `Encrypted Key Box`es.
_Avoid_: Permission list, ACL table, role config

**Root Content Key**:
A symmetric encryption key protecting all CRDT data streams and attachments within a specific Root.
_Avoid_: Workspace key, folder secret, document key

**Key Epoch**:
A monotonically increasing generation number for a Root Content Key, rotated upon collaborator revocation to guarantee forward secrecy for subsequent edits.
_Avoid_: Key version, ratchet stage, crypto generation

**Encrypted Key Box**:
A `kuilt-seal` P-256 `SealedBox` payload `(epoch, sealedBytes)` authenticated with `rootId` and `Key Epoch` in AAD, distributing the active `Root Content Key` to an authorized collaborator device's per-device `SealPublicKey`.
_Avoid_: Key envelope, secret locker, crypto payload

**Durable Store**:
The crash-safe local key-to-bytes storage layer (`kuilt-store`) providing atomic, non-volatile persistence for authoritative CRDT snapshots, root keys, and device identities.
_Avoid_: Document database, app storage, local cache

**Derived Projection**:
A secondary, non-authoritative relational or search index (maintained in SQLite via `LavaDatabase`) continuously reconstructed from authoritative CRDT streams.
_Avoid_: Source of truth, persistent state, master record

**Projection Pipeline**:
An asynchronous, backpressured event processing pipeline that subscribes reactively to Domain Store change flows, debounces CRDT mutations, and incrementally updates SQLite full-text, graph, and tree watermark indices.
_Avoid_: Background sync, batch exporter, indexing script

**FTS Index**:
A SQLite FTS5 full-text virtual table maintaining tokenized, BM25-ranked prose representations of documents for instant search and snippet generation.
_Avoid_: Search cache, text dump, keyword catalog

**Quad Store**:
A local relational SQLite table indexing Linked Data subjects, predicates, objects, and graph identifiers extracted from MD-LD value carriers or anchors.
_Avoid_: Graph database, RDF file, triple cache

**Projection Watermark**:
A deterministic causal tracking record storing the highest Lamport timestamp and state hash projected for an entity, preventing duplicate or out-of-order re-indexing.
_Avoid_: Sync cursor, database timestamp, checkpoint flag

**Inverse Operation**:
A forward-moving CRDT mutation synthesized upon undo/redo that inverts the causal effect of a specific past local operation without rolling back document state.
_Avoid_: Rollback op, reverse patch, undo delta

**Undo Group**:
A transactional batch of coalesced local editing operations and their corresponding inverse operations reverted atomically as a single user-facing undo step.
_Avoid_: Undo item, edit batch, keystroke group

**Local Undo Scope**:
The default collaborative undo boundary restricting `Cmd+Z` / `Ctrl+Z` to invert exclusively the active peer's local edits without disrupting concurrent peer contributions.
_Avoid_: Global undo, workspace rollback, shared undo

**Anchor Tombstone**:
A non-destructive deletion marker applied to a zero-length `Anchor` token, revoking its formatting or semantic annotations while preserving surrounding text topology.
_Avoid_: Deleted span, removed mark, style purge

**Deleting Peers Set**:
A set of peer identifiers recorded on a tombstoned Fugue element tracking all peers who concurrently deleted it, preventing premature revival on single-peer undo.
_Avoid_: Tombstone flag, delete bit, visibility counter

**Dual-CRDT Model**:
An architectural pattern where a sequence CRDT (`Fugue`) governs anchor topology and text boundaries while the anchor payload itself resolves concurrent attribute mutations via its own CRDT merge mechanics.
_Avoid_: Monolithic CRDT, nested document, flat attributes

**Block / Span Payload**:
The domain-agnostic `Quilted` attribute CRDT data structures (`Block : Quilted<Block>` and `Span : Quilted<Span>`) associated with `BlockId` markers and paired `SpanId` anchors in `RichTextCrdt<Block, Span>`.
_Avoid_: Style string, tag map, format property

**Core Text Module (`core-text`)**:
The pure CRDT module (`io.github.ptitjes.lava.core.text`) providing `TextCrdt`, `RichTextCrdt<Block, Span>`, `UndoableFugue`, `Rope`-backed `Text` and `RichText<Block, Span>` documents, Peritext intent preservation, and collaborative undo/redo.
_Avoid_: Text engine, editor core, rich-text library

**Core Tree Module (`core-tree`)**:
The CRDT and projection module (`io.github.ptitjes.lava.core.tree` / `core.projection`) providing replicated hierarchical tree management wrapping `MovableTree` with companion node metadata, cycle-safe structural moves, and incremental SQLite/FTS5 projections.
_Avoid_: Folder manager, tree service, hierarchy library

**Core Identity Module (`core-identity`)**:
The cryptographic identity and access module (`io.github.ptitjes.lava.core.identity` / `core.access`) providing Kuilt P-256 `Persona` / `PersonaStore` management, 24-word P-256 recovery, `Device Seal Announcement`s, `Agent Delegation` verification, `kuilt-seal` key boxes, and decentralized access control.
_Avoid_: Auth module, crypto service, login manager

**Core Access Package (`core-identity`, `core.access`)**:
The CRDT access-control layer inside `core-identity` providing decentralized access control via replicated `Root Access Policy` CRDTs, per-device `kuilt-seal` P-256 `Encrypted Key Box`es, and lazy epoch ratchets.
_Avoid_: Permission manager, ACL module, authz service

**Domain Store**:
An authoritative local domain state and persistence module owning a single domain aggregate's CRDT lifecycle, reference-counted in-memory caching, atomic persistence to `DurableStore`, and reactive domain change events, with zero networking awareness.
_Avoid_: Domain Repository, UseCase, Interactor, Gateway, LavaEngine

**Replication Service**:
A seam-bound synchronization module that bridges a single Domain Store with a multiplexed transport sub-seam to exchange CRDT deltas and anti-entropy state across peers.
_Avoid_: SyncRepository, NetworkStore, ReplicatorManager

**Coordinator**:
An application-level orchestration module that subscribes to Domain Store events and manages cross-service workflows such as room lifecycle, seam multiplexing, and interactive device pairing.
_Avoid_: LavaEngine, SyncRepository, GodService, Interactor

**Document Session**:
An interactive editing handle over a leased `Document` instance from `DocumentStore`, binding local editor state and resolving collaborator `CaretAnchor`s against the document's `Rope`.
_Avoid_: Document controller, editor instance, document owner

**Frame-Paced Presence Flow**:
A conflated state flow for volatile collaborator presence updates aligned with display vsync (16ms) to prevent recomposition thrashing.
_Avoid_: Raw cursor stream, presence polling, unthrottled presence

**Workbench Shell**:
The coordinated, slot-based responsive user interface layout (Window Header, Activity Bar, Primary Sidebar, Central Editor Grid, Secondary Inspector, Status Bar) hosted via `WorkbenchShellHost` and coordinated by `WorkbenchWindowCoordinator`, providing high information density and keyboard-driven navigation.
_Avoid_: Application window, dashboard, main frame

**WorkbenchShellHost**:
The host-abstraction interface (`embedsTopBarInWindowContent`, `supportsNativeDetachedWindows`, `OverlayHost`) decoupling `WorkbenchUi` from platform window chrome and overlay presentation (`DesktopWorkbenchShellHost` with Nucleus `JewelDecoratedDialog` on Desktop JVM; `DefaultWorkbenchShellHost` elsewhere).
_Avoid_: Window wrapper, platform shell adapter

**WorkbenchWindowCoordinator**:
The `@SingleIn(AppScope::class)` coordinator owning `WorkbenchGeometry`, debounced `WorkbenchGeometryStorage` persistence, `ThemeMode`, `pendingDeepLinks` queuing, detached window lifecycle, and multi-window `DocumentLease` retention.
_Avoid_: Window manager, layout controller

**LavaUiKit**:
The multiplatform `expect`/`actual` UI primitive library (`LavaText`, `LavaButton`, `LavaTextField`, `LavaTextArea`, `LavaIconButton`, `LavaCheckbox`, `LavaSwitch`, `LavaSegmentedControl`, `LavaDropdownMenu`, `LavaActionSheet`, `LavaBackHandler`, `LavaDialog`, `LavaSurface`, etc.) in `ui-kit` (`io.github.ptitjes.lava.ui.kit`), backed by JetBrains Jewel and Nucleus on Desktop JVM and Material 3 / Foundation on other targets.
_Avoid_: Widget library, Material wrappers

**Action Sheet**:
A contextual action menu presenting item-scoped commands (such as Rename, Move, Pin, Share, or Delete) as a bottom sheet on touch platforms and as an anchored popup menu on pointer-driven desktop platforms.
_Avoid_: Context popup, mobile menu, overflow dialog

**Opened Documents Overview**:
A compact, non-destructive flat switcher listing all currently open document tabs across Editor Grid panes (with pinned, preview, and active status plus close/pin actions) without altering underlying split-pane geometry.
_Avoid_: Tab list, open files drawer, mobile tab bar

**Editor Grid**:
A dynamic binary space partitioning (BSP) pane container managing arbitrary horizontal and vertical splits, tab stacks, and docking zones for active document editors.
_Avoid_: Editor view, split container, tabs area

**Workbench Geometry**:
The serializable UI layout snapshot capturing the Editor Grid's pane split tree, tab stacks, sidebar and inspector widths, and detached window bounds.
_Avoid_: Workspace geometry, window layout config

**LavaTheme**:
A platform-agnostic design token system defining unified Islands Light/Dark color palettes, semantic typography, and spacing, mapped directly to JetBrains Jewel on Desktop JVM and Compose Foundation / Material 3 across other targets.
_Avoid_: UI styles, app skin, theme config

**Tree Item Row**:
A linearized projection model representing a single visible node in the sidebar tree navigator, carrying depth, expansion, pinning, and presence metadata.
_Avoid_: Tree node model, list entry, sidebar row

**Drop Zone**:
A segmented vertical hit-testing region (Above, Into, Below) on a tree row determining structural insertion intent during drag-and-drop operations.
_Avoid_: Drop target slot, drag area, insertion point

**Indentation Guide**:
A subtle vertical visual guideline rendered at column offsets connecting sibling tree nodes to their parent folder.
_Avoid_: Tree line, branch line, nesting border

**Expansion State**:
A persistent record tracking whether a folder or root node is currently expanded or collapsed in the tree navigator.
_Avoid_: Open state, toggle flag, fold status

**Unicode Caret Index**:
The user-visible character offset measuring caret and selection positions within rendered text, excluding zero-length control anchors.
_Avoid_: String offset, character index, text position

**Entity Index**:
The internal sequence CRDT coordinate measuring all underlying Fugue tree elements, including both text characters and zero-length anchors.
_Avoid_: CRDT index, token offset, tree position

**Caret Bias**:
The directional affiliation (`Left` or `Right`) resolving whether an insertion at an anchor boundary falls inside or outside the bounding anchor.
_Avoid_: Cursor affinity, gravity, side bias

**IME Composition Buffer**:
A local, transient editing buffer that holds uncommitted phonetic or dead-key keystrokes without emitting intermediate CRDT operations.
_Avoid_: Composing text, input buffer, IME state

**Floating Formatting Toolbar**:
A context-sensitive popup menu appearing above active text selections providing one-click formatting and semantic annotation controls.
_Avoid_: Selection bubble, format popup, floating menu

**Slash Command Palette**:
An interactive, caret-anchored popup menu triggered by typing `/` that offers fuzzy-searchable block insertion and conversion options.
_Avoid_: Block picker, slash menu, command popup

**Semantic Pill**:
A subtle, styled inline visual container representing an active Linked Data entity annotation or value carrier within prose.
_Avoid_: Entity badge, tag chip, LD bubble

**Presence Overlay**:
An isolated declarative canvas overlay rendered above text layout blocks that translates collaborator coordinates to on-screen carets and selection highlights without invalidating text measurements.
_Avoid_: Cursor layer, awareness canvas, presence view

**Follow Mode**:
A continuous viewport synchronization interaction that automatically animates and locks an observing collaborator's scroll position to a leader's active block.
_Avoid_: Screen share, spectator mode, co-scroll

**Presence Density Mode**:
A user-configurable visual density setting (Full Awareness, Subtle Gutter, Focus Mode) calibrating the prominence of in-editor collaborator presence cues.
_Avoid_: Distraction level, cursor filter, presence view type

**Collaborator Roster**:
A compact header toolbar cluster of circular participant avatars displaying active document co-authors, connection liveness halos, and ping latencies.
_Avoid_: User bar, peer list, who's here widget

**Short Authentication Code**:
An 8-character, grouped alphanumeric confirmation code derived from the ECDH shared secret after the ephemeral pairing handshake, visually compared out-of-band on both devices during the verification step before endorsing a new device.
_Avoid_: Verification pin, auth digits, pairing code

**Device Pairing Screen**:
The dedicated two-device, two-step interaction screen managing an `Ephemeral Room` pairing session: Step 1 transfers the Pairing QR or copyable `lava:pair?...` URI (via camera scan or clipboard paste) to establish the encrypted session; Step 2 displays the ECDH-derived Short Authentication Code for out-of-band visual comparison alongside one-click `PersonaGraph` device endorsement or mismatch cancellation.
_Avoid_: Enrollment wizard, pair view, device linker

**Contact Card**:
An exportable, self-contained cryptographic identity credential containing a Persona's `PersonaId`, compact `Inception` statement, default display alias, active `Device Seal Announcement`s, and network rendezvous hints, shared via QR code or `lava:user?...` URI.
_Avoid_: Business card, profile link, user barcode

**Sharing Dialog**:
A modal interface scoped to the `Root` managing collaborators, role assignments (`Owner`, `Editor`, `Viewer`), invite links, and Key Epoch rotation upon member revocation.
_Avoid_: Permission dialog, share modal, access manager

**Network Diagnostics Drawer**:
A slide-out telemetry panel displaying real-time `Sync Room` mesh topology, peer transport types (Direct P2P vs Relay), round-trip ping latencies, and self-healing resynchronization triggers.
_Avoid_: Network inspector, connection bar, sync status panel

**Key Epoch Rotation Dialog**:
A reassuring, jargon-free confirmation interface explaining forward secrecy in non-technical terms when revoking collaborator access to a Shared Root.
_Avoid_: Forward secrecy alert, key ratchet modal, crypto warning

**AppGraph**:
The root Metro compile-time dependency injection graph interface in `ui-app` (`io.github.ptitjes.lava.ui.app`), instantiated by platform graph builders (`JvmAppGraphs`, `AndroidAppGraphs`, `IosAppGraphs`, `WasmJsAppGraphs`) that supply platform `Loom`, `DurableStore`, `LavaDatabase`, and `DeviceKeyStore` bindings into `CoreGraph` (`core-runtime`) and assemble the multibound Slack `Circuit` runtime instance from `@CircuitInject`-annotated `Presenter` classes and top-level `Ui` functions across `ui-*` feature modules.
_Avoid_: ServiceLocator, AppContainer, AppModule

**CompositeLoom**:
A symmetric Kuilt `Loom` bonding multiple constituent transport fabrics ("plies" such as `mdns`, `nw`, `nearby`, optional TLS-pinned `hub`, and `in-memory`) into a single logical mesh `Seam` per room pattern (`sessionName` + `roomKey`), where `weave(Rendezvous.New(pattern))` simultaneously advertises and discovers peers across all active platform fabrics.
_Avoid_: MultiTransport, TransportManager, MultipeerLoom

**LavaDatabase**:
The shared, `Mutex`-serialized owner of a profile's SQLite connection (`lava.db`) in `core-foundation`, unifying lifecycle, transactions, and cross-platform access across `BundledSQLiteDriver` (JVM/Android/iOS) and `WebWorkerSQLiteDriver` (WasmJS).
_Avoid_: SqlDriver, DatabaseHelper, ConnectionPool

**SqliteDurableStore**:
The SQLite (`LavaDatabase`) implementation of `DurableStore` persisting authoritative CRDT snapshots, root manifests, and identity keys in the `durable_store` table of the user's profile SQLite database (`lava.db`) via atomic `write` upserts.
_Avoid_: FileSystemDurableStore, FileCache, DiskDatabase, LocalFileStore

**Root Invite URI**:
A shareable, transport-agnostic capability URI (`lava:root?id=<rootId>&name=<name>&key=<roomKey>`) encoding a Shared Root's identity and epoch-bound room bearer secret required to discover and weave into its Shared Root Sync Room over `CompositeLoom`.
_Avoid_: Share URL, join token, invite string

**Settings Store**:
The `Domain Store` owning `User Settings`, replicated `Device Settings` (keyed by `DeviceId` and pruned on device revocation), and `Local-Only Settings` (persisted in local `DurableStore`), exposing typed reactive slices while hiding `SettingsTree` CRDT mechanics.
_Avoid_: SettingsRepository, PreferencesManager, ConfigDatabase

**SettingsTree**:
The recursive `Quilted` CRDT (`ORMap<String, SettingsNode>` with `Leaf(LWWRegister<SettingValue>)`, `Object`, and `Set(ORSet<SettingValue>)` nodes) backing replicated settings over `UserSyncKey.Settings` with HLC timestamps and `Object > Set > Leaf` conflict precedence.
_Avoid_: JsonCrdt, SettingsBlob, ConfigMap

**SettingsKey**:
A typed descriptor object identifying a named settings slice, its `@Serializable` schema, default value, scope policy, and optional read-time migration.
_Avoid_: SettingKey, SliceDescriptor, SettingsSpec

**SettingsSlice**:
A typed, composable reactive handle (including derived typed lenses) returned by `Settings Store` for reading and diff-updating hierarchical settings without exposing `SettingsTree` internals.
_Avoid_: EntityCollectionSlice, SettingKey, SettingsDto, ConfigPojo, RawCrdtSettings
