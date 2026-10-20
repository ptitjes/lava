# 03: Platform `CompositeLoom` Fabrics, `kuilt-nw` Adapters, and Dynamic Ply Seeding

**What to build:** Applications on all supported platforms establish peer-to-peer and direct network sessions through a unified `CompositeLoom` provided by `AppGraph`. Each platform bonds its native and WebSocket transports—using `kuilt-nw` over Apple `Network.framework` on iOS and macOS rather than deprecated Multipeer Connectivity—and dynamically seeds active plies and session-scoped `roomKey` bearer secrets per `Rendezvous` so incompatible transport fabrics never abort connection establishment.

**Blocked by:** 02: Metro Compile-Time `AppGraph` Hierarchy and Multiplatform Entry Points

**Status:** ready-for-agent

- [ ] A `Loom` adapter wraps `kuilt-nw` (`nwHost` for `Rendezvous.New` and `nwJoin` for `Rendezvous.Existing` over `_lava._tcp`) on iOS and on macOS JVM when `NwNativeLib.jvmAvailability()` reports native library availability, without depending on deprecated `kuilt-multipeer`.
- [ ] Each platform `AppGraph` binds a `CompositeLoom` backed by a dynamic `MutableStateFlow<List<Pair<PlyId, Loom>>>` with target-appropriate plies: `ws` (`KtorClientLoom`), `mdns` (`MDNSPeerLinkFactory`), and conditional `nw` on JVM; `ws` and `nw` on iOS; `ws` and `nearby` (`NearbyLoom`) on Android; and `ws` on WasmJS.
- [ ] Before calling `CompositeLoom.weave(rendezvous)`, a dynamic ply controller seeds the `MutableStateFlow` strictly with the ply(s) compatible with the `Rendezvous` (`mdns`/`nw`/`nearby` when hosting `Rendezvous.New`; the matching `ws`, `mdns`, `nw`, or `nearby` ply when joining `Rendezvous.Existing(tag)`) and attaches remaining plies dynamically after `weave()` succeeds.
- [ ] All `Pattern` and `Tag` instances populate a non-null `roomKey` bearer secret derived from the ephemeral `rendezvousToken` during Device Pairing or from the active `Root Content Key` / `Key Epoch` digest during `Shared Root` synchronization.
- [ ] TestBalloon verification suites verify that `CompositeLoom` with dynamic ply seeding succeeds when weaving both `Rendezvous.New` and `Rendezvous.Existing` (including `WebSocketAdvertisement` when `mdns` or other plies are registered), enforces matching `roomKey` bearer secrets, and exchanges live Kuilt `Seam` frames between two `AppGraph` instances.
