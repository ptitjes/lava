# 01: Dual-Tier Local Persistence, XDG Profile Isolation, and Identity Bootstrapping

**What to build:** Users can launch multiple isolated desktop profiles side-by-side and retain their workspace hierarchies, documents, search indices, and cryptographic identities across application restarts. Each instance resolves its profile directory via CLI `--data-dir`, `XDG_DATA_HOME`, or platform user-data fallback, persists authoritative CRDT state and identity keys atomically in `FileSystemDurableStore`, and maintains a persistent `SQLDelight` `Derived Projection` database (`projection.db`) that automatically catches up or rebuilds from `Projection Watermark`s on startup.

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] Desktop profile directory resolution honors `--data-dir=<path>` (and `--data-dir <path>`) first, falls back to `$XDG_DATA_HOME/lava` when `XDG_DATA_HOME` is non-blank, and defaults to standard platform user data directories (`~/.local/share/lava` on Linux, `~/Library/Application Support/lava` on macOS, `%LOCALAPPDATA%/lava` on Windows) without reading `LAVA_DATA_DIR` or `XDG_DATA_DIRS`.
- [ ] `FileSystemDurableStore` persists and lists hierarchical `StoreKey` entries on disk using `kotlinx-io` (`SystemFileSystem`) atomic write-to-temporary-file-and-rename semantics so interrupted writes never corrupt authoritative CRDT snapshots or root manifests.
- [ ] On first launch in a fresh profile directory, `LavaIdentityRepository` generates and persists the user's `User Master Identity` (Ed25519 master keypair), `Device Key` (Ed25519 signing + X25519 encryption keypairs), self-signed `Device Certificate`, and a unique stable `peerId` in `Durable Store`, and reloads them alongside the `Peer Keyring` and enrolled device list on subsequent startups.
- [ ] Platform `SQLDelight` `SqlDriver` bindings (`JdbcSqliteDriver` backed by `projection.db` on JVM, `AndroidSqliteDriver` on Android, `NativeSqliteDriver` on iOS, and in-memory fallback on WasmJS) persist `TreeProjection`, `FTS Index` (`FTS5SearchProjection`), `Quad Store` (`QuadStoreProjection`), and `Expansion State` (`SqlTreeExpansionStorage`) across restarts.
- [ ] On startup, if `projection.db` is missing or its `Projection Watermark`s lag behind `FileSystemDurableStore`, `ProjectionManager` incrementally catches up or rebuilds all derived SQLite tables from the authoritative CRDT snapshots.
- [ ] TestBalloon verification suites verify profile directory resolution rules, atomic `FileSystemDurableStore` persistence across close-and-reopen lifecycles, stable identity/keyring survival across restarts, and `Derived Projection` self-healing when the SQLite database file is deleted or stale.
