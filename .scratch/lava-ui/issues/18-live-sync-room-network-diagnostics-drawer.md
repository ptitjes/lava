# 18: Live Sync Room Network Diagnostics Drawer and Self-Healing Projections

**What to build:** An accessible slide-out telemetry drawer from the status bar displaying connected peers, transport mode (Direct P2P vs Relay), round-trip ping latencies, per-channel sync telemetry, force anti-entropy resync triggers, and one-click SQLite projection rebuild.

**Blocked by:** 01: Core Domain Repositories and Circuit Presentation Scaffold, 03: Workbench Shell Layout and Multiplatform Design Tokens

**Status:** ready-for-agent

- [ ] Status bar sync trigger opens a slide-out diagnostics drawer showing active peer mesh topology and transport modes (Direct P2P vs Relay).
- [ ] Displays real-time round-trip ping latencies (RTT in ms), packet loss rates, and channel replication metrics across tree, document, and presence channels.
- [ ] Provides non-destructive "Force Anti-Entropy Resync" trigger to reconcile Merkle trees across peers.
- [ ] Provides one-click "Rebuild Derived Projections" action to reconstruct SQLite indices from authoritative CRDT snapshots stored in the Durable Store.
