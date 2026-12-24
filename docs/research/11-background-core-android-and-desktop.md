# Research: Background Core Execution on Android and Desktop (Nucleus)

**Date:** 2026-12-24  
**Context:** Lava Runtime & Host Architecture — Primary-Source Investigation of Running `CoreGraph` (CRDT Persistence, Projections, LAN mDNS, and Hub Replication) in the Background When Inactive or in Standby on Android (`minSdk 31`, `compileSdk 37`) and When All Windows Are Closed in the System Tray on Desktop (`dev.nucleusframework` `3.0.x`)  
**Primary Sources:**
- **Lava Codebase:** `core-runtime/src/CoreGraph.kt`, `core-foundation/src/di/CoreConfig.kt`, `core-foundation/src/di/CoreLifecycle.kt`, `core-foundation/src/storage/LavaDatabase.kt` (+ `.android.kt`, `.jvm.kt`), `core-sync/src/net/LavaNetworkRoomManager.kt`, `ui-app/src/ui/di/AppGraph.kt`, `ui-app/src/ui/App.kt`, `ui-app/src/net/HubPlyController.kt`, `ui-app/src/net/LavaHubLinkLoom.kt`, `ui-app/src@android/di/AndroidAppGraph.kt`, `ui-app/src@android/net/AndroidMdnsWebSocketClientLoom.kt`, `ui-app/src@android/net/LocalNetworkPermission.kt`, `ui-app/src@jvm/di/JvmAppGraph.kt`, `ui-app/src@jvm/net/MdnsWebSocketMeshLoom.kt`, `app/androidApp/{module.yaml,src/AndroidManifest.xml,src/LavaApplication.kt,src/MainActivity.kt}`, `app/desktopApp/{module.yaml,src/main.kt,src/LavaDesktopApp.kt}`, `libs.versions.toml`, `docs/adr/0015-metro-di-and-multiplatform-app-graph.md`, `docs/adr/0021-nucleus-desktop-shell-and-lava-uikit.md`, `docs/adr/0023-bootstrap-and-onboarding-lifecycle.md`.
- **Android Platform Primary Sources (fetched 2026-12-24):**
  - [Optimize for Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)
  - [App Standby Buckets](https://developer.android.com/topic/performance/appstandby)
  - [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
  - [Restrictions on starting a foreground service from the background](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
  - [Behavior changes: Apps targeting Android 15 or higher](https://developer.android.com/about/versions/15/behavior-changes-15)
  - [Behavior changes: All apps (Android 15)](https://developer.android.com/about/versions/15/behavior-changes-all)
  - [Behavior changes: All apps (Android 14)](https://developer.android.com/about/versions/14/behavior-changes-all) & [Android 14 summary](https://developer.android.com/about/versions/14/summary)
  - [Behavior changes: All apps (Android 13)](https://developer.android.com/about/versions/13/behavior-changes-all) & [Notification runtime permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission)
  - [Data transfer background task options](https://developer.android.com/develop/background-work/background-tasks/data-transfer-options), [User-initiated data transfer](https://developer.android.com/develop/background-work/background-tasks/uidt), [Define work requests (WorkManager)](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work), [`PeriodicWorkRequest`](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest)
  - [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission)
  - [`NsdManager`](https://developer.android.com/reference/android/net/nsd/NsdManager), [`WifiManager`](https://developer.android.com/reference/android/net/wifi/WifiManager), [`WifiManager.MulticastLock`](https://developer.android.com/reference/android/net/wifi/WifiManager.MulticastLock)
- **Desktop / Nucleus / OS Primary Sources (inspected 2026-12-24):**
  - Extracted Maven sources for `dev.nucleusframework:nucleus.nucleus-application:{3.0.0,3.0.9}`, `nucleus.window-runtime:3.0.0`, `nucleus.tray:3.0.9`, `nucleus.autolaunch:3.0.9`, `nucleus.energy-manager:3.0.9`, `nucleus.system-info:3.0.9`.
  - [Nucleus Framework README](https://github.com/NucleusFramework/Nucleus) & [Migration from 2.x](https://nucleusframework.dev/en/docs/migrate/from-2.x).
  - [Apple Energy Efficiency Guide for Mac Apps — App Nap](https://developer.apple.com/library/archive/documentation/Performance/Conceptual/power_efficiency_guidelines_osx/AppNap.html).

---

## 1. Executive Summary

Keeping Lava's `CoreGraph` alive in the background is **architecturally straightforward on Desktop/Nucleus** and **feasible—but sharply constrained by OS power policy—on Android**. Both platforms benefit from the fact that Lava already separates headless `CoreGraph` (`@SingleIn(CoreScope::class)`) from UI-scoped `AppGraph` (`@SingleIn(AppScope::class)`), but **four existing codebase assumptions** currently prevent clean background operation on either platform.

### Key Findings

1. **Desktop (Nucleus `3.0.x`) Already Supports Zero-Window Tray Execution—Without AWT:**
   - Nucleus runs on the no-AWT **Tao** backend (`nucleus.window-runtime`). Compose Desktop's built-in `androidx.compose.ui.window.Tray` and `java.awt.SystemTray` are **explicitly unsupported and deadlock-prone on macOS** (`NucleusApplicationScope.kt`).
   - Instead, Nucleus ships first-party native JNI modules (latest stable **`3.0.9`**; Lava currently pins `3.0.0`): `nucleus.tray` (Win32, macOS `NSStatusItem`, Linux `StatusNotifierItem` + `DBusMenu`), `nucleus.autolaunch` (start-at-login + `wasStartedAtLogin(args)`), `nucleus.energy-manager`, and `nucleus.system-info` (`ConnectivityMonitor.changes()`).
   - `runTaoComposeLoop` (`TaoApplicationCompose.kt`) keeps the process alive with **zero open windows** until `exitApplication()` is called. Combined with `NucleusApplicationScope.isQuitting`, `dockIconFollowsWindows = true` (macOS), and `SingleInstanceRestoreEffect`, Lava can close/dispose all windows to the tray while `CoreGraph` keeps replicating continuously in the same JVM process.

2. **Android Cannot Keep an Always-On Core Alive with `LavaApplication` Alone—and `dataSync` FGS Is a Trap:**
   - On Android 14+, cached processes have background work disallowed; on Android 15+, **network calls outside an active component lifecycle fail immediately with `UnknownHostException` or socket `IOException`**.
   - Even with a Foreground Service (FGS), **Android 15 (API 35+) caps `dataSync` FGS at 6 hours per 24-hour window** (`Service.onTimeout`) and **bans starting `dataSync` FGS from `BOOT_COMPLETED`**. `dataSync` cannot back an always-on P2P core.
   - **Doze Mode** (phone in standby) suspends network access, ignores wake locks, and halts `JobScheduler`/`WorkManager` between maintenance windows **unless the app is on the battery-optimization exemption list** (`PowerManager.isIgnoringBatteryOptimizations`).
   - Consequently, Android requires a **two-mode background design**:
     - **Default (Battery-Friendly / Play-Safe):** Periodic `WorkManager` sync windows (minimum 15-minute interval, runs in Doze maintenance windows) + immediate catch-up when returning to foreground (and optional push wakeups via Hub/UnifiedPush/FCM in the future).
     - **Opt-In "Always-On Background Sync" Mode:** A single-process `Application`-owned `CoreGraph` promoted by a `ForegroundService` (`connectedDevice` or `specialUse`—*not* `dataSync`), paired with a user-guided battery-optimization exemption (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) when true standby/Doze continuity is desired.

3. **Four Lava Core Prerequisites Must Be Fixed Before Either Platform Goes Background:**
   - **Premature `Loom` teardown on `AppGraph.close()`:** Both `AndroidAppGraph.kt:280–282` and `JvmAppGraph.kt:161–163` register `activeLoom` to close on `appGraph.lifecycle` (in addition to `CoreGraph.close()`). Disposing the UI graph would kill networking even while `CoreGraph` stays alive.
   - **Coupled `(CoreGraph, AppGraph)` construction:** `AndroidAppGraphs.create` and `JvmAppGraphs.create` always build both graphs together, preventing a headless background start (`Service`, `Worker`, or login-to-tray Desktop launch) from spinning up `CoreGraph` without Circuit/UI bindings.
   - **Battery-hostile room liveness timings:** `LavaNetworkRoomManager.kt:552–557` hardcodes `HeartbeatConfig(interval = 500.milliseconds, timeout = 1500.milliseconds, reconnectWindow = 1500.milliseconds)` per active room, plus `SOLO_HOST_REJOIN_INTERVAL = 10.seconds` (`:809`) and a `100.milliseconds` retry loop (`:631`). In background/standby, 500 ms heartbeats prevent radio sleep and cause constant `HostLost` churn across brief throttling or sleep/wake pauses.
   - **No network/sleep-wake lifecycle hooks and no explicit SQLite WAL/busy_timeout:** `LavaDatabase.kt` opens a single `SQLiteConnection` via `BundledSQLiteDriver().open(fileName)` without explicit `PRAGMA journal_mode=WAL` or `PRAGMA busy_timeout`, and `CoreGraph` exposes no `setBackgroundMode(...)` or `onNetworkChanged()` / `onSystemWake()` signal to re-probe peers or relax heartbeats.

---

## 2. Current Lava Core & Host Lifecycle Audit

Inspecting Lava's current runtime reveals how close—and where exactly—the codebase falls short of background execution.

| Layer / File | Current Behavior | Impact on Background Execution |
| :--- | :--- | :--- |
| **`CoreGraph`** (`core-runtime/src/CoreGraph.kt:44–97`) | Clean `@SingleIn(CoreScope::class)` Metro graph owning `DurableStore`, `LavaDatabase`, `Loom`, Domain Stores, `NetworkRoomManager`, `SyncCoordinator`, `ProjectionPipeline`, `CoreLifecycle`. Has `start()` and `suspend fun close()`. | Strong foundation: zero UI or Compose dependency. Missing `pause`/`resume`/power-profile hooks and network-change re-probe API. |
| **`AppGraph`** (`ui-app/src/ui/di/AppGraph.kt:22–42`) | `@SingleIn(AppScope::class)` composing `@Includes coreGraph: CoreGraph`. Owns `Circuit`, `AppBootstrap`, `AppLifecycle`, `TreeViewStateStore`, `WorkbenchWindowCoordinator`. | Cleanly separable from `CoreGraph`—UI graph could theoretically be created on window/Activity open and disposed when hidden/closed. |
| **Platform Graph Builders** (`AndroidAppGraph.kt:209–285`, `JvmAppGraph.kt:100–166`) | Always construct `Pair<CoreGraph, AppGraph>` together. **Lines `280–282` (Android) and `161–163` (JVM) register `activeLoom.close()` on `appGraph.lifecycle`!** | **Blocker:** Closing `AppGraph` closes `Loom` out from under `CoreGraph`. Also prevents headless `CoreGraph`-only startup (e.g., Android `WorkManager` / `BOOT_COMPLETED` / Desktop login-in-tray). |
| **Android Host** (`LavaApplication.kt`, `MainActivity.kt`, `AndroidManifest.xml`) | Builds `(coreGraph, appGraph)` in `Application.onCreate()`, calls `coreGraph.start()` inside `resolveInitialScreen`, has no `<service>`, no `WorkManager`, no `WakeLock`/`MulticastLock`, and puts teardown in `Application.onTerminate()` (never invoked on real Android devices). | Process becomes cached seconds after `MainActivity` leaves foreground; Android 14+ halts background work and Android 15+ fails all sockets (`UnknownHostException`/`IOException`). |
| **Android Networking** (`AndroidMdnsWebSocketClientLoom.kt`, `HubPlyController.kt`, `LocalNetworkPermission.kt`) | Uses `NsdManager` (client discovery + outbound pinned-TLS WebSocket via Kuilt `MDNSServiceDiscoverer`) + `LavaHubLinkLoom` (Ktor WebSocket to Hub). Declares `ACCESS_LOCAL_NETWORK` (`AndroidManifest.xml:6`). No `MulticastLock`, no `ConnectivityManager.NetworkCallback`. | On Android 12/early-13, `NsdManager` needs `MulticastLock`; in background, `NsdManager` does not auto-hold multicast; network switches (Wi-Fi ↔ cellular) aren't observed to kick reconnects. |
| **Desktop Host** (`app/desktopApp/src/main.kt`, `LavaDesktopApp.kt`) | Calls `nucleusApplication(args, enableSingleInstance = !options.multipleInstances)`, builds `(coreGraph, appGraph)` inside `produceState`, passes `onCloseRequest = onExit` (which calls `closeOnce()` + `exitApplication()`), hardcodes `focusTrigger = 0`. | Closing the main window immediately shuts down `CoreGraph` and exits the JVM. No tray icon, no `isQuitting` distinction, no `SingleInstanceRestoreEffect`, no login auto-launch. |
| **Sync Room Liveness** (`LavaNetworkRoomManager.kt:470–633, 809`) | `HeartbeatConfig(interval = 500.ms, timeout = 1500.ms, reconnectWindow = 1500.ms)`, `SOLO_HOST_REJOIN_INTERVAL = 10.s`, `delay(100.ms)` on `electLobby` failure. `CoreConfig.electionPriority` is `DESKTOP = 100`, `MOBILE = 50` (`CoreConfig.kt:6–11`). | 500 ms heartbeats drain mobile battery and guarantee `HostLost` storms across brief standby/throttling; 100 ms error spin burns CPU when offline. Good news: `PlatformPriority` already favors Desktop over Mobile as room host. |
| **Local Storage** (`LavaDatabase.kt:18–83`, `.android.kt`, `.jvm.kt`) | Single `SQLiteConnection` via `BundledSQLiteDriver().open(fileName)`, serialized in-process by a `Mutex`. No explicit `PRAGMA journal_mode=WAL` or `PRAGMA busy_timeout`. | Strongly favors **single-process** `CoreGraph` ownership (one process opens `lava.db`). Adding WAL + `busy_timeout` is still good hygiene for crash durability and safe concurrent reads if ever needed. |

---

## 3. Cross-Platform Core Architecture: Background-Aware `CoreGraph`

Before adding platform-specific services or tray UI, `CoreGraph` itself should become **host-lifecycle-aware** without leaking Android or Desktop APIs into `core-*` modules:

1. **Split `CoreGraph` Creation from `AppGraph` Creation:**
   - Provide `AndroidCoreRuntime.create(...)` / `JvmCoreRuntime.create(...)` returning a standalone `CoreGraph` (with `activeLoom` closed **only** by `CoreGraph.close()` via `CoreLifecycle`, removing the duplicate registration on `appGraph.lifecycle` in `AndroidAppGraph.kt:280–282` and `JvmAppGraph.kt:161–163`).
   - Move `isFirstLaunch()` / identity-presence check into `CoreGraph` (or a `CoreScope` helper) so a background host (`Service`, `Worker`, or Desktop tray-at-login) can safely call `coreGraph.start()` **only when an identity/Local Vault is already initialized**, preserving ADR-0023's lazy-onboarding guarantee.
   - `AppGraph` becomes a pure UI attachment (`AppGraph.Factory.create(coreGraph)`) that can be created and disposed independently of `CoreGraph` (or retained across window hide/show on Desktop, see §5.3).

2. **Introduce a `CoreExecutionMode` (Power / Liveness Profile) on `CoreGraph`:**
   - **`Foreground`** (UI visible): current interactive latencies—fast heartbeats (e.g., 1–2 s), live `RoomPresenceReplicator` cursors/carets, active LAN mDNS discovery + Hub WebSocket.
   - **`BackgroundConnected`** (Desktop window closed in tray; Android opt-in Always-On FGS):
     - Relax `HeartbeatConfig` substantially (e.g., 15–30 s interval, 45–90 s timeout, or transport-level WebSocket ping/pong) and lower `electionPriority` on mobile/background peers so an active Desktop peer remains room host.
     - Suppress ephemeral `PresenceService` cursor broadcasts when no editor is open.
     - Back off `SOLO_HOST_REJOIN_INTERVAL` (e.g., 60 s+ or event-driven on network/peer discovery) and replace the `100.ms` failure spin (`LavaNetworkRoomManager.kt:631`) with exponential backoff + jitter (e.g., 250 ms → 30 s) that resets immediately on connectivity events.
   - **`SyncBurst`** (Android `WorkManager` periodic or push-triggered wakeup):
     - Start `CoreGraph` (if not already running), connect Hub + available LAN plies, wait for `KeyedQuilter` / `UserCatalog` / `SharedRoot` / `Document` replication to reach quiescence (or a bounded deadline such as 30–60 s), run `ProjectionPipeline.catchUp()`, flush SQLite, and cleanly quiesce network rooms (`pauseSync()`).

3. **Add `onConnectivityChanged()` and `onSystemWake()` Signals to `CoreGraph`:**
   - Platform hosts observe OS network changes (Android `ConnectivityManager.NetworkCallback`, Desktop `nucleus.system-info` `ConnectivityMonitor.changes()`) and wake events, notifying `CoreGraph` to reset reconnect backoff, recycle half-open TCP/WebSocket sockets, and call `restartSoloHostRooms()` / re-probe mDNS.

4. **SQLite Hygiene (`LavaDatabase`):**
   - Execute `PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA busy_timeout=5000;` on non-in-memory `openDriverConnection` (`Android` and `JVM`) for safer crash recovery when Android kills a background process without calling `onTerminate()`.

---

## 4. Android: Background & Standby Execution (`minSdk 31`, `compileSdk 37`)

### 4.1 Why `LavaApplication` + Plain Coroutines Cannot Work

Android aggressively restricts background processes across four independent mechanisms:

1. **Cached App Resource Enforcement (Android 14+):** Shortly after an app has no active foreground component (`Activity`, started/bound `Service`, or active `JobScheduler`/`WorkManager` job), the process enters the cached state and background work is disallowed until a component re-enters an active lifecycle state ([Android 14 summary](https://developer.android.com/about/versions/14/summary)).
2. **Background Network Access Restrictions (Android 15+):** Applies to **all apps regardless of `targetSdk`**: *"apps that start a network request outside of a valid process lifecycle receive an exception. Typically, an `UnknownHostException` or other socket-related `IOException`"* ([Android 15 behavior changes — all apps](https://developer.android.com/about/versions/15/behavior-changes-all)). Keeping coroutines running inside `LavaApplication.applicationScope` after `MainActivity` backgrounds will immediately fail on Android 15+.
3. **App Standby Buckets (API 28–36+):** Android classifies apps into `Active`, `Working set`, `Frequent`, `Rare`, and `Restricted` (API 31+, entered after 8 days without user interaction on Android 13+ unless exempt). In `Rare`, internet access is limited; in `Restricted`, jobs run at most once per day in a 10-minute batched window with other jobs and alarms are capped at 1/day. An app stays in `Active` while running a long-running foreground service, and is exempt from `Restricted` when the user designates it as "Unrestricted" in battery settings ([App Standby Buckets](https://developer.android.com/topic/performance/appstandby)).
4. **Doze Mode (Phone Standby):** When the device is unplugged, stationary, and screen-off, Doze ([Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)):
   - **Suspends network access**;
   - **Ignores wake locks** (`PowerManager.PARTIAL_WAKE_LOCK`);
   - Defers standard `AlarmManager` alarms (`setExact`, `setWindow`) to periodic maintenance windows;
   - Performs **no Wi-Fi scans**;
   - Halts sync adapters and **`JobScheduler` / `WorkManager`** (since WorkManager delegates to `JobScheduler`).

> **Crucial takeaway:** A Foreground Service alone prevents **cached-process freezing and Android 15 background network cutoffs** while the screen is off or another app is active, **but does NOT bypass Doze Mode**. Once the phone enters deep standby (Doze), even an active Foreground Service loses network access and wake locks unless the app is exempted from battery optimizations.

### 4.2 Foreground Services (FGS) on Android 12–16+

Since Android 14 (API 34), every FGS must declare an `android:foregroundServiceType` in `AndroidManifest.xml`, hold `FOREGROUND_SERVICE` plus the type-specific `FOREGROUND_SERVICE_<TYPE>` permission, and (for Play Store distribution) declare the type in Play Console ([Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)).

#### FGS Type Suitability Matrix for Lava

| FGS Type | Required Permission & Prerequisites | Android 15+ Limits | Fit for Lava Always-On Core |
| :--- | :--- | :--- | :--- |
| **`dataSync`** | `FOREGROUND_SERVICE_DATA_SYNC` (no extra prereqs) | **6-hour total limit per 24-hour period** (`Service.onTimeout(int, int)` → must `stopSelf()` within seconds or OS throws an internal exception). **Cannot start from `BOOT_COMPLETED`** (`ForegroundServiceStartNotAllowedException`). ([Android 15 behavior changes](https://developer.android.com/about/versions/15/behavior-changes-15)) | **Unsuitable** for always-on sync. Only viable for bounded sync sessions. |
| **`connectedDevice`** | `FOREGROUND_SERVICE_CONNECTED_DEVICE` + at least one of: `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NFC`, `TRANSMIT_IR`, or runtime BT/UWB/USB grant. | **Not** subject to the 6-hour timeout and **not** on the Android 15 `BOOT_COMPLETED` ban list. | **Plausible for LAN/P2P peer sync** (described as *"interactions with external devices that require a Bluetooth, NFC, IR, USB, or network connection"*). Declaring `CHANGE_WIFI_MULTICAST_STATE` satisfies its prerequisite. **Unverified:** Play Console reviewer acceptance for pure Wi-Fi/LAN P2P peers without BT/USB hardware. |
| **`remoteMessaging`** | `FOREGROUND_SERVICE_REMOTE_MESSAGING` | Not on the 6-hour or `BOOT_COMPLETED` ban lists. | **Poor semantic fit** — defined narrowly as *"transfer text messages from one device to another"* for cross-device messaging continuity. |
| **`specialUse`** | `FOREGROUND_SERVICE_SPECIAL_USE` + `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="..."/>` inside `<service>`. | Not on the 6-hour or `BOOT_COMPLETED` ban lists. | **Viable catch-all** for local-first P2P CRDT replication / LAN mesh hosting, **requires Play Console review justification** for Play Store builds (no review barrier for F-Droid/sideload). |
| **`systemExempted`** | `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` + Device/Profile Owner, VPN, `SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM`, etc. | Throws `ForegroundServiceTypeNotAllowedException` if prerequisites are not met. | **Not usable** for a normal app (unless Lava were a VPN, which it is not). |

#### Background FGS Start Restrictions & Notifications

- **Starting FGS from Background (API 31+):** Prohibited by default (`ForegroundServiceStartNotAllowedException`), **except** under documented exemptions ([FGS background start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)):
  - App transitions from a visible `Activity` (user starts/enables background mode while in Lava);
  - User taps a notification or widget;
  - Device receives `ACTION_BOOT_COMPLETED` / `ACTION_LOCKED_BOOT_COMPLETED` / `ACTION_MY_PACKAGE_REPLACED` (**allowed** for `connectedDevice`/`specialUse`, **blocked** for `dataSync` on Android 15+);
  - **User has turned off battery optimizations for the app**;
  - Receiving a high-priority FCM message.
- **Notifications & User Control (API 33–34+):**
  - Android 13 (API 33+) requires runtime permission `POST_NOTIFICATIONS` to display the FGS notification in the drawer; if denied, the FGS still runs and appears in Android's **Task Manager** ("Active apps"), where the user can force-stop it ([Notification runtime permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission), [Android 13 behavior changes](https://developer.android.com/about/versions/13/behavior-changes-all)).
  - Android 13/14+ makes `FLAG_ONGOING_EVENT` (`setOngoing(true)`) FGS notifications **user-dismissible** from the drawer when unlocked (though still protected from "Clear all" and visible in Task Manager) ([Android 14 behavior changes](https://developer.android.com/about/versions/14/behavior-changes-all)). Lava should provide a clear "Pause background sync" action button on the notification and gracefully handle user-initiated stop from Task Manager.

### 4.3 Surviving Phone Standby (Doze) & Alternative Background Primitives

#### 1. Battery Optimization Exemption (The Only Way to Keep Live Sockets Through Deep Doze)

Per [Optimize for Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby):
- An exempted app *"can use the network and hold partial wake locks during Doze and App Standby"*, and is also exempt from background FGS start restrictions and the `Restricted` standby bucket.
- **Other restrictions still apply:** standard `AlarmManager` alarms still do not fire in Doze.
- Check status via `PowerManager.isIgnoringBatteryOptimizations(packageName)`.
- **Two UX / Distribution Paths:**
  - **Safe for all stores (recommended default):** Direct the user from Lava's Settings UI to `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` (no special manifest permission required) with clear instructions to select "Unrestricted" for Lava.
  - **Direct system dialog (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`):** Requires `<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"/>`. Google Play policy prohibits requesting direct exemption unless core functionality is adversely affected (acceptable examples include instant messaging/chat apps that cannot use FCM or whose core function Doze breaks; **Play reviewer approval for a P2P CRDT sync app is unverified**). F-Droid and direct APK builds are unaffected by Play policy.

> **Battery Warning:** Holding a `PowerManager.PARTIAL_WAKE_LOCK` continuously prevents the phone's SoC from sleeping and drains battery rapidly. Even when battery-exempt, an always-on FGS should **not** hold a permanent `PARTIAL_WAKE_LOCK`; instead, rely on TCP/WebSocket keepalives (long intervals, e.g., 60–180 s, or OS TCP keepalive), acquire a short timed `PARTIAL_WAKE_LOCK` only while actively merging CRDT bursts / committing SQLite, and let the CPU idle between packets. (Note: `WifiManager.WIFI_MODE_FULL_HIGH_PERF` was deprecated in API 34 and mapped to `WIFI_MODE_FULL_LOW_LATENCY` per [`WifiManager`](https://developer.android.com/reference/android/net/wifi/WifiManager); neither should be held continuously in standby.)

#### 2. `WorkManager` (Battery-Friendly Periodic Sync)

- `PeriodicWorkRequest` enforces a **15-minute minimum interval** (`PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS` = 900,000 ms) ([`PeriodicWorkRequest`](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest)).
- Supports `Constraints(requiredNetworkType = NetworkType.CONNECTED)` (or `UNMETERED` for Wi-Fi-only sync).
- Because `WorkManager` delegates to `JobScheduler`, it **pauses during Doze and executes during Doze maintenance windows** ([Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)).
- **Expedited Work (`setExpedited(...)`):** Suitable for short (< a few minutes) immediate sync bursts (e.g., flushing pending local edits right after the user leaves the app), governed by a system quota and *"less likely"* to be deferred by Doze/Battery Saver ([Define work requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work)). Cannot be scheduled for a future time.

#### 3. User-Initiated Data Transfer (UIDT) Jobs (API 34+)

- Uses `JobInfo.Builder.setUserInitiated(true)` with `<uses-permission android:name="android.permission.RUN_USER_INITIATED_JOBS"/>` and `setRequiredNetwork(...)` ([User-initiated data transfer](https://developer.android.com/develop/background-work/background-tasks/uidt), [Data transfer options](https://developer.android.com/develop/background-work/background-tasks/data-transfer-options)).
- Intended for **explicitly user-triggered** long transfers (e.g., "Sync all Roots / Media now" button) requiring a progress notification—**not** for autonomous background standby sync.

#### 4. `AlarmManager` & Push Wakeups (Future Hub Enhancement)

- `AlarmManager.setAndAllowWhileIdle()` / `setExactAndAllowWhileIdle()` still fire during Doze (throttled by the OS), and `setAlarmClock()` exits Doze briefly ([Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)), but alarms are a poor substitute for WorkManager/push for continuous replication.
- **For Hub-connected Android devices (zero-battery standby wakeup):** If a Lava Hub relays changes when peers edit a shared `Root`, the Hub can send a wakeup signal—via **FCM v2** (`RemoteNotification` for user-visible alerts, `BackgroundSync` for silent sync, [Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)) or **UnifiedPush** (for self-hosted / F-Droid / de-Googled Android)—triggering a short `WorkManager` sync burst without maintaining a 24/7 socket in standby. This does *not* cover pure offline LAN-only peers (which require either WorkManager windows or the Always-On FGS).

### 4.4 Local Network, `NsdManager`, `MulticastLock`, and `ACCESS_LOCAL_NETWORK`

1. **`NsdManager` & `MulticastLock`:**
   - Per [`NsdManager`](https://developer.android.com/reference/android/net/nsd/NsdManager): before Android 13 **T Extensions 7**, apps **must** manually acquire a `WifiManager.MulticastLock` (`CHANGE_WIFI_MULTICAST_STATE`) to receive mDNS packets even in the foreground.
   - Starting from **T Extensions 7**, Android automatically manages multicast reception for **foreground** apps, and explicitly warns: *"Background apps should still avoid taking the lock unless absolutely necessary to minimize battery impact."*
   - Lava's `AndroidMdnsWebSocketClientLoom` currently does **not** acquire a `MulticastLock`. On `minSdk 31–32` (Android 12) and in background FGS sync on any API level, LAN mDNS discovery will silently miss advertisements unless a scoped `MulticastLock` is acquired during discovery windows (and released when idle to avoid battery drain from wakeups on every multicast packet on the Wi-Fi LAN).
   - Note also that `AndroidMdnsWebSocketClientLoom` is currently **client-only** (discovers peers via `NsdManager` and dials them; it does not host an embedded WSS server like Desktop's `MdnsWebSocketMeshLoom`). For Android-to-Android background LAN sync without a Desktop peer or Hub, hosting an embedded server + `NsdManager.registerService` would also be required.
2. **`ACCESS_LOCAL_NETWORK` (Android 17 / API 37):**
   - Per [Local network permission](https://developer.android.com/privacy-and-security/local-network-permission): enforced for apps with **`targetSdk >= 37`** (Android 17); apps targeting `< 37` with `INTERNET` receive an implicit grant.
   - Covers **all** local-network outgoing/incoming TCP and UDP unicast/multicast/broadcast across all socket APIs (including Ktor/OkHttp/JmDNS), failing with TCP timeout or `EPERM` on UDP when denied.
   - Lava already declares `android.permission.ACCESS_LOCAL_NETWORK` (`AndroidManifest.xml:6`) and gates `mdnsLoom` on `localNetworkAccess` (`AndroidAppGraph.kt:129`, `LocalNetworkPermission.kt`).
   - Note: The official doc does **not** specify any separate "background local network" permission (unlike location); once granted at runtime in `MainActivity`, local network access applies to background FGS/Workers too (*inference from absence of a separate background permission in the spec — verify empirically on Android 17 emulator/device*).
   - `NsdManager` with `DiscoveryRequest.FLAG_SHOW_PICKER` avoids `ACCESS_LOCAL_NETWORK` only for one-shot user-picked devices—unsuitable for continuous background sync.

### 4.5 Recommended Android Process & Component Architecture

**Use a Single Process (`Application`-Owned `CoreGraph`), NOT a Separate `:core` Process:**
- Because `LavaDatabase` wraps a single `Mutex`-serialized `SQLiteConnection` and `CoreGraph` exposes live in-memory `StateFlow`/`SharedFlow` projections (`DocumentStore`, `TreeStore`, `SyncCoordinator`), keeping `Activity`, `ForegroundService`, and `WorkManager` workers in **one process** avoids IPC serialization overhead, avoids cross-process SQLite lock contention, and allows `MainActivity` to bind instantaneously to the already-warm `CoreGraph` when the user reopens the app.
- **Component Lifecycle Responsibilities:**
  - **`LavaApplication`:** Lazily holds a process-scoped `CoreRuntimeHolder` (`CoreGraph` singleton created on demand by `MainActivity`, `LavaSyncService`, or `LavaSyncWorker`). Does **not** depend on `onTerminate()`.
  - **`MainActivity`:** Attaches `AppGraph` (Circuit UI) to `CoreGraph`. Uses `ProcessLifecycleOwner` (or `Activity` `onStart`/`onStop` ref-counting) to switch `CoreGraph` between `CoreExecutionMode.Foreground` and `BackgroundConnected` / `Idle`, and triggers an expedited `WorkManager` flush when backgrounded if Always-On mode is disabled.
  - **`LavaSyncWorker` (`CoroutineWorker`):** Default background mode. Runs periodically (`PeriodicWorkRequest`, 15–60 min, `NetworkType.CONNECTED`), boots `CoreGraph` if needed, executes a bounded `SyncBurst`, runs `ProjectionPipeline.catchUp()`, and returns `Result.success()`.
  - **`LavaSyncService` (`Service`, opt-in Always-On mode):** Started via `ContextCompat.startForegroundService(...)` when the user enables "Always-On Background Sync" in Settings (and optionally restarted on `ACTION_BOOT_COMPLETED` / `ACTION_MY_PACKAGE_REPLACED`). Declares `foregroundServiceType="connectedDevice"` (with `CHANGE_WIFI_MULTICAST_STATE`) or `specialUse` (decision depends on Play Store vs F-Droid target and Play review feedback—**not** `dataSync`). Registers a `ConnectivityManager.NetworkCallback` to notify `CoreGraph.onConnectivityChanged()`, shows a low-importance notification with sync status + "Pause" action, and guides the user to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` if they want continuous standby/Doze sync.

---

## 5. Desktop / Nucleus: Window-Closed-in-Tray Background Execution

### 5.1 Nucleus `3.0.x` Primary-Source Lifecycle Findings

Direct inspection of `dev.nucleusframework:nucleus.nucleus-application:{3.0.0,3.0.9}` and `nucleus.window-runtime:3.0.0` reveals five critical facts that govern Lava's desktop design:

1. **No AWT Backend — Compose's Built-In `Tray` Cannot Be Used:**
   - `nucleusApplication` runs on the native **Tao** event loop (`WindowBackend.Tao`, `NucleusApplication.kt:116–118`).
   - `NucleusApplicationScope.kt` KDoc explicitly warns that AWT-based Compose composables (`androidx.compose.ui.window.Tray`, `Window`, etc.) *"are not supported"* under `nucleusApplication` and are **deadlock-prone on macOS**. Likewise, `java.awt.SystemTray` and `java.awt.desktop.*` (`QuitHandler`, `AppReopenedListener`, `SystemSleepListener`) are **not** available under Tao.
2. **Closing All Windows Does NOT Terminate `nucleusApplication`:**
   - In `nucleus.window-runtime:3.0.0` (`window/tao/TaoApplicationCompose.kt`, `runTaoComposeLoop`), the application composition suspends on `snapshotFlow { scope.isOpen }.first { !it }`.
   - `scope.isOpen` only flips to `false` via `exitApplication()`, OS quit handlers (`app.quitExit = scope::exitApplication`), or Windows session-end teardown (`app.sessionEndTeardown`).
   - *(Note: `NucleusApplication.kt`'s KDoc still says "After the last window closes (or `exitApplication` is called), the JVM is terminated", contradicting `runTaoComposeLoop`. The loop implementation is authoritative, though zero-window persistence should be smoke-tested on macOS, Windows, and Linux.)*
   - Currently, Lava exits when the window closes only because `LavaDesktopApp.kt:283, 354` explicitly wires `DecoratedWindow(onCloseRequest = onExit)` where `onExit` calls `exitApplication()`.
3. **Distinguishing Window Close from System Quit (`isQuitting`):**
   - `NucleusApplicationScope.isQuitting` (`NucleusApplicationScope.kt`) wraps `TaoApplication.isQuitting`, which becomes `true` during OS-initiated quits (macOS `Cmd+Q`, Dock → Quit, OS logout/shutdown).
   - The official Nucleus hide-to-tray pattern in `onCloseRequest` is:
     ```kotlin
     onCloseRequest = {
         if (isQuitting) {
             onExit() // flush & close AppGraph + CoreGraph, then exitApplication()
         } else {
             isMainWindowOpen = false // hide/close to tray; CoreGraph keeps running
         }
     }
     ```
   - On Windows shutdown/logout, `TaoApplicationCompose.kt` invokes `app.sessionEndTeardown`, which disposes the root composition (firing `DisposableEffect` / `awaitDispose`) before calling `exitProcess(0)`.
4. **macOS Dock Icon Tracking (`dockIconFollowsWindows`):**
   - `nucleusApplication(..., dockIconFollowsWindows = true)` (`NucleusApplication.kt:55–61`, `window/tao/TaoDockPolicy.kt`) starts the macOS process in accessory policy (no Dock icon) and automatically toggles between `.regular` and `.accessory` via `NativeTaoMacOsDecoBridge.nativeSetHiddenFromDock` whenever at least one `DecoratedWindow(hiddenFromDock = false)` is visible. Closing the last window drops Lava back to a menu-bar-only app; reopening it restores the Dock icon. Ignored on Windows/Linux.
5. **Single-Instance Restoration & Deep Links When Window Is Closed:**
   - `acquireSingleInstanceLock(args)` (`SingleInstanceRestoreBus.kt:67–85`) uses a lock directory (FSEvents-watched on macOS to avoid JDK `WatchService` polling wakeups!). When a user launches Lava again (or clicks a `lava:` deep link) while the primary instance is running in the tray, the second process writes its CLI deep link and calls `exitProcess(0)` before Compose starts.
   - `DecoratedWindow` auto-restores **only while composed** (`ObserveSingleInstanceRestore`, `SingleInstanceRestoreBus.kt:92–103`).
   - If Lava **disposes** `MainWorkbenchWindow` when closed to tray, use the public **`SingleInstanceRestoreEffect { isMainWindowOpen = true }`** composable (`SingleInstanceRestoreBus.kt:49–55`) inside `nucleusApplication { ... }`—its source comment notes it collects the `StateFlow` rather than reading it in composition specifically because *"an app out of sight renders no frame, so it never recomposes"*.
   - Also wire `NucleusApplicationScope.onDeepLink { uri -> coordinator.enqueueDeepLink(uri); isMainWindowOpen = true }` so `lava:` links wake the window from the tray.
   - Note: `enableSingleInstance` defaults to `!ExecutableRuntime.isDev()` in Nucleus 3.0 (`NucleusApplication.kt:49`, [migration guide](https://nucleusframework.dev/en/docs/migrate/from-2.x)); Lava's `main.kt:55` already passes `enableSingleInstance = !options.multipleInstances` explicitly.

### 5.2 First-Party Nucleus Modules for Background & Tray Apps (`3.0.9`)

Lava currently pins `nucleus = "3.0.0"` (`libs.versions.toml:23`); the latest stable release on Maven Central is **`3.0.9`** (with `3.1.0-dev-*` snapshots). Upgrading to `3.0.9` unlocks a cohesive, AWT-free native module set:

| Maven Artifact (`dev.nucleusframework:*:3.0.9`) | Capabilities (Primary-Source Verified) | Native Backends & Caveats |
| :--- | :--- | :--- |
| **`nucleus.tray`** | `@Composable Tray(icon, tooltip, primaryAction, onMenuOpened, menuContent)` (`ComposableTray.kt:44–118`) supporting `Painter`, `ImageVector`, `DrawableResource`, and reactive `@Composable ComposableTrayMenuScope`. Zero dependency on window backend or AWT (`kdroidFilter/ComposeNativeTray` was merged into this module). | **Windows:** Win32 `Shell_NotifyIcon` (`WindowsNativeBridge.kt`). **macOS:** `NSStatusItem`. **Linux:** JNI `libnucleus_tray.so` implementing XDG `StatusNotifierItem` + `DBusMenu` (`LinuxNativeBridge.kt`). *(GNOME requires the AppIndicator extension—standard for all Linux tray apps.)* |
| **`nucleus.tray-app`** | `TrayApp` popover window anchored directly to the tray icon (optional, if Lava wants a quick-capture / sync-status popover instead of only a native menu). | Requires `nucleusApplication`. |
| **`nucleus.autolaunch`** | `AutoLaunch.state()`, `enable()`, `disable()`, `openSystemSettings()`, `preload()`, and **`wasStartedAtLogin(args)`** (`AutoLaunch.kt:37–193`) so Lava can start **straight into the tray with no window** when launched at OS login! | **Windows:** MSIX `StartupTask` (detects `sihost.exe`) or Win32 `HKCU\...\Run` (`--nucleus-autostart`). **macOS 13+:** `SMAppService.mainApp` (**requires `service-management-macos` on classpath** per `AutoLaunch.kt:183`; `wasStartedAtLogin` reads `keyAELaunchedAsLogInItem` *after* `NSApplication.run()`, so read it inside a `LaunchedEffect`, not before `nucleusApplication`). **Linux:** `systemd` user service (`INVOCATION_ID`) or Flatpak XDG Desktop Portal (`--nucleus-autostart`). **Critical packaging note:** Production builds must set `nucleus.executable.type` or `.nucleus-executable-type`, otherwise `ExecutableRuntime.isDev()` returns `true` and `wasStartedAtLogin` always returns `false` (`AutoLaunch.kt:148–155`). |
| **`nucleus.system-info`** | `ConnectivityMonitor.changes(): Flow<ConnectivityInfo>` (`ConnectivityMonitor.kt:30`) plus live network/battery/power queries. | Ideal trigger for `CoreGraph.onConnectivityChanged()` on Desktop when Wi-Fi changes or resumes after laptop sleep. |
| **`nucleus.energy-manager`** | `keepAwake` / `AwakeHandle` (`AutoCloseable`) + process efficiency modes (`EnergyManager.kt`). | **Windows:** `SetThreadExecutionState`; **macOS:** IOPM `kIOPMAssertPreventUserIdleSystemSleep`; **Linux:** D-Bus session inhibitor. **Caution:** Only use `keepAwake` transiently during active bulk sync/pairing (never permanently, or the laptop won't idle-sleep). Do **not** use process efficiency modes if background networking must stay responsive. |

### 5.3 Disposing vs. Hiding `DecoratedWindow`, and Graph Ownership

Inside `nucleusApplication { ... }`:
- **Root Composition Survives Zero Windows:** `TaoApplicationCompose.kt` keeps the top-level `nucleusApplication` composition alive until `exitApplication()`. State hoisted in `nucleusApplication` (such as `CoreGraph` and `AppGraph`) is **not** disposed when `MainWorkbenchWindow` or `DetachedEditorWindowHost` leaves composition.
- **Disposing `MainWorkbenchWindow` (`if (isMainWindowOpen) { MainWorkbenchWindow(...) }`) vs. Hiding (`visible = false`):**
  - **Disposing the window composable** tears down its `ComposeScene`, Circuit presenter subscriptions, and Skiko/GPU surface—reducing idle RAM/GPU footprint while in the tray—while `WorkbenchWindowCoordinator` (in `AppGraph`) preserves window bounds, BSP pane layout, and open tabs on disk/in-memory for clean restoration when reopened. Pair with `SingleInstanceRestoreEffect { isMainWindowOpen = true }` and `CoreGraph.setExecutionMode(BackgroundConnected)`.
  - **Hiding (`visible = false`)** gives instantaneous zero-flicker restore and preserves transient in-window UI state (scroll positions, unfocused text selection) at the cost of retaining the Skiko surface and window `ComposeScene`.
  - **Recommendation:** Dispose `MainWorkbenchWindow` (and any detached windows) when closed to tray, after verifying that `WorkbenchWindowCoordinator` restores pane/tab state smoothly and measuring the actual RAM delta (see §6).
- **Hoisting `CoreGraph` Above `nucleusApplication` (Optional Hardening):**
  - Right now `main.kt:57–67` creates `DesktopGraphHandle` in `produceState` inside `nucleusApplication` and closes it asynchronously in `awaitDispose` (which races with `exitProcess(0)` if `exitProcessOnExit = true` triggers before the `lifecycleScope.launch` coroutine finishes!).
  - Creating `CoreGraph` **before** `nucleusApplication(..., exitProcessOnExit = false)` and running `runBlocking { handle.closeOnce() }` + `exitProcess(0)` **after** `nucleusApplication` returns guarantees deterministic SQLite flush and clean `Room.leave()` on both explicit Quit and OS shutdown/logout (still respecting `NucleusApplication.kt:64–69`'s note that `exitProcess(0)` is required at the very end because Skiko/Compose indirectly initializes AWT's non-daemon EDT).

### 5.4 OS-Specific Desktop Considerations

- **macOS — App Nap (Critical Caveat):**
  - Per [Apple's App Nap documentation](https://developer.apple.com/library/archive/documentation/Performance/Conceptual/power_efficiency_guidelines_osx/AppNap.html), an app becomes an App Nap candidate when it is not foreground, has no visible updating windows, is not audible, and holds no IOKit power or `NSProcessInfo` activity assertions. When napping, macOS reduces process priority and throttles timers and I/O—which can stall `MdnsWebSocketMeshLoom` heartbeats and `HubPlyController` WebSockets when Lava has 0 open windows!
  - Apple's prescribed mitigation for background network/sync apps is `NSProcessInfo.beginActivityWithOptions:reason:` (e.g., `NSActivityUserInitiatedAllowingIdleSystemSleep` or `NSActivitySuddenTerminationDisabled` without blocking idle system sleep).
  - Nucleus `3.0.9` does **not** expose an `NSProcessInfo.beginActivity` wrapper (only IOPM sleep assertions in `nucleus.energy-manager`). **Empirical verification is required** in macOS Activity Monitor ("App Nap" column) to determine whether a hidden Tao tray process naps and whether a tiny JNI/FFM `NSProcessInfo.beginActivity` call (or upstream Nucleus feature) is needed.
- **macOS — Dock Icon Click (`Reopen`):**
  - With `dockIconFollowsWindows = true`, there is no Dock icon when all windows are closed; reopening happens via the `NSStatusItem` tray icon or launching the app (`SingleInstanceRestoreEffect`). If `dockIconFollowsWindows = false` is ever offered as a preference, verify whether Nucleus exposes a macOS Dock reopen callback (none was found in `3.0.0`/`3.0.9`).
- **Windows:**
  - `TaoApplication.kt` handles `WM_QUERYENDSESSION`/`WM_ENDSESSION` (`sessionEndTeardown`) so OS shutdown/reboot triggers clean composition teardown instead of leaving the app blocking Windows logout.
  - Windows Modern Standby (S0 Low Power Idle) suspends desktop Win32 apps similarly to mobile standby (*unverified empirically for JVM sockets*); reconnecting on `ConnectivityMonitor.changes()` + monotonic clock-jump detection handles wake recovery.
- **Linux:**
  - `nucleus.tray` uses `StatusNotifierItem` + `DBusMenu` over D-Bus, which works natively on KDE Plasma and on GNOME with the standard AppIndicator/KStatusNotifierItem Shell extension.
  - On desktop environments without a system tray (e.g., stock GNOME without AppIndicator), Lava should either detect tray unavailability and keep standard close-exits-app behavior, or expose an explicit setting ("Keep running in background / system tray") with a warning if no `StatusNotifierWatcher` is present on D-Bus.
  - For headless/always-on Linux desktops (even when no GUI session is open), `systemd --user` can also launch a future `--headless` mode directly.

### 5.5 Single-Process Tray App vs. Split Headless Daemon + GUI Client

| Dimension | Option A: Single-Process Tray App (`nucleusApplication` + `nucleus.tray`) | Option B: Split Headless Daemon (`CoreGraph` + local IPC) + Thin GUI Client |
| :--- | :--- | :--- |
| **Complexity** | **Low.** `CoreGraph` and `AppGraph` share memory directly (`StateFlow`/`SharedFlow`, `DocumentLease`, `Rope`). Zero IPC serialization or protocol versioning. | **High.** Requires designing & maintaining a full IPC surface (Unix domain socket / named pipe + CBOR/gRPC) for CRDT edits, `Rope` snapshots, `TreeStore`, `SearchQueryService`, presence, and settings. |
| **Idle Resource Cost** | One JVM (heap ~80–180 MB typical for Kotlin + Netty/Ktor + SQLite + Compose runtime; GPU/Skiko surface freed if windows are disposed). *(Exact RAM delta unverified — measure empirically.)* | Headless daemon JVM (still ~50–100 MB unless compiled with GraalVM Native Image via `nucleus.graalvm-runtime` `headless = true`), plus a second JVM whenever the GUI window opens. |
| **Reliability & UX** | Seamless instant window reopen, native single-instance + deep-link routing, single OS login-item (`nucleus.autolaunch`). | Survives GUI crashes and enables CLI / `Agent Persona` / headless server access (`lava-daemon`). |
| **Verdict** | **Recommended now** for Desktop tray background core. | Defer until Lava needs multi-client local IPC (e.g., CLI/MCP `Agent Persona` tools or headless server mode); keeping `CoreGraph` strictly decoupled from `AppGraph` preserves a clean migration path to Option B later. |

---

## 6. Concrete Implementation Roadmap & Empirical Verification Checklist

### Phase 1: Core & DI Decoupling (Shared Prerequisite)
1. **Fix `Loom` ownership:** Remove `appGraph.lifecycle.registerCloseable { closeable.close() }` in `AndroidAppGraph.kt:280–282` and `JvmAppGraph.kt:161–163`; ensure `activeLoom` is closed exclusively by `CoreGraph.close()`.
2. **Split graph factories:** Separate `createCoreGraph(...)` from `createAppGraph(coreGraph)` in `AndroidAppGraphs` and `JvmAppGraphs`, and expose an identity-initialized check on `CoreGraph` so headless starts respect ADR-0023 onboarding.
3. **Add `CoreExecutionMode` & connectivity hooks:** Support `Foreground`, `BackgroundConnected`, and `SyncBurst` profiles in `LavaNetworkRoomManager` / `CoreGraph` (adaptive `HeartbeatConfig`, exponential backoff replacing the `100.ms` spin, lowered mobile background `electionPriority`, suppressed presence broadcasts, and `onConnectivityChanged()`).
4. **SQLite WAL:** Enable `PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA busy_timeout=5000;` in `LavaDatabase` for file-backed Android and JVM databases.

### Phase 2: Desktop / Nucleus Tray Core
1. Bump `nucleus` in `libs.versions.toml` from `3.0.0` → `3.0.9` and add `nucleus.tray`, `nucleus.autolaunch`, and `nucleus.system-info` to `app/desktopApp/module.yaml`.
2. Hoist `CoreGraph` lifecycle cleanly with deterministic shutdown (`exitProcessOnExit = false` + `runBlocking { closeOnce() }` + `exitProcess(0)`).
3. Add a `Tray` composable in `LavaDesktopApp` showing sync/Hub status, "Open Lava", "Start at Login" (`AutoLaunch`), and "Quit Lava".
4. Update `MainWorkbenchWindow` `onCloseRequest` to check `isQuitting`: hide/dispose window to tray when user closes the window, exit only on OS quit or Tray → Quit.
5. Wire `dockIconFollowsWindows = true`, `SingleInstanceRestoreEffect`, `onDeepLink`, `AutoLaunch.wasStartedAtLogin(args)` (start hidden in tray on login), and `ConnectivityMonitor.changes()`.

### Phase 3: Android Background & Standby Core
1. Refactor `LavaApplication` to hold a lazy `CoreRuntimeHolder` (`CoreGraph`) independent of `MainActivity` and `AppGraph`.
2. Implement **Default Mode**: `WorkManager` `PeriodicWorkRequest` (`LavaSyncWorker`, 15–60 min, `NetworkType.CONNECTED`) + expedited flush on app backgrounding (`ProcessLifecycleOwner`).
3. Implement **Opt-In Always-On Mode**: `LavaSyncService` (`ForegroundService` with `connectedDevice` or `specialUse`—*not* `dataSync`), `ConnectivityManager.NetworkCallback`, scoped `MulticastLock` during LAN mDNS discovery windows, `POST_NOTIFICATIONS` request + low-priority status notification with "Pause" action, optional `BOOT_COMPLETED` restart, and a Settings link to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` for true standby/Doze continuity.
4. *(Future)* Add Hub-driven silent push wakeup (UnifiedPush / FCM v2 `BackgroundSync`) so Android devices connected to a Hub can sync near-real-time in Doze without an always-on FGS or battery exemption.

### Open Items Requiring Empirical Verification Before Writing an ADR

- [ ] **Nucleus zero-window smoke test:** Confirm on macOS, Windows, and Linux that disposing the last `DecoratedWindow` while `nucleus.tray` is mounted keeps `nucleusApplication` running without exiting or freezing.
- [ ] **macOS App Nap test:** Run Lava with 0 open windows in the tray on macOS, inspect Activity Monitor's **App Nap** column after 5–10 minutes, and verify whether `MdnsWebSocketMeshLoom` and `LavaHubLinkLoom` stay responsive or require an `NSProcessInfo.beginActivity` assertion.
- [ ] **Desktop RAM measurement:** Compare RSS/GPU memory of disposed `MainWorkbenchWindow` vs `visible = false` after closing to tray.
- [ ] **Linux tray fallback:** Verify behavior on GNOME without the AppIndicator extension (ensure the user is never stranded with a hidden window and no visible tray icon).
- [ ] **Android 15/17 standby test:** Test `LavaSyncService` + `AndroidMdnsWebSocketClientLoom` under `adb shell dumpsys deviceidle force-idle` (with and without `dumpsys deviceidle whitelist +io.github.ptitjes.lava`), test `ACCESS_LOCAL_NETWORK` in FGS/Worker on API 37, and confirm FGS type choice (`connectedDevice` vs `specialUse`) against target distribution channels (Play Store vs F-Droid/direct APK).
