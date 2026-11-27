# 23. Lazy Bootstrap, Onboarding Lifecycle, and Deterministic Recovery Phrase

Date: 2026-11-27
Status: Accepted
Amends: [0015. Metro DI and Multiplatform AppGraph](0015-metro-di-and-multiplatform-app-graph.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0022. Replicated Settings Architecture](0022-settings-architecture-crdt-and-schema-evolution.md)

## Context

Previously, platform graph builders (`JvmAppGraphs.create`, `AndroidAppGraphs.create`, `IosAppGraphs.create`) eagerly ran `IdentityStore.bootstrap(store)` before `CoreGraph` was constructed, silently auto-generating a `User Master Identity` on first launch, and `DefaultWorkbenchBootstrapper` silently created a `"MainWorkspace"` `Root`. Meanwhile, `AppGraph` / `CoreGraph` startup immediately triggered `coreGraph.start()` (sync rooms, projection catch-up, and on JVM, eager `MdnsWebSocketMeshLoom` startup), while `close()` forced instantiation of all services.

This prevented a proper first-launch onboarding experience where the user can choose to pair an existing device, create a new `Local Vault` with a backupable recovery secret, or restore an existing identity—before background sync and the main workbench start.

## Decisions

```mermaid
flowchart TD
    Launch[App Launch] --> Check{Persisted User Master Identity?}
    Check -->|No - First Launch| SplashOnboard[Splash / Onboarding Flow]
    Check -->|Yes - Returning| CatchUp{Startup > brief threshold?}
    CatchUp -->|Yes| SplashWait[Show Splash briefly]
    CatchUp -->|No| Workbench[Open Main Workbench]
    SplashWait --> Workbench

    SplashOnboard --> Pair[Pair Existing Device]
    SplashOnboard --> Create[Create Local Vault Wizard]
    SplashOnboard --> Restore[Restore from 24-Word Recovery Phrase]

    Create --> Step1[1. Generate Master Key & 24-Word Recovery Phrase]
    Step1 --> Step2[2. Set Display Name & Device Name]
    Step2 --> Step3[3. Biometric Lock Preference]

    Restore --> Step2
    Pair --> StartCore[coreGraph.start + Default Root]
    Step3 --> StartCore
    StartCore --> TourPrompt[Main Workbench + Usage Tour Prompt]
```

### 1. First-Launch Gate & Lazy `AppGraph.bootstrap`
- **No silent identity generation**: Platform graph builders no longer call `IdentityStore.bootstrap(store)` before onboarding. First launch is defined strictly by the absence of a persisted `User Master Identity` in `DurableStore`.
- **Lazy `Bootstrap` entry point**: `AppGraph` exposes `val bootstrap: Bootstrap`, which inspects `IdentityStore` / `DurableStore` state without triggering `coreGraph.start()`, `ProjectionPipeline`, or `LavaSyncCoordinator`.
- **Deferred `coreGraph.start()` and safe `close()`**: `coreGraph.start()` is deferred until onboarding completes (or immediately on returning launches). `MdnsWebSocketMeshLoom` defers `JmDNS`/Ktor server startup until `weave(...)` is called, and `CoreGraph.close()` / `AppGraph.close()` only close services that were actually instantiated.

### 2. Deterministic 24-Word Recovery Phrase
- Generating a new `User Master Identity` produces a 24-word BIP-39-style `Recovery Phrase` (256-bit entropy + checksum) and deterministically derives the Ed25519 master keypair from it.
- Step 1 of the creation wizard displays the phrase with one-click copy (for password managers) and requires an explicit `"I have saved my recovery phrase"` checkbox confirmation before advancing.
- Onboarding includes a secondary `"Restore from recovery phrase"` path that validates the 24 words, re-derives the exact `User Master Identity`, generates a fresh `Device Key` + `Device Certificate`, and reuses Steps 2 and 3.

### 3. Onboarding Device Pairing & Naming Ownership
- Choosing `"I already have Lava on a device"` opens a focused **enroll-only** pairing screen (device name + `Pairing QR` / URI + status), omitting the `"Authorize another device"` tab since no identity exists yet.
- Terminology remains **Device Pairing** across both code and UI copy (`CONTEXT.md`, `ADR-0017`).
- **Display Name** is stored in `SettingsStore` User Settings (replicated across devices). **Device Name** is pre-filled from the OS hostname and stored in `SettingsStore` Device Settings, synced/mirrored into `DeviceRegistryStore` for pairing (`ADR-0017`).

### 4. Biometric Placeholder & Usage Tour
- Step 3 records the user's biometric/fingerprint lock preference in `SettingsStore` Local-Only Settings; native desktop enforcement is deferred to a future integration with `dev.nucleusframework:nucleus.authentication`.
- On Desktop, first launch reuses the compact splash window for onboarding before opening `MainWorkbenchWindow`; returning launches only show the splash window if startup exceeds a brief threshold.
- After onboarding completes and `coreGraph.start()` runs, `DefaultWorkbenchBootstrapper` ensures a default personal `Root` exists and `MainWorkbenchWindow` proposes an optional Usage Tour (future interactive coachmarks via `compose-waypoint` or equivalent).

## Consequences

- **Positive**: Clean separation between uninitialized `Bootstrap` state and active `CoreGraph` replication; deterministic identity recovery without an online primary device; consistent cross-platform Circuit onboarding screens.
- **Negative**: `MdnsWebSocketMeshLoom` and `CoreGraph.close()` / `AppGraph.close()` must be refactored to avoid eager side effects; `SettingsStore` and `DeviceRegistryStore` must stay synchronized on `deviceName`.
