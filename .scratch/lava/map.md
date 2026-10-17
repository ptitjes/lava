# Lava Technical Specification Map

## Destination

A comprehensive Technical Specification for Lava's headless core engine, specifying P2P multi-device personal synchronization and multi-user collaborative workspaces built on Kuilt.

## Notes

- Domain: P2P offline-first collaborative document editor and document tree management.
- Frameworks and libraries: Kuilt (`us.tractat.kuilt:kuilt-crdt`, `kuilt-session`, `kuilt-core`), `cryptography-kotlin` (`dev.whyoleg.cryptography`), Kotlin Multiplatform.
- Key reference tools: Klibs MCP server (`https://api.klibs.io/mcp`), Kotlin Lib MCP server (`/opt/mcp-tools/kotlin-lib-mcp-server-0.7.0/bin/server`), and Kuilt's `llms.txt`.
- Key reference research: [Research: MD-LD and Rich Text CRDTs in Literature](../../docs/research/01-mdld-and-rich-text-crdts.md), [Research: Kuilt Networking Primitives and Session Rooms](../../docs/research/02-kuilt-networking-and-session-primitives.md), [Research: Decentralized Access Control and Group Sharing](../../docs/research/03-decentralized-access-control-and-group-sharing.md), [Research: Local Storage Engine and Incremental Document Projections](../../docs/research/04-local-storage-and-incremental-projection.md), [Research: Collaborative Undo/Redo Model for Rich-Text and Linked Data Spans](../../docs/research/05-collaborative-undo-redo-and-style-spans.md).
- Standing preferences: Prioritize local-first direct P2P connections first; optimize for high utility, robust convergence, and minimal coordination friction; headless core verification first before UI integration.

## Decisions so far

<!-- the index: one line per closed ticket, enough to judge relevance, then zoom the link for the detail the ticket holds -->

- [Rich Text and Span CRDT Architecture](issues/01-rich-text-spans-crdt-model.md): Phased model adopting raw-text Fugue for the MVP and graduating to polymorphic Fugue with style anchors for production-grade rich text and LD spans.
- [Document Tree Organization and Addressing Scheme](issues/02-document-tree-organization-and-naming.md): Isolated per-root MovableTree instances with companion LWW metadata registries, lightweight DocRef leaves, immutable canonical URLs (lava:doc:<docId>), dynamic path aliases, and multi-target fragment resolution.
- [Cryptographic Identity and Device Pairing Protocol](issues/03-cryptographic-identity-and-pairing.md): Delegated Ed25519/X25519 device key hierarchy via cryptography-kotlin, interactive ephemeral QR pairing handshakes, decentralized peer keyring trust, and phased compact-to-JSON-LD QR payloads.
- [Kuilt Fabric Topology and Session Room Architecture](issues/04-kuilt-fabric-topology-and-session-rooms.md): Unified multiplexed Room per peer cluster, deterministic late host election (min(PeerId)), adaptive heartbeats, eager tree and lazy document sync with pinned nodes, and decoupled ephemeral presence channels.
- [Access Control and Group Sharing Model](issues/05-access-control-and-group-sharing.md): Root-scoped sharing boundary, replicated Root Access Policy CRDT in metadata channel, pairwise X25519 encrypted key boxes, lazy epoch ratcheting for forward secrecy, and dual-tier network admission / commit signature verification.
- [Local Storage Engine and Incremental Document Projection](issues/06-storage-and-incremental-projection.md): Dual-tier persistence coupling crash-safe kuilt-store for authoritative CRDT snapshots with reactive SQLDelight/SQLite for derived FTS5, Linked Data quad, and vector indices via an asynchronous debounced projection pipeline.
- [Collaborative Undo/Redo Model for Rich-Text and Linked Data Spans](issues/07-rich-text-undo-redo-model.md): Selective local inverse operation generation over Fugue trees, paired style anchor tombstones, multi-peer delete tracking, and non-expanding entity boundary preservation.
- [Kuilt Extension Modules and Dual-CRDT Extensibility Architecture](../../docs/adr/0007-kuilt-extension-modules-and-rich-text-extensibility.md): Five standalone deep Kuilt extension modules under `kuilt-ext/` (`rich-text`, `tree`, `identity`, `access`, `projector`) with dual-CRDT `RichText<T>` extensible anchor payloads, keeping session routing, SQLite schemas, and MD-LD parsing in `core`.

## Not yet specified

<!-- see "Fog of war": in-scope fog you can't ticket yet; graduates as the frontier advances -->

- Relay-assisted mesh fallback across symmetric NATs and firewalls (deferred to secondary network phase).
- Local semantic vector search embedding generation model and cross-platform runtime.
- Multi-user conflict resolution when concurrently publishing diverging doc tree roots.

## Out of scope

<!-- see "Out of scope": work ruled beyond the destination; closed, never graduates -->

- Desktop GUI component and theme implementations (Jewel / Nucleus desktop UI specifics, Circuit presenters) — scope is the headless core technical specification.
- Mobile platform hardware drivers and OS camera capture implementation details for QR codes.
- Centralized user account servers, proprietary cloud relays, or hosted sync coordinators.
