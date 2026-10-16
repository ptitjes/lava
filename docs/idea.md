# Lava

Name inspiration: Obsidian

P2P offline-first document sharing and collaborative editing

### Features
- users can have multiple devices
- users can be members of groups
- identification of peers
    - pairing via QR Code
    - pair all my devices together
    - pair with my friends (users)
- a document is a MD-LD CRDT
    - text (fugue?)
    - markdown style spans
    - LD annotation spans
- how documents are organized
    - organized in doc trees
        - movable tree nodes
        - leaves are doc refs
            - doc id
            - doctype id
    - each user has multiple roots
    - sharing granularity?
    - unique document id
        - `lava:<userid>/.../name`
    - links with fragments
        - `<docid>#<fragment>`
- users publish doc trees
    - i.e. activates sharing
    - and individual documents?
- users can observe external docs
    - i.e. favorites, subscriptions
    - directories get replicated
    - documents get replicated
- users assign editing rights
    - to other users
    - to groups
- users can edit documents
    - collaborative
    - share cursors & viewports
- group-owned directories
- live-replication on all my devices
    - of all my documents
    - both owned and observed
- incremental document projection
    - on each peer
    - project all known documents
    - allows full text search
    - allows semantic search
    - LD metadata is also indexed

### Text Stack
- Kotlin
- Kuilt + Ktor
- Metro DI
- Compose Multiplatform + Circuit
- On desktop
    - Nucleus
    - Jewel or other theme?
      Architecture
- Using repositories?
- Using use-cases?
- How to make UI reactive based on CRDT changes?

### Using kuilt
- only use fabrics from kuilt
- composite loom of all available fabrics on each target platform
- build on primitives of kuilt
- cross-device editing session
    - room for editing meta
        - per device per open document
    - room per open document
- collaborative editing sessions
    - session joining
        - invite token
        - group membership
    - room for editing meta
        - per editor user
    - room for the document itself

