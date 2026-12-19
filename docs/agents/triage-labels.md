# Triage Labels

Canonical triage label vocabulary used in this repo's GitHub issue tracker:

| Label | Meaning |
|---|---|
| `needs-triage` | Maintainer needs to evaluate this issue |
| `needs-info` | Waiting on reporter for more information |
| `ready-for-agent` | Fully specified, ready for an AFK agent |
| `ready-for-human` | Requires human implementation |
| `wontfix` | Will not be actioned |

When a skill mentions a triage role (e.g. "apply the AFK-ready triage label"), use the corresponding label string from this table.

## Readiness Check for `ready-for-agent`

Before applying `ready-for-agent` to a ticket that introduces a **distributed protocol, lifecycle state machine, or cross-peer handoff** (e.g., room election, host handoff, replication handshake), ensure the issue body or a linked spec/ADR explicitly defines:

- **State transitions and ownership**: which peer initiates teardown or transition, and which peer waits.
- **Timeout and hysteresis invariants**: explicit cooldown/retry bounds, or delegation to the underlying library's timers.
- **Out-of-scope boundaries**: security/admission policies, unrelated Domain Stores, and existing test assertions that must not be altered.

If any of these are underspecified, keep the ticket in `needs-triage` or `needs-info` (or run `/grill-with-docs`) before handing it to an autonomous agent.
