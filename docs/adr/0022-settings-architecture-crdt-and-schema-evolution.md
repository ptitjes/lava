# 22. Replicated Settings Architecture: SettingsTree CRDT, Hierarchical SettingsSlices, and Schema Evolution

Date: 2026-11-23
Updated: 2026-11-27
Status: Accepted
Amends: [0020. Single-Responsibility Domain Stores, Replication Services, Coordinators, and Entity-Scoped MuxSeam Multiplexing](0020-single-responsibility-stores-and-mux-seam-replication.md)

## Context

Lava requires user and device settings to replicate across all of a user's enrolled devices via the `Personal Sync Room` (`lava:user:<userId>`), while keeping strictly device-bound preferences (such as `Workbench Geometry`, cache limits, and local binary paths) local-only.

Evaluating candidate representations surfaced four constraints:

1. **CRDT Isolation (`ADR-0020`)**: Circuit presenters, feature modules, and domain services must not interact with CRDT primitives (`LWWMap`, `ORMap`, `ORSet`, `ReplicaId`) directly. Settings require a dedicated `Domain Store` (`SettingsStore`) exposing typed reactive state and suspend mutations.
2. **Mismatches in Kuilt's `JsonCrdt` and Flat `LWWMap`**:
   - `JsonCrdt` (`us.tractat.kuilt:kuilt-crdt:0.7.3`) uses `MVRegister` for `JsonNode.Leaf`, surfacing multi-value conflicts on scalar settings instead of converging deterministically via LWW. It also lacks `Patch<JsonCrdt>` delta mutators and nested path setters, silently discards subtrees on cross-type conflicts, and lacks `compact` support for `Rga` arrays.
   - A flat `LWWMap<String, SettingValue>` handles scalar settings cleanly, but struggles with named/keyed collections (such as MCP servers or AI providers), where concurrent delete and field-edit operations leave partial-record "zombies" and unbounded tombstones.
3. **Single Unified Abstraction without Per-Slice DI Boilerplate**: Exposing separate `SettingsSlice`, `EntityCollectionSlice`, and `SettingKey` handle APIs—and binding each slice individually in Metro DI—fragments schema authoring and leaks per-call `StateFlow` listeners if callers open slices directly. A single hierarchical `SettingsSlice<T>` addressed by static `SettingsKey<T>` descriptors plus composable typed lenses covers scalars, nested groups, sealed hierarchies, maps, sets, and ordered collections uniformly.
4. **Bidirectional $v_N \leftrightarrow v_{N+1}$ Sync**: Enrolled devices running consecutive versions of Lava ($v_N$ and $v_{N+1}$) replicate concurrently in the same `Personal Sync Room`. Replicating monolithic `@Serializable` blobs or mutating key types in place causes $v_N$ peers to either fail deserialization or drop and overwrite $v_{N+1}$ fields.

## Decision

### 1. Three-Scope Boundary and Guarded Scope Policies

`SettingsStore` owns all application settings persistence and replication across three explicit scopes (`Root`-level settings are out of scope):

| Scope | Replicated? | Key Prefix / Storage | Lifecycle |
|---|---|---|---|
| **User Settings** (`SettingsScope.User`) | Yes (`SettingsTree`) | `user/<slice>/...` | Synced across all enrolled devices of the `User Master Identity` |
| **Device Settings** (`SettingsScope.CurrentDevice` / `SettingsScope.Device(deviceId)`) | Yes (`SettingsTree`) | `device/<deviceId>/<slice>/...` | Synced across all enrolled devices for inspection/cloning (`CurrentDevice` resolves internally to the local `deviceId`); pruned when `deviceId` is revoked in `DeviceRegistryStore` |
| **Local-Only Settings** (`SettingsScope.LocalOnly`) | No | `local/<slice>/...` in `LocalSettingsTree` (`DurableStore`) | Never replicated (e.g. `Workbench Geometry`, local paths, `@LocalOnly` secrets) |

Each `SettingsKey<T>` declares a guarded scope policy (`defaultScope` plus permitted overrides). In particular, `LocalOnly` keys reject replicated scopes so local-only slices cannot accidentally sync, while `Device` keys default to `SettingsScope.CurrentDevice` and allow `SettingsScope.Device(otherDeviceId)` for cross-device inspection or cloning.

### 2. `SettingsTree` CRDT and `LocalSettingsTree`

- **Replicated `Quilted<SettingsTree>`**: Built on `kuilt-crdt` primitives (`ORMap`, `LWWRegister`, `ORSet`, `DotContext`) with path-based `Patch<SettingsTree>` deltas:
  - **`SettingsNode.Leaf(register: LWWRegister<SettingValue>)`**: Scalar primitives, `String`-encoded enums, and `@Atomic` composites. Converges deterministically to a single value.
  - **`SettingsNode.Object(entries: ORMap<String, SettingsNode>)`**: Nested groups, sealed variant subtrees, and keyed collections with per-field merging and add-wins key removal.
  - **`SettingsNode.Set(items: ORSet<SettingValue>)`**: Unordered sets without `Rga` duplicate-on-concurrent-insert behavior, supporting causal dot compaction.
  - **Cross-Type Conflict Resolution**: Fixed lattice precedence `Object > Set > Leaf` (deterministic and metadata-free; intentional type changes between versions use new versioned keys).
  - **Hybrid Logical Clock (HLC)**: Write timestamps use `max(wallClockMs, maxSeenTimestamp + 1)`, seeded on startup from the persisted CRDT's maximum timestamp, with `ReplicaId` as deterministic tie-breaker.
- **Recursive `SettingValue` ADT**: `Bool`, `IntVal`, `LongVal`, `DoubleVal`, `Str`, `Null`, `ListVal(List<SettingValue>)`, and `ObjVal(Map<String, SettingValue>)`. Supports typed, inspectable `@Atomic` composites and structurally comparable `ORSet<SettingValue>` elements without opaque string/blob double-encoding.
- **Non-CRDT `LocalSettingsTree`**: Local-only slices and `@LocalOnly` subtrees persist in `DurableStore` as a lightweight non-CRDT recursive tree (`Leaf`/`Object`/`Set` keyed by exact path segments, with no HLC/dot metadata). Sharing the same reader/codec abstraction as `SettingsTree` eliminates `"/"` key-escaping bugs and keeps replicated and local encoding semantics identical.

### 3. `SettingsKey<T>` Descriptors, `SettingsSlice<T>`, and Composable Lenses

`SettingsStore` exposes a single entry point—`fun <T : Any> slice(key: SettingsKey<T>, scope: SettingsScope = ...): SettingsSlice<T>`—retiring `EntityCollectionSlice<T>`, the legacy 1-cell `SettingKey<T>`, and per-slice Metro DI bindings:

- **`SettingsKey<T>`**: A non-serialized descriptor object—conventionally implemented by the `@Serializable` schema's `companion object` so callers inject `SettingsStore` and call `settingsStore.slice(AppearanceSettings)`—providing `name`, `serializer: KSerializer<T>`, `defaultValue: T`, optional `serializersModule: SerializersModule = EmptySerializersModule()`, guarded `scopePolicy`, and optional `migrate: ((RawSettingsReader) -> T?)?`.
- **Handle Caching**: `SettingsStore` caches `SettingsSlice<T>` handles per `(resolvedScope, key.name)` and fails fast if a different `SettingsKey` collides on the same `(scope, name)`, ensuring repeated calls share one `StateFlow` without leaking listeners.
- **Minimal `SettingsSlice<T>` + Extensions**: `SettingsSlice<T>` exposes only `val state: StateFlow<T>` and `suspend fun update(transform: (T) -> T)` (keeping test fakes minimal). Top-level extensions provide `suspend fun <T> SettingsSlice<T>.set(value: T)` and composable `fun <T, U> SettingsSlice<T>.lens(get: (T) -> U, set: (T, U) -> T): SettingsSlice<U>`, deriving a lightweight `StateFlow<U>` and delegating updates through the parent slice's diffing with zero reflection or KSP codegen.

### 4. Hierarchical CRDT Mapping and `@SerialInfo` Annotations

Feature modules author `@Serializable` schemas annotated with concise flat `@SerialInfo` markers (`@LocalOnly`, `@FallbackKeys`, `@AddWins`, `@DeleteWins`, `@Atomic`, `@FractionalOrder`, `@ItemId`). Schemas are expected to remain **low-depth** as a design guideline (limiting `ORMap` ancestor delta growth without hard runtime rejection).

- **Overlay on `defaultValue`**: The encoded `defaultValue` serves as the fallback layer for every missing leaf or subtree, preserving parent-level nested defaults and allowing schemas without Kotlin constructor defaults. Collections write `<path>/$present` on first mutation so explicitly cleared empty collections never resurrect non-empty default elements.
- **Nullable Nested Objects (`Sub?`)**: Presence is tracked via `<path>/$present` (`LWWRegister<Bool>`) toggled only on `null <-> non-null` transitions, giving **null-wins** semantics against concurrent field edits and preventing partial-record zombies.
- **Sealed Interface Hierarchies**: Default to **variant-namespaced subtrees**—`<path>/$type` (`LWWRegister<Str>`) and `<path>/$variants/<serialName>/<fields...>`—giving per-field merging within the active variant without cross-variant field collisions. Switching variants retains dormant `$variants/<old>` subtrees so $v_N$ devices never destroy unknown $v_{N+1}$ fields and concurrent edits to the previous variant do not race with `removeKey`. Properties may opt into single-leaf LWW via `@Atomic`.
- **Maps (`Map<K, V>`)**: Keys must be stringifiable scalars (`String`, primitives, enums, or `@JvmInline value class` wrapping them).
  - **Default (`@DeleteWins`)**: `<path>/$present` + `<path>/$keys` (`SettingsNode.Set` `ORSet`) + `<path>/$items/<key>/...` (`SettingsNode.Object`). In-place edits never re-add to `$keys`, eliminating partial-record zombies on concurrent delete vs. edit (subsuming the retired `EntityCollectionSlice`).
  - **Opt-in `@AddWins`**: `<path>/$present` + `<path>/$items/<key>/...` (direct `ORMap` without `$keys`; uniform `$items` isolation prevents collisions between user keys like `"$HOME"` and `$` metadata).
  - **Opt-in `@Atomic`**: Single `SettingsNode.Leaf(ObjVal(...))`.
- **Sets (`Set<T>`)**: Default to **Add-Wins `ORSet`** (`SettingsNode.Set`); opt into single-leaf LWW (`ListVal`) via `@Atomic`.
- **Lists (`List<T>`)**:
  - **Default**: **Atomic LWW** (`SettingsNode.Leaf(ListVal(...))`).
  - **Opt-in `@FractionalOrder`**: Requires stable item identity—either the scalar value itself (for unique scalar lists) or a single `@ItemId`-annotated stringifiable scalar property on structured elements. Stored as `<path>/$present` + `<path>/$keys` (`ORSet`) + `<path>/$items/<id>/...` (for structured items) + `<path>/$order/<id>` (`LWWRegister<Str>` lexicographic fractional-index key), tie-broken deterministically by `(orderKey, id)`, with delete-wins semantics on concurrent delete vs. edit/reorder. Duplicate identities during `update` fail fast with `IllegalArgumentException`.
- **Validation Invariants**: Descriptor validation fails fast on `@LocalOnly` nested anywhere inside an `@Atomic` subtree (preventing silent secret replication), non-scalar map or `@ItemId` keys, missing or multiple `@ItemId` fields on structured `@FractionalOrder` items, or incompatible annotation/type combinations.

### 5. Consecutive-Version Schema Evolution ($v_N \leftrightarrow v_{N+1}$)

To guarantee safe bidirectional sync between $v_N$ and $v_{N+1}$ devices:

- **Per-Field Shredding**: `SettingsTree` stores individual fields rather than monolithic blobs, so $v_N$ ignores and preserves unknown $v_{N+1}$ keys verbatim on persist and sync.
- **Additive, Type-Immutable Keys**: New settings add new keys with defaults; changing a field's type or structure introduces a new versioned key (e.g., `line_spacing.v2`).
- **Enum and Sealed Subtype Safety**: Enums and sealed `$type` discriminators serialize as `String`s and fall back to `defaultValue` when $v_N$ encounters an unknown constant or subtype, preserving unknown `$type` and `$variants/<unknown>` entries untouched on unrelated updates.
- **Lazy Read-Time Migration**: `@FallbackKeys(...)` annotations and an optional `migrate: ((RawSettingsReader) -> T?)?` hook on `SettingsKey` (backed by structural `RawSettingsReader` queries) adapt legacy keys in memory on read without emitting eager startup writes to the CRDT.

### 6. Replication Channel (`UserSyncKey.Settings`)

- Replicated `User Settings` and `Device Settings` share a single Priority `0` `UserSyncKey.Settings` stream on the `User Channel` `MuxSeam` (`0x00`) in the `Personal Sync Room` (`lava:user:<userId>`), alongside `UserSyncKey.Catalog`, `Devices`, and `Contacts`.
- `SettingsStore` observes `DeviceRegistryStore` revocation events and prunes `device/<revokedDeviceId>/` from `SettingsTree`.

## Consequences

- **Positive**: Completely hides CRDTs and `ReplicaId` from UI/feature code; eliminates per-slice DI boilerplate and listener leaks via cached `SettingsKey` handles; unifies scalars, nested groups, sealed hierarchies, maps, sets, and ordered keyed collections under one hierarchical `SettingsSlice` + lens abstraction; prevents partial-record zombies and silent `@LocalOnly` leaks; and preserves bidirectional $v_N \leftrightarrow v_{N+1}$ compatibility.
- **Negative**: Requires implementing and thoroughly testing the recursive `SettingsValue` / `LocalSettingsTree` storage layer, descriptor validation, fractional-index midpoint generator, and hierarchical `SettingsCodec` + diff engine; clean wire-format break resets any pre-release persisted settings snapshots.
