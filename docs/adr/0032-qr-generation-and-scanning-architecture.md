# 32. QR Generation (`QRose`), Camera Scanning (`KScan`), `ui-kit-qr`, and Compact Contact Card URIs

Date: 2026-12-20
Status: Accepted
Related: [0014. Identity, Device Pairing, and Access Control Flows](0014-identity-device-pairing-and-access-control-flows.md), [0017. Deep Device Pairing](0017-deep-device-pairing.md), [0025. Enriched Lava UIKit and Islands Jewel Theme](0025-enriched-lava-uikit-and-islands-jewel-theme.md), [0026. Multi-Module KMP Architecture (`core-*` and `ui-*`), Metro Aggregation, and Scoped Tooling](0026-multi-module-kmp-architecture.md), [0030. Kuilt 0.7.9 Persona Identity, Recovery Bundles, Strict Admission, and Agent Delegations](0030-kuilt-079-persona-identity-and-delegations.md)
Amends: [0026. Multi-Module KMP Architecture (`core-*` and `ui-*`), Metro Aggregation, and Scoped Tooling](0026-multi-module-kmp-architecture.md)

## Context

Lava uses QR codes in two identity workflows: **Device Pairing** (`lava:pair?...`, `HostEnrollmentPanel` / `DevicePairingScannerUi`) and **User Contact Exchange** (`lava:user?...`, `ShareContactCardDialog` / `ImportContactCardDialog`). Currently:

1. `QrMatrixCanvas` in `ui-identity/src/pairing/DevicePairingUi.kt` is a decorative hash-pattern mock rather than an ISO/IEC 18004 QR encoder, so no real QR scanner can decode QR codes displayed by Lava.
2. `DevicePairingScannerUi` renders a static viewfinder placeholder with a paste box, and `ImportContactCardDialog` accepts pasted text only.
3. `ContactCard.toUri()` (`core-identity/src/Identity.kt`) embeds `activeDeviceSealAnnouncements` as base64url JSON (`&a=`). At 1 active device this produces ~900–1,200 bytes (too dense for small QR boxes), and at 3–4+ active devices it can exceed QR Version 40 capacity (2,331 bytes at ECC-M / 2,953 bytes at ECC-L), making multi-device Contact Cards unscannable.
4. Adopting KMP QR libraries introduces asymmetric platform trade-offs: `KScan-jvm` bundles `javacv` + `opencv-platform` (~100+ MB of multi-OS native binaries) with no torch or zoom, while `KScan-wasm-js` defaults to fetching `barcode-detector` and `zxing-wasm` polyfills from `cdn.jsdelivr.net` and stacks its HTML `<video>` preview above the Compose Canvas.

## Decisions

```mermaid
flowchart TD
    UIId[ui-identity] --> UKQR[ui-kit-qr]
    UKQR --> UK[ui-kit]
    UKQR --> UIc[ui-icons]
    UKQR -->|common non-exported| QR[QRose 1.3.1]
    UKQR -->|android / ios / wasmJs non-exported| KS[KScan 0.10.0]
    WA[app/webApp] -->|configureWebQrScanner| UKQR
```

### 1. New `ui-kit-qr` KMP Library Module with 100% Hidden Dependencies (Amends ADR-0026)

- **Dedicated Module**: Add a Compose-only root library module `ui-kit-qr` (registered in `project.yaml`, depending on `ui-kit` and `ui-icons`, with zero Metro, Circuit, or Serialization plugins) to host Lava's reusable QR display and camera scanning primitives. Identity-specific URI parsing, prefix filtering, and pairing/contact flows remain in `core-identity` and `ui-identity`.
- **Zero Dependency Leakage**: Declare both `io.github.alexzhirkevich:qrose:1.3.1` and `io.github.ismai117:KScan:0.10.0` as non-exported dependencies inside `ui-kit-qr/module.yaml`. Expose only Lava-owned public symbols:
  - `LavaQrCode(data, modifier, errorCorrection, showLogo, contentDescription)`
  - `LavaQrScanner(modifier, filter, onScanSuccess, onScanError, onFallbackToManual)`
  - `val isCameraQrScanningSupported: Boolean` (`expect`/`actual`)
  - `enum class LavaQrErrorCorrection`
  - `configureWebQrScanner(basePath: String = "./kscan/")` (`src@wasmJs` only)

### 2. Branded, Scan-Reliable QR Display via Full `QRose` (`1.3.1`)

- **Full `qrose:1.3.1` (`rememberQrCodePainter`)**: Replace `QrMatrixCanvas` across both `HostEnrollmentPanel` and `ShareContactCardDialog` with `LavaQrCode`.
- **Themed With Logo & Forced Light-Card Contrast**: Always render dark modules on an explicit light quiet-zone card (`>= 4` modules margin, even in dark theme) so mobile cameras decode reliably without dark-mode inversion failures, while styling finder eyes/shapes with `LavaTheme` accents and centering `LavaLogoImageVector` from `ui-icons` (`ECC-H`, `logo.size = 0.2f`).
- **Minimum Box Sizing**: Render Pairing QR at `>= 200.dp` and Contact Card QR (`ShareContactCardDialog`) at `>= 220.dp` (enlarged from `136.dp`) to keep module density comfortably scannable with `ECC-H` and center logo.

### 3. Asymmetric Platform Scanning Strategy via `KScan` (`0.10.0`)

- **Skip `KScan-jvm` on Desktop**: Depend on `KScan` only in `dependencies@android`, `dependencies@ios`, and `dependencies@wasmJs`. On `jvm` (Desktop) and `iosSimulatorArm64` (no camera hardware), `isCameraQrScanningSupported` returns `false`; the Camera tab is hidden and flows default directly to Paste. This keeps `desktopApp` free of ~100+ MB OpenCV native binaries.
- **Self-Hosted Web Polyfills (Zero CDN)**: Bundle `barcode-detector` and `zxing-wasm` static assets under `app/webApp/resources/kscan/` and wire them at startup via `configureWebQrScanner("./kscan/")` in `app/webApp/src/main.kt` (internally setting `KScanWeb.barcodeDetectorPolyfillUrl` and `KScanWeb.zxingWasmUrl`), preserving Lava's offline-first and strict-CSP posture.
- **Host-Owned Permissions & Auto-Request UX**: Declare `android.permission.CAMERA` + `<uses-feature android:name="android.hardware.camera" android:required="false" />` in `app/androidApp/src/AndroidManifest.xml` and `NSCameraUsageDescription` in `app/iosApp/src/Info.plist`. `LavaQrScanner` automatically requests camera permission when the Camera tab opens and renders an inline "Open Settings / Paste Link" fallback card if denied.
- **Controls Below Preview Everywhere**: Render torch toggle (hidden when unsupported), scan status, and "Scan Again" retry re-keying in a bar *below* the `ScannerView` bounds on every platform, avoiding Web's HTML `<video>`-over-Canvas stacking issue with one unified layout.
- **Defer Static Image Import (`scanImage`)**: Ship live camera scanning and existing paste fallback in v1; defer gallery/file QR image decoding (`scanImage`) to a follow-up to avoid introducing a cross-platform file/photo picker now.

### 4. Identity Flow Integration & Compact `ContactCard.toUri()` Everywhere

- **Prefix-Filtered Scanning**:
  - `DevicePairingScannerUi` wires `LavaQrScanner` with `filter = { it.trim().startsWith("lava:pair?") }`, feeding `Event.ScanQrPayload`.
  - `ImportContactCardDialog` adopts a tabbed `Scan QR` / `Paste Link` layout mirroring `DevicePairingScannerUi` (defaulting to `Scan QR` on camera-capable platforms and `Paste Link` on Desktop), filtering `lava:user?` (and JSON contact card payloads).
- **Compact `ContactCard.toUri()` Everywhere**: Omit `&a=` (`activeDeviceSealAnnouncements`) from `ContactCard.toUri()` in `core-identity` so every `lava:user?...` URI stays ~300–450 bytes (`p`, `i`, `n`, optional `r`) and encodes cleanly in a single QR code even with `ECC-H` and center logo. `parseContactCardUri` remains backward-compatible with `&a=`, `ContactCard.toJson()` retains full fields, and `AccessPolicyStore` already seals key boxes automatically once peers connect via `selfPublishDeviceSealAnnouncement` + `sealMissingKeyBoxesForActiveDevices`.
- **Testing Strategy**: Keep `LavaQrScanner` as a plain `expect`/`actual` composable without a `CompositionLocal` test override; verify payload parsing, validation, and state transitions through presenter unit tests and the Paste tab in Circuit UI tests.

## Considered Options

- **Include `KScan-jvm` on Desktop**: Rejected because `opencv-platform` inflates desktop packaging by ~100+ MB for a low-frequency UX path (Desktop primarily displays QR codes while Mobile scans them).
- **Use `KScan-wasm-js` default jsDelivr CDN or skip Web scanning**: Rejected CDN because it breaks offline-first/CSP guarantees; self-hosting the two small static assets enables full cross-browser Web scanning cleanly.
- **Use `qrose-encoder-matrix` only**: Rejected in favor of full `qrose:1.3.1` to get cached `QrCodePainter` rendering, `ECC-H`, custom eye shapes, and center logo support without hand-maintaining canvas code.
- **Separate `ContactCard.toQrUri()` vs compact `toUri()` everywhere**: Rejected splitting URI formats to keep one canonical, compact `lava:user?...` link across both QR codes and clipboard sharing, since peers exchange device seal announcements upon connecting anyway.
- **Place QR primitives directly in `ui-kit` or `ui-identity`**: Rejected `ui-kit` to avoid pulling camera/QR dependencies into every UI module, and rejected `ui-identity` so QR primitives stay cleanly encapsulated and reusable in `ui-kit-qr`.
- **`CompositionLocal` fake scanner seam for UI tests**: Rejected as unnecessary indirection given presenter tests and Paste-tab UI tests already cover the full identity payload flow.

## Consequences

- **Positive**: End-to-end real QR generation and scanning across Android, iOS, and offline Web; zero OpenCV bloat on Desktop; zero KScan/QRose API leakage into feature modules; branded, dark-mode-safe QR codes with `LavaLogoImageVector`; Contact Card URIs never overflow QR capacity regardless of device count.
- **Negative**: Adds one small leaf module (`ui-kit-qr`) to `project.yaml`; requires bundling and periodically updating two static Web polyfill files under `app/webApp/resources/kscan/`; Contact Cards imported via `lava:user?...` rely on peer connection (`selfPublishDeviceSealAnnouncement`) before `Root Content Key` boxes are sealed for the collaborator's devices (updating existing `IdentityTest` expectations around `toUri()` `&a=` round-tripping).
