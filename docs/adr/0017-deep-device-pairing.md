# Deep Device Pairing Session Lifecycle, Autonomous Local Device Naming, and Graceful Seam Drain Handshake

## Status
Accepted

## Context
The device pairing subsystem (`DevicePairingHoster` and `DevicePairingJoiner`) enables newly installed secondary devices to join an existing identity via Kuilt rendezvous channels and cryptographic delegation. However, several architectural flaws, race conditions, and UX frictions were identified in the initial implementation:

1. **Asymmetric Concurrency & Leaky Interfaces**:
    - `DevicePairingHoster.start` launched an unconfined coroutine on an internal job and returned an `AutoCloseable`, mixing `StateFlow` updates with trailing callbacks (`onEnrollingDeviceDiscovered`, `onPairingCompleted`).
    - `DevicePairingJoiner.executeJoin` suspended until completion but failed to assign `joiningJob`, rendering `close()` a no-op that could not cancel active network joins.
    - Presenters and tests had to juggle competing callback mechanisms and differing lifecycle models.

2. **Premature Seam Teardown & Flaky Handshakes**:
    - The hoster broadcasted 3 rapid `DelegationAck` frames with 50ms delays and immediately hit the `finally` block, terminating the Kuilt `Seam`.
    - When the primary joiner experienced slight processing latency while issuing certificates, the rendezvous transport collapsed before the ACK was received, causing false timeout failures on the primary device.

3. **Duplicated Broadcast Loops & Inverted Logic**:
    - The hoster ran two simultaneous loops broadcasting `EnrollingHello` (a 500ms polling loop and a `seam.peers` reactive collector), producing duplicate packet floods.
    - The hoster contained dead/inverted message handling for incoming `EnrollingHello` frames.

4. **Pairing-Time Naming Friction**:
    - Secondary devices could not configure their local device name prior to pairing and broadcasted a hardcoded `"Secondary Device"` placeholder.
    - Primary devices presented a manual text field (`deviceNameInput`) during the authorization step, forcing users to type device names under countdown pressure.

---

## Decisions

```mermaid
flowchart TD
    subgraph UI Layer
        Header[Top Device Name Card] -->|UpdateCurrentDeviceName| Presenter[DevicePairingPresenter]
        ScanUI[Scanner Authorization Panel] -->|ConfirmAuthorization / SAS| Presenter
    end

    subgraph Domain & Repositories
        Presenter -->|reads / updates local name| IdentityRepo[IdentityRepository]
        Presenter -->|starts & controls| Session[DevicePairingSession]
        IdentityRepo -->|persists| DevStore[identity/devices.json]
    end

    subgraph Pairing Protocol Engine
        Session -->|Host / Join Session| Engine[Pairing Engine]
        Engine -->|EnrollingHello with local name| KuiltSeam[Kuilt Rendezvous Seam]
        Engine -->|AuthorizeDelegation| KuiltSeam
        Engine -->|DelegationAck + 300ms Drain| KuiltSeam
        Engine -->|issue & enroll| IdentityRepo
    end
```

### 1. Unified Deep Session Interface (`DevicePairingSession`)
Both `DevicePairingHoster` and `DevicePairingJoiner` encapsulate their networking, peer reconciliation, and cryptographic transactions behind a single, symmetric session abstraction:

```kotlin
public sealed interface DevicePairingState {
    public data object Idle : DevicePairingState
    public data class Advertising(val payload: PairingPayloadState) : DevicePairingState
    public data class Connecting(val rendezvousToken: String) : DevicePairingState
    public data class WaitingForEnrollingDevice(val rendezvousToken: String) : DevicePairingState
    public data class WaitingForConfirmation(
        val rendezvousToken: String,
        val sasCode: String,
        val deviceFingerprint: String,
        val deviceName: String,
        val deviceSigningPubKeyHex: String,
        val deviceEncryptionPubKeyHex: String,
    ) : DevicePairingState
    public data class Delegating(val rendezvousToken: String) : DevicePairingState
    public data object Completed : DevicePairingState
    public data class Failed(val message: String) : DevicePairingState
    public data object Cancelled : DevicePairingState
}

public interface DevicePairingSession : AutoCloseable {
    public val state: StateFlow<DevicePairingState>
    public suspend fun awaitCompletion(timeout: Duration = 30.seconds): Result<Unit>
    public suspend fun confirmDelegation(customDeviceName: String? = null) {}
}
```

### 2. Persistent Local Device Name Management
`IdentityRepository` manages and persists the local device's human-readable name:
- Exposes `getCurrentDeviceName(): String` and `updateCurrentDeviceName(name: String)`.
- Updates mutate the local device entry (`isCurrentDevice == true`) in `_enrolledDevices` and write atomically to `identity/devices.json`.
- Automatic fallback: blank or whitespace-only inputs automatically revert to `"Lava Device"`.

### 3. Top Device Name Header Card on `DevicePairingScreen`
- An editable header card is placed at the very top of `DevicePairingScreen` above the mode navigation tabs.
- Users can inspect and edit their machine's name at any time.

### 4. Autonomous Name Advertising & Zero-Prompt Primary Enrollment
- `DevicePairingHoster` queries `identityRepository.getCurrentDeviceName()` and transmits it in `PairingMessage.EnrollingHello.deviceName`.
- `DevicePairingJoiner` extracts the advertised name and automatically enrolls the device under that name upon SAS confirmation.
- The manual device name text field is removed from the primary device's pairing authorization dialog, replaced by a read-only badge.

### 5. Explicit SAS Confirmation Barrier on Primary Device
- Upon receiving `EnrollingHello`, both host and joiner derive the ECDH shared secret and transition to `State.WaitingForConfirmation` carrying the ECDH-derived SAS code, fingerprint, and advertised device name.
- Pre-handshake SAS generation and `&sas=` URI parameters were removed so there is only a single SAS code per pairing session, displayed strictly during Step 2 (verification) rather than behind a separate camera-less fallback tab.
- Both UIs automatically advance from Step 1 (QR display / camera scan or **Paste QR URI**) to Step 2 (visual comparison of the ECDH SAS code). The host exposes **Cancel / Start Over** (without a Copy SAS action); the joiner suspends delegation until the primary user visually compares the codes and calls `confirmDelegation()` (or aborts via **Codes Don't Match**).

### 6. Graceful Seam Drain Handshake
- After receiving `AuthorizeDelegation` and importing the identity, the hoster broadcasts 3 `DelegationAck` frames spaced by 100ms and waits for a **300ms graceful drain delay** before closing the Kuilt `Seam`.
- Ensures the primary joiner reliably reads the ACK before transport termination.

### 7. Scoped Identity Delegation
- Cryptographic transfer is strictly scoped to the Master Identity Public Key, signed `DeviceCertificate`, the updated enrolled devices list, and the encrypted Personal Sync Secret. Content root keys synchronize subsequently over the personal sync room.

---

## Consequences

### Positive
- **Deterministic Concurrency**: Symmetric `DevicePairingSession` model across host and joiner eliminates callback spaghetti and provides clean structured cancellation via `close()` and `awaitCompletion()`.
- **Zero-Friction UX**: Eliminates typing on primary devices during time-sensitive rendezvous countdowns.
- **Flake-Free Network Handshake**: Graceful seam drain eliminates false timeout flakes on the primary device.
- **Enhanced Security**: Explicit SAS confirmation barrier prevents unauthorized or misrouted peer enrollment.

### Negative
- Primary devices cannot override an enrolling device's name during initial pairing (renaming is performed post-pairing via device management).
