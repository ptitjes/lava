# Rich Text and Span CRDT Architecture

Type: grilling
Status: unclaimed
Blocked by: 

## Question

How should Lava model rich-text formatting spans and Linked Data (LD) annotation spans on top of Kuilt's `Fugue` sequence CRDT, and how should an initial text-only MVP transition to the full Loro-inspired span model?

## Research & Context

- **Research Artifact:** [docs/research/01-mdld-and-rich-text-crdts.md](../../../docs/research/01-mdld-and-rich-text-crdts.md)

### Key Findings Summary

1. **MD-LD (Markdown-Linked Data)**:
   - Evaluated the formal specification (`davay42/mdld-parse`, `mdld.js.org`) and related specifications (`ozekik/markdown-ld`, `vault-ld`).
   - Core model: Emits RDF quads only from `{...}` blocks attached to CommonMark value carriers (`[text]`, `*emphasis*`, `# heading`, `- list`).
   - Identifiers: RFC 4151 `tag:` URIs (`[ex] <tag:...>`) enabling decentralized offline-first authoring without centralized authorities.
   - Syntax forms: Full subject `{=IRI}`, fragment `{=#fragment}`, soft object `{+IRI}`, predicates `p` (S→L), `?p` (S→O), `!p` (O→S), types `.Class`, and diff polarity (`+` assert, `-` retract).
   - Primary metadata quartet (`primarySubject`, `primaryType`, `primaryLabel`, `primaryComment`) allows fast document discovery and index projection.

2. **Rich Text CRDTs in Literature**:
   - **Peritext (Litt et al., 2022):** Formalized intent preservation across concurrent editing scenarios. Proved that formatting must be modeled as spans anchored to stable sequence IDs rather than mutating character properties, and distinguished formatting expansion (`Both`/`After`) from entity annotation expansion (`None`).
   - **Fugue (Weidner et al., 2023):** Proved maximal non-interleaving guarantees for tree-based sequence CRDTs using leftOrigin and rightOrigin.
   - **Loro Rich Text CRDT (Chen & Tang, 2024):** Synthesized Fugue with Peritext criteria on top of event graphs using zero-length **Style Anchors** (paired Start and End anchors) inside the sequence CRDT with dual Unicode/Entity indexing and deterministic boundary insertion rules.

3. **Kuilt Integration & Evolutionary Roadmap**:
   - Kuilt (`us.tractat.kuilt:kuilt-crdt:0.7.3`) provides generic `Fugue<V>` with Lamport total ordering and causal stability compaction.
   - **Phase 1 (MVP):** Text-only sequence (`Fugue<Char>` or `Fugue<String>`) synchronizing raw Markdown + MD-LD prose, parsed incrementally into RDF quads for projection.
   - **Phase 2 (Production):** Polymorphic `Fugue<LavaElement>` with Loro-style style anchors, eliminating delimiter corruption during multi-peer concurrent editing while rendering cleanly to/from standard MD-LD.
