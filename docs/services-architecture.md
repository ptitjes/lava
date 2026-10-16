# Lava Services Architecture

This document provides a visual overview of the services, stores, managers, and coordinators in Lava, along with their dependencies and how they connect to the multiplatform UI and infrastructure layers.

---

## 1. High-Level Layered Architecture

The leaf platform apps (`desktopApp`, `androidApp`, `iosApp`, `webApp`) are thin entry points that construct a platform-specific `AppGraph` (via Metro DI) and pass it to the shared `App` composable. `AppGraph` wires `core` domain stores and services to platform infrastructure (`DurableStore`, `SqlDriver`, Kuilt `Loom`) and exposes them to Circuit presenters.

```mermaid
flowchart TD
    subgraph Platforms["Platform Entrypoints"]
        Desktop["desktopApp"]
        Android["androidApp"]
        iOS["iosApp"]
        Web["webApp"]
    end

    subgraph AppShared["app/shared (Compose + Circuit + Metro DI)"]
        App["App (Compose)"]
        Circuit["Circuit (Presenters & UI)"]
        AppGraph["AppGraph (@AppScope)"]
    end

    subgraph Core["core (Domain & Infrastructure)"]
        Stores["Domain Stores\n(Identity, Contact, DeviceRegistry,\nAccessPolicy, Tree, Document)"]
        Sync["Sync & Networking\n(SyncCoordinator, NetworkRoomManager,\nDevicePairingCoordinator, Diagnostics)"]
        Proj["Projection & Search\n(ProjectionPipeline, ProjectionManager,\nSearchQueryService)"]
        Pres["Ephemeral & Nav\n(PresenceService, NavigationHistoryManager)"]
    end

    subgraph Infra["Platform Infrastructure"]
        Durable["DurableStore\n(FileSystem / InMemory)"]
        SQL["SqlDriver\n(SQLite / null)"]
        Loom["Kuilt Loom\n(mDNS / WS / Nearby / Network.framework)"]
    end

    Desktop --> AppGraph
    Android --> AppGraph
    iOS --> AppGraph
    Web --> AppGraph

    AppGraph --> App
    App --> Circuit
    Circuit --> Stores
    Circuit --> Sync
    Circuit --> Proj
    Circuit --> Pres

    Stores --> Durable
    Proj --> SQL
    Proj --> Durable
    Sync --> Loom
```

---

## 2. Core Domain Stores & Projection Dependencies

Domain stores own authoritative CRDT state and persist it to `DurableStore`. `ProjectionPipeline` observes `TreeStore` and `DocumentStore` to maintain derived SQLite projections, which `SearchQueryService` queries.

```mermaid
flowchart TD
    Durable["DurableStore"]
    SQL["SqlDriver (optional)"]

    subgraph IdentityAccess["Identity & Access"]
        Identity["IdentityStore"]
        Contact["ContactStore"]
        DeviceReg["DeviceRegistryStore"]
        KeyMgmt["KeyManagementService"]
        Invite["InviteService"]
        Access["AccessPolicyStore"]
    end

    subgraph TreeDoc["Tree & Document"]
        Tree["TreeStore"]
        TreeView["TreeViewStateStore"]
        Doc["DocumentStore"]
        Lease["DocumentLeaseManager"]
        Persister["DocumentPersister"]
        Resolver["DocumentMetadataAndOfflineResolver"]
    end

    subgraph ProjectionSearch["Projection & Search"]
        Pipeline["ProjectionPipeline"]
        ProjMgr["ProjectionManager"]
        Search["SearchQueryService"]
    end

    Identity --> Durable
    Contact --> Identity
    Contact --> Durable
    DeviceReg --> Identity
    DeviceReg --> Durable
    KeyMgmt --> Identity
    KeyMgmt --> Durable

    Access --> Durable
    Access --> Identity
    Access --> KeyMgmt
    Access --> Invite

    Tree --> Durable
    TreeView --> SQL

    Doc --> Durable
    Doc --> Lease
    Doc --> Persister
    Doc --> Resolver
    Lease --> Persister
    Lease --> Resolver
    Persister --> Resolver

    Pipeline --> Durable
    Pipeline --> Tree
    Pipeline --> Doc
    Pipeline --> SQL
    ProjMgr --> Durable
    ProjMgr --> SQL
    Search --> Pipeline
```

---

## 3. Sync, Networking & Device Pairing

`SyncCoordinator` is the central replication orchestrator. It keeps domain stores decoupled from networking by observing store/lease events and driving replication over `NetworkRoomManager` and Kuilt `Loom`. `DevicePairingCoordinator` handles out-of-band device enrollment, and `NetworkDiagnosticsService` exposes sync health and triggers resyncs.

```mermaid
flowchart LR
    Loom["Kuilt Loom"]
    RoomMgr["NetworkRoomManager"]
    Sync["SyncCoordinator"]
    Diag["NetworkDiagnosticsService"]
    Pairing["DevicePairingCoordinator"]

    subgraph ObservedStores["Observed Domain Stores & Services"]
        Identity["IdentityStore"]
        DeviceReg["DeviceRegistryStore"]
        Contact["ContactStore"]
        Tree["TreeStore"]
        Access["AccessPolicyStore"]
        Doc["DocumentStore"]
        KeyMgmt["KeyManagementService"]
        Presence["PresenceService"]
    end

    RoomMgr --> Loom
    Sync --> RoomMgr

    Sync --> Identity
    Sync --> DeviceReg
    Sync --> Contact
    Sync --> Tree
    Sync --> Access
    Sync --> Doc
    Sync --> KeyMgmt
    Sync --> Presence

    Diag --> Sync
    Diag --> RoomMgr
    Diag --> Tree

    Pairing --> Loom
    Pairing --> Identity
    Pairing --> DeviceReg
```

---

## 4. UI Presenters to Core Services

Circuit presenters in `app/shared` receive their dependencies from `AppGraph` via Metro DI and bind them to Compose UI state.

```mermaid
flowchart LR
    subgraph Presenters["Circuit Presenters (app/shared)"]
        Workbench["WorkbenchPresenter"]
        TreeNav["TreeNavigatorPresenter"]
        Editor["DocumentEditorPresenter\n(+ DocumentSession)"]
        SearchUI["Search / Backlinks UI"]
        AccessUI["Access Policy UI"]
        PairingUI["Device Pairing UI"]
        DiagUI["NetworkDiagnosticsPresenter"]
    end

    subgraph CoreServices["Core Services & Stores"]
        Tree["TreeStore"]
        TreeView["TreeViewStateStore"]
        Doc["DocumentStore"]
        Presence["PresenceService"]
        Search["SearchQueryService"]
        Access["AccessPolicyStore"]
        Identity["IdentityStore"]
        DeviceReg["DeviceRegistryStore"]
        Pairing["DevicePairingCoordinator"]
        Diag["NetworkDiagnosticsService"]
        Pipeline["ProjectionPipeline"]
    end

    Workbench --> Tree
    Workbench --> Doc
    TreeNav --> Tree
    TreeNav --> TreeView

    Editor --> Doc
    Editor --> Tree
    Editor --> Presence

    SearchUI --> Search
    AccessUI --> Access
    AccessUI --> Identity

    PairingUI --> Identity
    PairingUI --> DeviceReg
    PairingUI --> Pairing

    DiagUI --> Diag
    DiagUI --> Pipeline
```
