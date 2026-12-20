# Research: Using KScan for Device Pairing and User Contact Exchange

**Date:** 2026-12-20  
**Context:** Lava Identity & UI Architecture — Primary-Source Evaluation of `io.github.ismai117:KScan` (`0.10.0`) for Camera & Image QR Scanning in Device Pairing (`lava:pair?...`) and User Contact Exchange (`lava:user?...`)  
**Primary Sources:** Maven Central metadata & Gradle module descriptors (`io.github.ismai117:KScan:0.10.0`, `KScan-android:0.10.0`, `KScan-jvm:0.10.0`, `KScan-wasm-js:0.10.0`), extracted KScan `0.10.0` Kotlin sources (`org.ncgroup.kscan.*`), [`ismai117/KScan`](https://github.com/ismai117/KScan) `README.md`, and Lava sources (`ui-identity/src/pairing/*`, `ui-identity/src/keyring/*`, `ui-contracts/src/DevicePairingScreen.kt`, `core-identity/src/Identity.kt`, `core-identity/src/ContactStore.kt`, `core-sync/src/net/LavaRendezvous.kt`, `core-sync/src/identity/LavaDevicePairingCoordinator.kt`, `app/androidApp/*`, `app/iosApp/*`, `config/*.module-template.yaml`).

---

## 1. Executive Summary

**KScan** (`io.github.ismai117:KScan:0.10.0`, package `org.ncgroup.kscan`, Apache-2.0) is an actively maintained Compose Multiplatform barcode/QR scanning library that publishes variants for **all five** of Lava's KMP targets (`android`, `iosArm64`, `iosSimulatorArm64`, `jvm`, `wasmJs`) with zero Google Play Services / ML Kit dependency on Android and zero CocoaPods/SPM requirement on iOS.

KScan is a strong technical fit for both **Device Pairing** (`lava:pair?...`) and **User Contact Exchange** (`lava:user?...`) in `ui-identity`—especially via a single shared scanner abstraction that filters by URI prefix and supports both live camera (`ScannerView`) and static image import (`scanImage`). However, adopting KScan cleanly in Lava requires addressing **three codebase prerequisites** and **two platform packaging trade-offs** uncovered during this investigation:

### Key Findings for Lava

1. **Critical Prerequisite — Lava Does Not Currently Render Real QR Codes**:
   - `QrMatrixCanvas` in `ui-identity/src/pairing/DevicePairingUi.kt:496–531` (shared by both `HostEnrollmentPanel` and `ShareContactCardDialog`) draws three finder squares and pseudorandom dots derived from `payload.hashCode()`. It is **not** an ISO/IEC 18004 QR code encoder.
   - Neither KScan nor any standard QR scanner can decode QR codes currently displayed by Lava. Replacing `QrMatrixCanvas` with a real KMP QR encoder is mandatory before end-to-end scanning can work.

2. **Critical Payload Density Finding — Multi-Device Contact Cards Can Exceed Practical QR Limits**:
   - **Device Pairing URIs** (`LavaRendezvous.formatPairingUri`, `core-sync/src/net/LavaRendezvous.kt:135–152`) are compact (~240–360 bytes), fitting comfortably in QR Version 10–14.
   - **Contact Card URIs** (`ContactCard.toUri()`, `core-identity/src/Identity.kt:798–816`) embed `activeDeviceSealAnnouncements` as **base64url-encoded JSON** (`&a=...`). Each active device adds ~550–750 characters. At 1 device (~900–1,200 bytes), a `136.dp` QR box (`PeerKeyringDialogs.kt:78`) yields ~1.1 dp/module—too dense for reliable camera scanning. At 3–4+ active devices, the URI can exceed **QR Version 40 capacity** (2,331 bytes at ECC-M / 2,953 bytes at ECC-L).

3. **Platform Coverage Matches Lava 1:1—With Important Desktop & Web Trade-offs**:
   - **Android & iOS**: Ideal fit. Android bundles `zxing-cpp` (`3.1.1`) + CameraX (`1.6.2`), fully offline and F-Droid friendly (`minSdk 24` vs Lava's `31`). iOS uses `AVFoundation` directly via Kotlin/Native platform interop.
   - **Desktop JVM (`KScan-jvm`)**: Pulls `org.bytedeco:javacv:1.5.14` and `org.bytedeco:opencv-platform:4.14.0-1.5.14` (native OpenCV binaries across OS/arch), significantly inflating desktop distribution size, while offering no torch/zoom and slow camera enumeration. Consider gating live Desktop camera scanning behind a target-specific dependency decision or offering image-file scanning (`scanImage` / paste) on Desktop.
   - **Web WasmJS (`KScan-wasm-js`)**: Uses browser `BarcodeDetector` and falls back by default to **jsDelivr CDN** (`barcode-detector@3.2.2` + `zxing-wasm@3.1.3`), which conflicts with offline-first / strict-CSP posture unless self-hosted via `KScanWeb`. Additionally, on Web `ScannerView` renders an HTML element stacked *above* the Compose Canvas, so custom viewfinder overlays cannot float on top of it.

4. **Host App Must Own Permissions**:
   - KScan does **not** request camera permissions. Lava's `app/androidApp/src/AndroidManifest.xml` currently declares no `<uses-permission android:name="android.permission.CAMERA"/>`, and `app/iosApp/src/Info.plist` has no `NSCameraUsageDescription`. Both must be added, along with runtime permission flows before composing `ScannerView`.

---

## 2. KScan Identity, Maturity, and Compatibility

| Attribute | Primary-Source Value | Source |
| :--- | :--- | :--- |
| **Maven Coordinate** | `io.github.ismai117:KScan:0.10.0` | Maven Central `maven-metadata.xml` |
| **Kotlin Package** | `org.ncgroup.kscan` | `common/commonMain/org/ncgroup/kscan/*.kt` |
| **Repository** | [`github.com/ismai117/KScan`](https://github.com/ismai117/KScan) | POM & GitHub API |
| **License** | Apache-2.0 | POM & GitHub API |
| **Latest Release** | `0.10.0` (published `2026-09-19`; 37 total versions, regular 1–3 month cadence: `0.8.1`, `0.9.1`, `0.9.2`, `0.10.0`) | Maven Central & GitHub releases |
| **Built With** | Kotlin `2.4.20`, Compose Multiplatform `1.12.0`, Gradle `9.4.1` | `KScan-0.10.0.module` & platform POMs |
| **Lava Toolchain** | Kotlin `2.5.0`, Compose Multiplatform `1.13.0`, Amper (`project.yaml`) | `config/common.module-template.yaml`, `config/compose.module-template.yaml` |
| **Android `minSdk`** | `24` (Lava `androidApp` uses `minSdk = 31`, `compileSdk = 37`) | `KScan-android-0.10.0.aar` manifest; `app/androidApp/module.yaml` |

### 2.1 Published KMP Targets vs. Lava Targets

| Lava Target (`ui-identity/module.yaml`) | KScan `0.10.0` Variant | Native/Platform Backend | Notes |
| :--- | :--- | :--- | :--- |
| `android` | `KScan-android` | CameraX `1.6.2` + `io.github.zxing-cpp:android:3.1.1` | Offline, no Google Play Services / ML Kit, ships consumer ProGuard rules |
| `iosArm64` | `KScan-iosarm64` | `AVFoundation` (Kotlin/Native cinterop) | No CocoaPods or SPM dependencies |
| `iosSimulatorArm64` | `KScan-iossimulatorarm64` | `AVFoundation` (Kotlin/Native cinterop) | Compiles for simulator; simulator has no live camera (`scanImage` still works) |
| `jvm` (Desktop) | `KScan-jvm` | `org.bytedeco:javacv:1.5.14` + `opencv-platform:4.14.0-1.5.14` + `com.google.zxing:core:3.5.4` | Heavy native binary footprint; no torch/zoom |
| `wasmJs` (Web) | `KScan-wasm-js` | Browser `BarcodeDetector` + optional `barcode-detector` / `zxing-wasm` polyfill | Requires HTTPS; HTML preview floats above Compose Canvas |

*(Note: KScan `0.10.0` also publishes `js`, and does **not** publish `iosX64`, `macos*`, or `linux*` native targets—none of which Lava targets. Amper consumes standard Maven Central artifacts with Gradle `.module` metadata, and KScan requires no Gradle plugin, though Amper multi-variant resolution for `KScan` should be verified in a prototype build.)*

---

## 3. Public API Surface (`org.ncgroup.kscan`)

Verified directly from extracted `io.github.ismai117:KScan:0.10.0` sources (`common/commonMain/org/ncgroup/kscan/`):

### 3.1 Entrypoints

```kotlin
@Composable
public fun ScannerView(
    codeTypes: List<BarcodeFormat>,
    modifier: Modifier = Modifier.fillMaxSize(),
    cameraId: String? = null,                    // web and desktop only
    scannerController: ScannerController? = null,
    filter: (Barcode) -> Boolean = { true },     // return false to ignore & keep scanning
    result: (BarcodeResult) -> Unit,
)

public expect fun scanImage(
    imageBytes: ByteArray,
    codeTypes: List<BarcodeFormat> = listOf(BarcodeFormat.FORMAT_ALL_FORMATS),
    filter: (Barcode) -> Boolean = { true },
    result: (BarcodeResult) -> Unit,
)
```

### 3.2 Data Types & Controller

- **`Barcode`** (`Barcode.kt`):
  `public data class Barcode(val data: String, val format: BarcodeFormat, val rawBytes: ByteArray)`  
  `rawBytes` preserves the underlying barcode bytes (falling back to `data` encoded as bytes where the platform decoder does not expose raw bytes).
- **`BarcodeFormat`** (`BarcodeFormat.kt`):
  Includes `BarcodeFormat.FORMAT_QR_CODE` (supported on all platforms), plus 1D/2D formats (`AZTEC`, `DATA_MATRIX`, `PDF417`, `CODE_128`, etc.) and `FORMAT_ALL_FORMATS`. Passing `listOf(BarcodeFormat.FORMAT_QR_CODE)` restricts decoding to QR codes only, improving frame decode speed and avoiding false positives from nearby 1D barcodes.
- **`BarcodeResult`** (`BarcodeResult.kt`):
  `sealed interface BarcodeResult` with two subtypes:
  - `BarcodeResult.OnSuccess(val barcode: Barcode)`
  - `BarcodeResult.OnFailed(val exception: Exception)`
  - **No `OnCanceled` subtype**: cancellation is owned by the host UI (e.g., closing a dialog or switching tabs, which disposes `ScannerView`).
- **`ScannerController`** (`common/commonMain/org/ncgroup/kscan/ScannerController.kt`):
  - Observable Compose state properties: `torchEnabled: Boolean`, `zoomRatio: Float`, `maxZoomRatio: Float`.
  - Methods: `setTorch(enabled: Boolean)`, `setZoom(ratio: Float)`.
  - Both methods are no-ops while `ScannerView` is not composed, and **Desktop supports neither torch nor zoom**.
  - **No `pause()` / `resume()` or `isScanning` state** on `ScannerController`.
- **Camera Discovery** (`CameraDevice.kt`, `CameraDevices.kt` on `jvm` and `webMain`):
  - `public data class CameraDevice(val id: String, val label: String)`
  - `public suspend fun availableCameras(): List<CameraDevice>` (Web camera labels may be blank until camera permission is granted; Desktop camera probing runs on `Dispatchers.IO`, can take several seconds, and briefly opens each camera index).

### 3.3 Runtime Semantics & Caveats

1. **Single-Shot Scanning with `filter`**:
   - `ScannerView` stops scanning upon the first match where `filter(barcode)` returns `true` and invokes `result(BarcodeResult.OnSuccess(barcode))`.
   - Returning `false` from `filter` silently discards the barcode and keeps scanning. This is ideal for gating by Lava URI prefix (`lava:pair?` vs `lava:user?`) so accidental scans of unrelated QR codes do not stall the scanner.
   - To scan again after a success (or after a rejected payload), the caller must re-key (`key(scanAttempt) { ScannerView(...) }`) or re-compose `ScannerView`.
2. **Built-In Frame Debounce**:
   - `scanner/RepeatedDetection.kt` requires two consecutive identical decodes (`required = 2`) before emitting a result, reducing spurious reads from motion blur.
3. **Lifecycle & Disposal**:
   - On Android, `ScannerView` binds CameraX to `LocalLifecycleOwner` and unbinds cleanly inside `DisposableEffect.onDispose`, releasing the camera when Circuit navigates away or switches tabs (`CAMERA_SCANNER` → `MANUAL_ENTRY`).
4. **Overlay Rendering & Web Stacking**:
   - `ScannerView` renders only the camera preview; viewfinder guides, torch buttons, and status text are built by the host app.
   - On Android, iOS, and Desktop, Compose overlays can be layered inside a `Box` over `ScannerView`.
   - On **Web (`wasmJs`)**, the preview is an HTML `<video>` element stacked *above* the Compose Canvas—custom Compose overlays cannot be drawn on top of it and must be placed beside/below the preview.
5. **Image Scanning Threading**:
   - `scanImage(imageBytes, ...)` decodes PNG/JPEG bytes on all platforms (useful for importing a screenshot or saved contact QR image). On iOS and Desktop it runs synchronously on the calling thread, so Lava should dispatch it on `Dispatchers.Default`.

---

## 4. Mapping KScan to Lava's Two Use Cases

### 4.1 Use Case A: Device Pairing (`lava:pair?...`)

**Existing Lava Architecture:**
- **Payload Generation**: `LavaDevicePairingCoordinator.generatePairingPayload()` (`core-sync/src/identity/LavaDevicePairingCoordinator.kt:146–180`) produces a `PairingPayloadState` whose `pairingUri` is formatted by `LavaRendezvous.formatPairingUri()` (`core-sync/src/net/LavaRendezvous.kt:135–152`):
  ```text
  lava:pair?r=<32-hex-token>&k=<130-hex-P256-pubkey>&exp=<epochMillis>&fp=<XXXX-XXXX-XXXX-XXXX>&sas=<XXXX-XXXX>[&addr=<wsUrl>][&pin=<tlsPin>]
  ```
  - Typical length: **~240–360 bytes** (QR Version 10–14 at ECC-M; easily scannable even at `154.dp`–`200.dp`).
  - *(Note: `core-identity/src/Identity.kt:162–179` also defines an older `PairingQRCode.generate` format `lava:pair?k=<base32>&r=...&t=<base36>`, whereas the active coordinator and UI use `LavaRendezvous.formatPairingUri` / `parsePairingUri`.)*
- **UI & Contract**:
  - `DevicePairingScreen.State.ScannerAuthorize` (`ui-contracts/src/DevicePairingScreen.kt`) already defines:
    - `Tab.CAMERA_SCANNER` and `Tab.MANUAL_ENTRY`
    - `isTorchEnabled: Boolean` and `Event.ToggleTorch`
    - `Event.ScanQrPayload(val uri: String)`
  - `DevicePairingScannerUi.kt:86–98` currently renders a static placeholder `CameraScannerViewfinder` (animated green scan line over a dark box) plus `QrUriSimulationInput` (a text field to paste `lava:pair?...`).

**How KScan Fits Device Pairing:**
- Replace the dark placeholder background inside `CameraScannerViewfinder` with `ScannerView(codeTypes = listOf(BarcodeFormat.FORMAT_QR_CODE), scannerController = controller, filter = { it.data.trim().startsWith("lava:pair?") }, result = ...)`.
- Sync `state.isTorchEnabled` with `controller.setTorch(state.isTorchEnabled)` via `LaunchedEffect(state.isTorchEnabled)` (and hide the torch button on Desktop where torch is unsupported).
- On `BarcodeResult.OnSuccess(barcode)`: dispatch `state.eventSink(DevicePairingScreen.Event.ScanQrPayload(barcode.data))`. Because `ScannerView` is single-shot, it stops automatically once a valid `lava:pair?` QR is read, transitioning cleanly to `AuthorizationConfirmationSection`.
- If `state.errorMessage` occurs (e.g., expired pairing payload), offer a "Scan Again" action that increments a `scanSessionKey` inside `key(scanSessionKey)` to restart `ScannerView`.
- Keep `QrUriSimulationInput` (or an "Import QR Image" button powered by `scanImage`) available as a fallback when no camera is present (Desktop without webcam, iOS Simulator, denied permission) and for automated Circuit UI tests (`DevicePairingCircuitTest`).

### 4.2 Use Case B: User Contact Exchange (`lava:user?...`)

**Existing Lava Architecture:**
- **Payload Generation**: `ContactCard.toUri()` (`core-identity/src/Identity.kt:798–816`):
  ```text
  lava:user?p=<personaId>&i=<base64Url(compactInception)>&n=<displayName>[&a=<base64Url(JSON(List<DeviceSealAnnouncement>))>][&r=<rendezvousHint>]
  ```
- **Parsing & Verification**: `ContactStore.importContactCardUri(uriOrText)` (`core-identity/src/ContactStore.kt:69–74`) calls `ContactCard.parse(uriOrText)` and cryptographically verifies the Persona `Inception` and every `DeviceSealAnnouncement` via `ContactCard.verify()`.
- **UI & Contract**:
  - `ShareContactCardDialog` (`ui-identity/src/keyring/PeerKeyringDialogs.kt:49–103`) displays `ContactCardQrBox(payload = uri, size = 136.dp)` alongside the URI text field and Copy Link button.
  - `ImportContactCardDialog` (`PeerKeyringDialogs.kt:215–268`) currently accepts **only** pasted text (`LavaTextArea`) — it has **no** camera scanner or QR image import tab yet.

**How KScan Fits User Contact Exchange:**
- Extend `ImportContactCardDialog` (or add a dedicated scan step/tab inside `PeerKeyringScreen.Dialog.Import`) with two input modes mirroring `DevicePairingScannerUi`:
  1. **Scan QR** (camera via `ScannerView`, plus optional "Choose Image" via `scanImage`):
     - `codeTypes = listOf(BarcodeFormat.FORMAT_QR_CODE)`
     - `filter = { val s = it.data.trim(); s.startsWith("lava:user?") || (s.startsWith("{") && s.endsWith("}")) }`
     - On `BarcodeResult.OnSuccess(barcode)`: feed `barcode.data` directly into `onImport(barcode.data)` (or populate `inputText` and trigger `ContactStore.importContactCardUri`).
  2. **Paste Link / JSON**: existing `LavaTextArea` fallback (primary default on platforms without camera permission/hardware).

**Critical Contact-Card QR Size Analysis:**

| Contact Card Variant | Approximate URI Length | Min QR Version (ECC-M / ECC-L) | Modules per Side | Scannability at `136.dp` |
| :--- | :--- | :--- | :--- | :--- |
| Minimal (`p` + `i` + `n`, no `&a=`) | ~300–450 bytes | v14–v17 / v11–v14 | 61–85 | Marginal–OK (~1.6–2.2 dp/module) |
| 1 active device (`&a=` JSON base64url) | ~900–1,200 bytes | v26–v30 / v21–v25 | 101–137 | **Too dense** (~1.0–1.3 dp/module); increase box to `>= 220–260.dp` |
| 3–4+ active devices (`&a=` JSON base64url) | ~2,300–3,200+ bytes | **Exceeds v40-M (2,331 B) / v40-L (2,953 B)** | >177 | **Cannot be encoded in a single QR code** |

**Mitigation Options for Contact Exchange QR Codes:**
1. **Enlarge `ContactCardQrBox`** in `ShareContactCardDialog` from `136.dp` to `220.dp–260.dp` (with generous quiet zone, >= 4 modules of white margin) so moderate payloads scan reliably.
2. **Make `&a=` compact or optional in QR mode**:
   - Either omit `&a=` (or include only the *current* device's seal announcement) in the QR variant while keeping the full URI for clipboard/file sharing—since `PersonaGraphReplicator` exchanges device announcements once peers connect; **or**
   - Encode `DeviceSealAnnouncement`s with CBOR + raw bytes instead of JSON-inside-base64url (Lava already depends on `kotlinx-serialization-cbor` in `libs.versions.toml:49`), cutting `&a=` size by ~40–50%.

---

## 5. Platform Setup, Security, and Packaging Considerations

### 5.1 Android (`app/androidApp`)
- **Manifest**: Add `<uses-permission android:name="android.permission.CAMERA" />` and `<uses-feature android:name="android.hardware.camera" android:required="false" />` to `app/androidApp/src/AndroidManifest.xml` (using `required="false"` preserves installability on Chromebooks/tablets without rear cameras).
- **Runtime Permission**: Request `Manifest.permission.CAMERA` via `ActivityResultContracts.RequestPermission` before composing `ScannerView`; show a clear rationale + "Open Settings" / "Paste Link" fallback if denied.
- **ProGuard / R8**: `KScan-android` AAR bundles consumer keep rules (`androidx.camera.**`) and `zxing-cpp` ships its own keep rules. No Google Play Services dependency is introduced.

### 5.2 iOS (`app/iosApp`)
- **Info.plist**: Add `NSCameraUsageDescription` to `app/iosApp/src/Info.plist` (e.g., *"Lava uses the camera to scan QR codes for device pairing and contact cards."*). Without this key, iOS terminates the app on camera access.
- **Runtime Permission**: Check/request `AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)` before composing `ScannerView`.
- **Simulator**: `iosSimulatorArm64` compiles cleanly, but live capture has no camera; detect simulator or denied camera and fall back to `scanImage` / paste input.

### 5.3 Desktop JVM (`app/desktopApp`)
- **Bundle Size Trade-off**: `KScan-jvm:0.10.0` depends on `org.bytedeco:javacv:1.5.14` and `org.bytedeco:opencv-platform:4.14.0-1.5.14` (`KScan-jvm-0.10.0.pom`), which pulls multi-platform native OpenCV jars (tens to ~100+ MB across OS/arch).
- **UX Reality on Desktop**: Desktop users rarely hold a phone QR code up to a laptop webcam; more commonly, **Desktop displays the QR code** (Host Enrollment or Share Contact Card) while **Mobile scans it**, or Desktop pastes a link / imports a QR image.
- **Recommendation**: Do **not** add `KScan` unconditionally to common `dependencies` in `ui-identity/module.yaml` without evaluating the `opencv-platform` footprint. Instead, declare a small `expect`/`actual` composable facade (`LavaQrScanner`) in `ui-identity`:
  - `dependencies@android` and `dependencies@ios`: depend on `io.github.ismai117:KScan:0.10.0` and delegate directly to `ScannerView` + `scanImage`.
  - `dependencies@jvm`: either omit KScan (use pure-JVM `com.google.zxing:core:3.5.4` for `scanImage` + paste fallback, saving ~100 MB of OpenCV natives), **or** opt into `KScan-jvm` only if Desktop webcam scanning is explicitly required (and exclude unneeded OS classifiers from `opencv-platform` in packaging).

### 5.4 Web WasmJS (`app/webApp`)
- **Offline / CSP Hygiene**: `KScanWeb` (`common/webMain/org/ncgroup/kscan/KScanWeb.kt`) defaults to fetching `barcode-detector@3.2.2` and `zxing-wasm@3.1.3` from `cdn.jsdelivr.net`. For Lava's local-first / zero-third-party-runtime posture:
  - Self-host those two static files under `app/webApp/resources/` and set `KScanWeb.barcodeDetectorPolyfillUrl` and `KScanWeb.zxingWasmUrl` at web startup (`app/webApp/src/main.kt`), **or** set both to `null` (relying on native `BarcodeDetector` where available and falling back to paste/image upload otherwise).
- **Layout Constraint**: On Web, render torch/cancel/status controls **outside** (below/beside) the `ScannerView` bounds because the HTML video preview overlays the Compose Canvas.

---

## 6. Recommended Integration Architecture

```mermaid
flowchart TD
    DP[DevicePairingScannerUi] -->|prefix lava:pair?| FACADE[LavaQrScanner Facade]
    PK[ImportContactCardDialog] -->|prefix lava:user?| FACADE
    FACADE -->|android / ios| KS[KScan ScannerView + scanImage]
    FACADE -->|jvm / wasmJs| FB[Platform Strategy: KScan or Image/Paste Fallback]
    FACADE -->|test fake| TEST[Deterministic Circuit UI Tests]
```

1. **Prerequisite #1 — Replace `QrMatrixCanvas`**:
   - Replace the mock `QrMatrixCanvas` in `ui-identity/src/pairing/DevicePairingUi.kt` with a real ISO/IEC 18004 QR code generator (e.g., pure-KMP Reed-Solomon QR matrix generator or a lightweight KMP QR-generation library) supporting configurable ECC level (ECC-M for pairing, ECC-L for denser contact cards) and a 4-module quiet zone.
2. **Prerequisite #2 — Bound Contact Card QR Payload Size**:
   - Ensure `ContactCard.toQrString()` stays reliably scannable (enlarge `ContactCardQrBox` to `>= 220.dp` and either trim/CBOR-encode `&a=` for QR output).
3. **Shared Scanner Abstraction (`LavaQrScanner`) in `ui-identity`**:
   - Encapsulates platform camera permission checking/requesting, `ScannerController` torch/zoom wiring, `key(scanAttempt)` re-arming, `filter` prefix gating, and graceful fallback when camera hardware/permission is unavailable.
   - Injectable or replaceable via a Compose `CompositionLocal` so `DevicePairingCircuitTest` and `PeerKeyringCircuitTest` remain 100% deterministic without hardware cameras.
4. **Add `KScan` Dependency Strategically**:
   - Add `kscan = "0.10.0"` (`io.github.ismai117:KScan`) to `libs.versions.toml`.
   - Start with `dependencies@android` and `dependencies@ios` (plus `dependencies@wasmJs` with self-hosted `KScanWeb` assets if web camera scanning is desired), and avoid pulling `opencv-platform` into `desktopApp` unless webcam scanning on Desktop is an explicit product requirement.

---

## 7. Open Questions / Verification Steps Before Implementation

1. **Amper Variant Resolution**: Verify in a local build that Amper resolves `io.github.ismai117:KScan:0.10.0` cleanly across `android`, `iosArm64`, `iosSimulatorArm64`, and (if enabled) `wasmJs` / `jvm` without Gradle-plugin assumptions.
2. **Kotlin 2.5.0 / Compose 1.13.0 Binary Compatibility**: KScan `0.10.0` was compiled with Kotlin `2.4.20` and Compose `1.12.0`. Forward binary compatibility is expected on JVM/Android and typically works on K/N & WasmJS within adjacent minor releases, but should be confirmed via `./kotlin build` on Android and iOS targets.
3. **QR Generation Library Selection**: Evaluate a companion KMP QR *generator* (since KScan is a *scanner* only) to replace `QrMatrixCanvas`.
