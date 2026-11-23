# 22. Replicated Settings Architecture: SettingsTree CRDT, Typed Schema Slices, and Schema Evolution

Date: 2026-11-23
Status: Accepted
Amends: [0020. Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped MuxSeam Multiplexing](0020-single-responsibility-stores-and-mux-seam-replication.md)

## Context

Lava requires user and device settings to replicate across all of a user's enrolled devices via the `Personal Sync Room` (`lava:user:<userId>`), while keeping strictly device-bound preferences (such as `Workbench Geometry`, cache limits, and local binary paths) local-only.

Evaluating candidate representations surfaced three constraints:

1. **CRDT Isolation (`ADR-0020`)**: Circuit presenters, feature modules, and domain services must not interact with CRDT primitives (`LWWMap`, `ORMap`, `ORSet`, `ReplicaId`) directly. Settings require a dedicated `Domain Store` (`SettingsStore`) exposing typed reactive state and suspend mutations.
2. **Mismatches in Kuilt's `JsonCrdt` and Flat `LWWMap`**:
   - `JsonCrdt` (`us.tractat.kuilt:kuilt-crdt:0.7.3`) uses `MVRegister` for `JsonNode.Leaf`, surfacing multi-value conflicts on scalar settings instead of converging deterministically via LWW. It also lacks `Patch<JsonCrdt>` delta mutators and nested path setters, silently discards subtrees on cross-type conflicts, and lacks `compact` support for `Rga` arrays.
   - A flat `LWWMap<String, SettingValue>` handles scalar settings cleanly, but struggles with named/keyed collections (such as MCP servers or AI providers), where concurrent delete and field-edit operations leave partial-record "zombies" and unbounded tombstones.
3. **Bidirectional $v_N \leftrightarrow v_{N+1}$ Sync**: Enrolled devices running consecutive versions of Lava ($v_N$ and $v_{N+1}$) replicate concurrently in the same `Personal Sync Room`. Replicating monolithic `@Serializable` blobs or mutating key types in place causes $v_N$ peers to either fail deserialization or drop and overwrite $v_{N+1}$ fields.

## Decision

### 1. Three-Scope Boundary in `SettingsStore`

`SettingsStore` owns all application settings persistence and replication across three explicit scopes (`Root`-level settings are out of scope):

| Scope | Replicated? | Key Prefix / Storage | Lifecycle |
|---|---|---|---|
| **User Settings** | Yes (`SettingsTree`) | `user/<slice>/...` | Synced across all enrolled devices of the `User Master Identity` |
| **Device Settings** | Yes (`SettingsTree`) | `device/<deviceId>/<slice>/...` | Synced across all enrolled devices for inspection/cloning; pruned when `deviceId` is revoked in `DeviceRegistryStore` |
| **Local-Only Settings** | No | Local `DurableStore` | Never replicated (e.g. `Workbench Geometry`, local paths, `@LocalOnly` secrets) |

### 2. `SettingsTree` Backing CRDT (`Quilted<SettingsTree>`)

Replicated settings are stored in a custom `Quilted<SettingsTree>` CRDT built on `kuilt-crdt` primitives (`ORMap`, `LWWRegister`, `ORSet`, `DotContext`) with path-based `Patch<SettingsTree>` deltas:

- **`SettingsNode.Leaf(register: LWWRegister<SettingValue>)`**: Scalar primitives, `String`-encoded enums, and atomic lists. Converges deterministically to a single value.
- **`SettingsNode.Object(entries: ORMap<String, SettingsNode>)`**: Nested groups and entity field maps with per-field merging and add-wins key removal.
- **`SettingsNode.Set(items: ORSet<SettingValue>)`**: Unordered sets without `Rga` duplicate-on-concurrent-insert behavior, supporting causal dot compaction.
- **Cross-Type Conflict Resolution**: Fixed lattice precedence `Object > Set > Leaf` (deterministic and metadata-free; intentional type changes between versions use new versioned keys).
- **Hybrid Logical Clock (HLC)**: Write timestamps use `max(wallClockMs, maxSeenTimestamp + 1)`, seeded on startup from the persisted CRDT's maximum timestamp, with `ReplicaId` as deterministic tie-breaker.

### 3. Hybrid Typed Schema Layer (`SettingsSlice<T>`, `EntityCollectionSlice<T>`, `SettingKey<T>`)

Feature modules define schemas using standard `@Serializable` data classes with default values, accessed through typed handles provided by `SettingsStore`:

- **`SettingsSlice<T>`**: Uses a custom `kotlinx.serialization` `Encoder`/`Decoder` to map `@Serializable` fields to/from `SettingsTree` paths. Exposes `StateFlow<T>` and `suspend fun update(transform: (T) -> T)`, diffing `old` vs. `new` so only modified fields emit `Patch` mutations.
- **`EntityCollectionSlice<T>`**: Manages named/keyed entity collections (e.g., MCP servers). Each collection stores a sibling `activeIds: SettingsNode.Set` (`ORSet<String>`) alongside `items: SettingsNode.Object` (`ORMap<String, SettingsNode>`). Mutations to item fields do not re-add to `activeIds`, giving clean delete-wins semantics with zero partial-record zombies on concurrent delete-vs-edit.
- **`SettingKey<T>`**: Optional single-key handle for high-frequency scalar toggles without snapshot diffing.
- **Sensitive Fields (`@LocalOnly`)**: Settings replicate by default inside the end-to-end encrypted `Personal Sync Room`; fields or groups annotated with `@LocalOnly` are routed to local `DurableStore` instead of `SettingsTree`.

### 4. Consecutive-Version Schema Evolution ($v_N \leftrightarrow v_{N+1}$)

To guarantee safe bidirectional sync between $v_N$ and $v_{N+1}$ devices:

- **Per-Field Shredding**: `SettingsTree` stores individual fields rather than monolithic blobs, so $v_N$ ignores and preserves unknown $v_{N+1}$ keys verbatim on persist and sync.
- **Additive, Type-Immutable Keys**: New settings add new keys with Kotlin defaults; changing a field's type or structure introduces a new versioned key (e.g., `line_spacing.v2`).
- **Enum Safety**: Enums serialize as `String`s inside `SettingValue` and fall back to the property's Kotlin default when $v_N$ encounters an unknown constant.
- **Lazy Read-Time Migration**: `@FallbackKeys(...)` annotations and an optional `migrate` hook on slice registration adapt legacy keys in memory on read without emitting eager startup writes to the CRDT.

### 5. Replication Channel (`UserSyncKey.Settings`)

- Replicated `User Settings` and `Device Settings` share a single Priority `0` `UserSyncKey.Settings` stream on the `User Channel` `MuxSeam` (`0x00`) in the `Personal Sync Room` (`lava:user:<userId>`), alongside `UserSyncKey.Catalog`, `Devices`, and `Contacts`.
- `SettingsStore` observes `DeviceRegistryStore` revocation events and prunes `device/<revokedDeviceId>/` from `SettingsTree`.

## Consequences

- **Positive**: Completely hides CRDTs and `ReplicaId` from UI/feature code; avoids `JsonCrdt`'s `MVRegister` scalar conflicts and `Rga` issues; prevents partial-record zombies in named collections; and preserves forward/backward compatibility across consecutive app versions.
- **Negative**: Requires implementing and testing `SettingsTree` (`Quilted`), the `kotlinx.serialization` `SettingsEncoder`/`SettingsDecoder` + diffing layer, and `UserSyncKey.Settings` wiring in `core`.
