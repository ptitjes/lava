# 03: Platform `CompositeLoom` Fabrics, `kuilt-nw` Adapters, and Dynamic Ply Seeding

**What to build:** Applications on all supported platforms establish peer-to-peer and direct network sessions through a unified `CompositeLoom` provided by `AppGraph`. Each platform bonds its native and WebSocket transports—using `kuilt-nw` over Apple `Network.framework` on iOS and macOS rather than deprecated Multipeer Connectivity—and dynamically seeds active plies and session-scoped `roomKey` bearer secrets per `Rendezvous` so incompatible transport fabrics never abort connection establishment.

**Blocked by:** 02: Metro Compile-Time `AppGraph` Hierarchy and Multiplatform Entry Points

**Status:** resolved

- [x] A `Loom` adapter wraps `kuilt-nw` (`nwHost` for `Rendezvous.New` and `nwJoin` for `Rendezvous.Existing` over `_lava._tcp`) on iOS and on macOS JVM when `NwNativeLib.jvmAvailability()` reports native library availability, without depending on deprecated `kuilt-multipeer`.
- [x] Each platform `AppGraph` binds a `CompositeLoom` backed by a dynamic `MutableStateFlow<List<Pair<PlyId, Loom>>>` with target-appropriate plies: `ws` (`KtorClientLoom`), `mdns` (`MDNSPeerLinkFactory`), and conditional `nw` on JVM; `ws` and `nw` on iOS; `ws` and `nearby` (`NearbyLoom`) on Android; and `ws` on WasmJS.
- [x] Before calling `CompositeLoom.weave(rendezvous)`, a dynamic ply controller seeds the `MutableStateFlow` strictly with the ply(s) compatible with the `Rendezvous` (`mdns`/`nw`/`nearby` when hosting `Rendezvous.New`; the matching `ws`, `mdns`, `nw`, or `nearby` ply when joining `Rendezvous.Existing(tag)`) and attaches remaining plies dynamically after `weave()` succeeds.
- [x] All `Pattern` and `Tag` instances populate a non-null `roomKey` bearer secret derived from the ephemeral `rendezvousToken` during Device Pairing or from the active `Root Content Key` / `Key Epoch` digest during `Shared Root` synchronization.
- [x] TestBalloon verification suites verify that `CompositeLoom` with dynamic ply seeding succeeds when weaving both `Rendezvous.New` and `Rendezvous.Existing` (including `WebSocketAdvertisement` when `mdns` or other plies are registered), enforces matching `roomKey` bearer secrets, and exchanges live Kuilt `Seam` frames between two `AppGraph` instances.

## Resolution

### Summary of Changes
- Implemented `DynamicCompositeLoom` wrapping Kuilt `CompositeLoom` with pre-weave dynamic ply filtering and post-weave dynamic ply attachment to eliminate connection establishment failures from incompatible or client-only plies.
- Implemented `NwPlatformLoom` adapter wrapping `kuilt-nw` (`nwHost` and `nwJoin` over `_lava._tcp`) for Apple Network.framework transport on macOS JVM and iOS.
- Implemented `LavaRendezvous` helper providing deterministic `roomKey` bearer secret derivation and type-safe `Pattern` and `Tag` creation for Device Pairing and Shared Root synchronization.
- Updated multiplatform `AppGraph` definitions (`JvmAppGraph`, `IosAppGraph`, `AndroidAppGraph`, `WasmJsAppGraph`) to configure and bind `DynamicCompositeLoom` with target-appropriate plies.
- Authored comprehensive TestBalloon test suite `PlatformCompositeLoomTest` verifying rendezvous derivation, dynamic ply compatibility resolution, capability checks, and bidirectional live frame exchange between two `AppGraph` instances.

### Key Files Touched
- `core/src/net/DynamicCompositeLoom.kt`: Dynamic composite loom coordinator implementing pre-weave compatibility seeding and background ply reconciliation.
- `core/src/net/LavaRendezvous.kt`: Authoritative roomKey bearer secret derivation and Pattern/Tag factory functions.
- `app/shared/src@jvm/net/NwPlatformLoom.kt`: JVM Loom adapter for `kuilt-nw` over Network.framework native dylib.
- `app/shared/src@ios/net/NwPlatformLoom.kt`: iOS Loom adapter for `kuilt-nw` over Network.framework.
- `app/shared/src@jvm/di/JvmAppGraph.kt`: Desktop JVM graph wiring with DynamicCompositeLoom (ws, mdns, conditional nw).
- `app/shared/src@ios/di/IosAppGraph.kt`: iOS graph wiring with DynamicCompositeLoom (ws, nw).
- `app/shared/src@android/di/AndroidAppGraph.kt`: Android graph wiring with DynamicCompositeLoom (ws, nearby).
- `app/shared/src@wasmJs/di/WasmJsAppGraph.kt`: WasmJS graph wiring with DynamicCompositeLoom (ws).
- `app/shared/test@jvm/PlatformCompositeLoomTest.kt`: TestBalloon verification suite for all acceptance criteria.

### Verification Evidence
- `./kotlin test -p jvm -m shared`: All 61 tests passed (100% success).
- `./kotlin test -p jvm -m core`: All 313 tests passed (100% success).
- `./kotlin test -p jvm`: All 387 multiplatform JVM tests passed (100% success).
