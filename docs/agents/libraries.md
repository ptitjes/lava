# External Libraries: Discovery & API Inspection

Operational procedures for discovering candidate Kotlin Multiplatform libraries using Klibs MCP (`mcp_Klibs_*`) and inspecting third-party declarations, API signatures, KDoc, and source code using Kotlin Lib MCP (`mcp_KotlinLib_*`).

## Overview

Manage external dependencies using targeted MCP tooling rather than host filesystem sweeps:
- **Discover Candidates**: Query the Kotlin Multiplatform ecosystem via **Klibs MCP** (`mcp_Klibs_searchProjects`) to evaluate libraries against platform and target constraints before adopting them.
- **Inspect APIs & Sources**: Query APIs, signatures, and source implementations exclusively through **Kotlin Lib MCP** (`mcp_KotlinLib_*`).

Inspect dependencies via structured MCP queries rather than sweeping host directories via the terminal. Do not use shell commands (`find`, `grep`, `unzip`, `cat`) to search or extract packages from host directories (`~/.cache`, `~/.gradle`, `~/.m2`). MCP tools provide direct, target-aware discovery and source resolution with minimal token overhead and zero cache pollution.

---

## 1. Candidate Library Discovery (Klibs MCP)

When identifying candidate libraries to solve new architectural requirements or evaluating alternatives to existing dependencies:

```
Filter Query by Platforms  ──►  Evaluate Targets & Maturity  ──►  Extract Coordinate  ──►  Preview via KotlinLib
```

### Step 1: Formulate Search Query & Platform Filters
Scope queries early with platform filters to discard non-viable single-platform libraries and conserve token budget:
- **Search Call**:
  ```json
  {
    "query": "crdt",
    "platforms": ["common", "jvm", "native", "wasm"]
  }
  ```
- **Platform Constraints**: Pass allowed values in `platforms`: `common`, `jvm`, `androidJvm`, `native`, `wasm`, `js`.
- **Target Groups**: For precise compilation target requirements, supply `targetGroupFilters`:
  ```json
  {
    "query": "sqlite",
    "targetGroupFilters": [
      { "JVM": ["11", "17"] },
      { "IOS": ["ios_arm64", "ios_simulator_arm64"] },
      { "Linux": ["linux_x64", "linux_arm64"] }
    ]
  }
  ```
- **Completion Criterion**: `mcp_Klibs_searchProjects` returns a project list matching required keyword and platform constraints.

### Step 2: Evaluate Target Coverage & Maturity
Analyze candidate projects from the search response:
1. **Target Compatibility**: Inspect `targets` (e.g. `JVM_17`, `COMMON`, `NATIVE_linux_x64`, `WASM`) to ensure required project targets are supported.
2. **Release Maturity**: Check `packages` for `latestStableVersion` (prefer non-null stable versions over snapshots or release candidates).
3. **Module Architecture**: Note `totalPackages` and package descriptions to distinguish monolithic libraries from modular suites (e.g., core vs persistence vs transport).
4. **Completion Criterion**: Candidate package selected with confirmed support for all required compilation targets.

### Step 3: Extract Coordinate & Preview via KotlinLib
1. Extract the canonical Maven coordinate from the chosen package:
   `<package.groupId>:<package.artifactId>:<package.latestStableVersion ?? package.latestVersion>`
   - Example: `studio.syncforge:syncforge-persistence:2.0.0`
2. **Preview Before Adoption**: Before modifying `libs.versions.toml`, run `mcp_KotlinLib_fetch_library` and inspect signatures with `mcp_KotlinLib_get_api_signature` to verify that the library's public API surface fits architectural requirements.
3. **Completion Criterion**: Canonical coordinate verified and public API ergonomics confirmed prior to declaring the dependency in `libs.versions.toml`.

---

## 2. Dependency & Source Inspection (Kotlin Lib MCP)

Inspect declared external dependencies through a structured four-step lifecycle:

```
Resolve Coordinate  ──►  Fetch & Warm  ──►  Query Signatures & KDoc  ──►  Inspect Source
```

### Step 1: Resolve Coordinate
1. Open `libs.versions.toml`.
2. Locate the target library definition and construct its canonical Maven coordinate (`<group>:<artifact>:<version>`).
   - Example: `us.tractat.kuilt:kuilt-crdt:0.7.3` or `dev.whyoleg.cryptography:cryptography-core:0.6.0`.
3. **Completion Criterion**: Canonical `group:artifact:version` string verified against `libs.versions.toml`.

### Step 2: Fetch & Warm Library
1. Call `mcp_KotlinLib_fetch_library`:
   ```json
   {
     "coordinate": "us.tractat.kuilt:kuilt-crdt:0.7.3"
   }
   ```
2. Note the returned `resolvedTargets` (e.g., `common`, `jvm`) and the local `extractedDir` root path.
3. **Completion Criterion**: Tool response confirms cached extraction and lists available compilation targets.

### Step 3: Query Declarations, Signatures & KDoc
Prefer targeted metadata queries over full file reads to conserve context window budget:
- **Discover Packages**: `mcp_KotlinLib_list_packages(coordinate = "...")` lists packages and their target availability.
- **List Declarations**: `mcp_KotlinLib_list_declarations(coordinate = "...", package = "...")` lists classes, interfaces, and functions.
- **Inspect Signatures**: `mcp_KotlinLib_get_api_signature(coordinate = "...", fqName = "...")` returns exact types, parameters, modifiers, and supertypes without reading file bodies.
- **Read Documentation**: `mcp_KotlinLib_get_kdoc(coordinate = "...", fqName = "...")` returns contracts, parameter expectations, and usage notes.
- **Completion Criterion**: Target type or function signature verified without loading full file text into context.

### Step 4: Search & Inspect Source Code
When internal algorithms, CRDT invariants, or implementation mechanics must be inspected:
- **Inspecting Multiple Symbols**: When inspecting multiple symbols or declarations, search and read directly inside the local `extractedDir` returned by `mcp_KotlinLib_fetch_library` (using `grep_search` / `open` or local file tools) rather than looping over repeated single-declaration `mcp_KotlinLib_get_api_signature` or `mcp_KotlinLib_get_source` calls.
- **Targeted Single-Symbol Search**: Use `mcp_KotlinLib_search_source(coordinate = "...", query = "...")` to locate a single symbol occurrence across the library.
- **Extract Single Declaration**: Use `mcp_KotlinLib_get_source(coordinate = "...", fqName = "...")` to slice out a specific declaration body.
- **Direct File Reading**: Use editor file tools (`open`) directly on paths inside the returned `extractedDir` (e.g., `<extractedDir>/common/commonMain/us/tractat/kuilt/crdt/Fugue.kt`). Reading extracted source files directly avoids pagination overhead for long files.
- **Completion Criterion**: Concrete source implementation or algorithm detail understood for the target task.

---

## Domain Mapping & Common Modules

Inspect `libs.versions.toml` for authoritative coordinates and active versions. The table below maps conceptual domains to library modules:

| Domain | Version Catalog Alias | Module Coordinate Pattern | Key Symbols & Use Cases |
|---|---|---|---|
| **Kuilt CRDT** | `kuilt-crdt` | `us.tractat.kuilt:kuilt-crdt:<version>` | `Fugue`, `FugueId`, `FugueOp`, `Quilted`, `Rga`, `ORMap`, `LWWMap` |
| **Kuilt Core & Session** | `kuilt-core`<br>`kuilt-session` | `us.tractat.kuilt:kuilt-core:<version>`<br>`us.tractat.kuilt:kuilt-session:<version>` | `PeerId`, `Session`, `Room`, transport adapters |
| **Kuilt Quilter** | `kuilt-quilter` | `us.tractat.kuilt:kuilt-quilter:<version>` | Replicator coordination and snapshot compaction |
| **Cryptography** | `cryptography-core` | `dev.whyoleg.cryptography:cryptography-core:<version>` | Key agreements, signers, digests, cryptographic identities |
| **SQLDelight** | `sqldelight-runtime` | `app.cash.sqldelight:runtime:<version>` | Driver interfaces, SQL execution, schema drivers |
| **TestBalloon** | `testBalloon-framework-core` | `de.infix.testBalloon:testBalloon-framework-core:<version>` | `testSuite`, `test` DSL, test lifecycle scopes |

---

## Invariants & Safety Guardrails

1. **Target Filtering First**: Constrain Klibs queries with `platforms` or `targetGroupFilters` before inspecting results to avoid evaluating incompatible dependencies.
2. **Preview Before Adoption**: Use `fetch_library` and `get_api_signature` to inspect candidate public APIs before adding dependencies to `libs.versions.toml`.
3. **Structured Over Ad-Hoc**: Query specific declarations (`get_api_signature`, `get_kdoc`) before fetching full source text to preserve context budget.
4. **Positive Resolution**: Rely on `fetch_library` to guarantee target-correct multiplatform sources.
5. **No Host Sweeps**: Never execute terminal commands (`find`, `ls`, `unzip`, `grep`) targeting `~/.cache`, `~/.gradle`, or `~/.m2` to locate libraries.
