# 34. App Icons and Platform Variants (Android & iOS)

Date: 2026-12-20
Status: Accepted
Related: [0032. QR Generation (`QRose`), Camera Scanning (`KScan`), `ui-kit-qr`, and Compact Contact Card URIs](0032-qr-generation-and-scanning-architecture.md), [0033. Mobile Compact Shell, Touch UX, Action Sheets, and Cross-Platform iOS/Android Parity](0033-mobile-compact-shell-and-touch-ux.md)

## Context

Lava's brand mark is defined as `LavaLogoImageVector` in `ui-icons/src/LavaIcons.kt` (used in the center of `LavaQrCode` in `ui-kit-qr`): a layered purple-to-teal organic blob (`#7D89BD → #6ED3BF` and `#8134CF → #54CFB3` at ~85% opacity) containing a white (`#FFF4F4`) 3-node connected graph.

Previously, `app/androidApp` and `app/iosApp` shipped placeholder launcher icons without Android 13+ monochrome themed icon support or iOS 18+ Dark and Tinted home-screen variants. We need a unified, reproducible app icon pipeline that conforms to current Android and iOS platform guidelines.

## Decisions

### 1. Visual Composition Across Platform Variants

- **Default (Light) — Logo on Light**: Center the full-color Lava logo (layered gradient blob + white 3-node graph) on an opaque `#FFFFFF` background, matching its presentation inside `LavaQrCode`.
- **Android Monochrome (API 33+) & iOS Tinted (iOS 18+) — Blob with Cutout**: Use the boolean union of the two organic blob paths as a single solid silhouette with the 3-node graph knocked out as negative space (`union(blob1, blob2) \ nodes`). This preserves the recognizable Lava silhouette when tinted by Material You or iOS Tinted mode without overlap artifacts.
- **iOS Dark Mode (iOS 18+) — Color Logo on Dark**: Center the full-color Lava logo on an opaque dark charcoal background (`#1C1C1E`), aligning with iOS 18 dark home-screen surfaces while keeping the brand gradient vibrant.

### 2. Android Adaptive Icon Specification (`app/androidApp`)

- Canvas: `108dp × 108dp` vector drawables with artwork scaled and centered inside the `66dp` diameter safe zone (`~60dp × 57.8dp`).
- Layers wired in `res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`:
  - `<background>`: `@drawable/ic_launcher_background` (opaque `#FFFFFF`).
  - `<foreground>`: `@drawable/ic_launcher_foreground` (in `drawable-v24/`, using `aapt:attr` linear gradients for both blob layers + solid `#FFF4F4` 3-node graph).
  - `<monochrome>`: `@drawable/ic_launcher_monochrome` (single-path `#000000` blob silhouette with 3-node cutout).
- **Remove Legacy `mipmap-*dpi` PNGs**: Because `app/androidApp` targets `minSdk = 31` (Android 12), Android always renders `mipmap-anydpi-v26` adaptive icons. Legacy `mdpi`–`xxxhdpi` PNGs are removed to eliminate stale duplicates.

### 3. iOS App Icon Specification (`app/iosApp`)

- Populate all three universal `1024×1024` slots in `app/iosApp/src/Assets.xcassets/AppIcon.appiconset/Contents.json`:
  - **Default**: `app-icon-1024.png` (opaque `#FFFFFF` background, full-color logo centered at ~72% width).
  - **Dark**: `app-icon-dark-1024.png` (opaque `#1C1C1E` background, full-color logo centered at ~72% width).
  - **Tinted**: `app-icon-tinted-1024.png` (`#000000` background, `#FFFFFF` blob-with-cutout silhouette so iOS applies the user's tint color cleanly).

### 4. Reproducible Generator Script

- Maintain `scripts/generate-app-icons.py` as the single source of truth for deriving all Android XML drawables and iOS `1024×1024` PNGs from the canonical `LavaLogoImageVector` geometry (using Inkscape for boolean path union/difference and high-DPI PNG rasterization).

## Considered Options

- **Full-bleed gradient background vs. Logo on Light**: Rejected full-bleed gradient so the launcher icon stays visually identical to the Lava logo shown in QR codes and in-app branding.
- **Nodes-only monochrome vs. Blob with Cutout**: Rejected nodes-only because the organic blob silhouette is central to Lava's brand recognition on themed/tinted home screens.
- **Regenerate legacy Android `mipmap-*dpi` PNGs vs. Remove**: Removed legacy PNGs since `minSdk = 31` guarantees adaptive icon support on every supported device.
- **Commit platform assets only vs. Keep generator script**: Kept `scripts/generate-app-icons.py` so future logo or padding adjustments can regenerate all platform variants deterministically.

## Consequences

- **Positive**: Consistent Lava brand identity across Android (standard + Material You themed) and iOS (Light, Dark, Tinted); zero stale legacy PNGs; deterministic regeneration via `scripts/generate-app-icons.py`.
- **Negative**: Regenerating icons requires `python3` and `inkscape` installed locally (not needed for normal builds, since generated assets are committed).
