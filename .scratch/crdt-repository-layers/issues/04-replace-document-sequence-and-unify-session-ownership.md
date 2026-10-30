# 04: Replace DocumentSequence with Document<S> and Unify Single-Path Ownership in DocumentSessionManager

**What to build:** Delete `DocumentSequence` and `core`'s duplicate `UndoManager`, replace them with `Text` / `RichText<T>` (`Document<S>`) plus `DurableStore` persistence extensions in `core`, and eliminate the dual document path in `LavaDocumentRepository` so `DocumentSessionManager` is the sole owner of active in-memory `DocumentSession` instances.

**Blocked by:** 01: Factor Out Generic UndoManager<S, E>, EditResult<S, R>, and Reactive Document<S> in kuilt-ext-rich-text

**Status:** resolved

- [x] `DocumentSequence.kt` and `core/src/UndoManager.kt` are removed from `core`; `DurableStore` `save` and `load` helpers for `Text` (`Document<TextCrdt>`) are provided in `core` using `DurableStoreKeys.docContent`, `docText`, and `docFrontier`.
- [x] `DocumentSession` wraps `Text` (`Document<TextCrdt>`) directly, observing `document.stateFlow` / `document.mutations` and using `document.undo()`, `document.redo()`, `document.flushActiveGroup()`, `document.piece()`, and `document.applyPatch()`.
- [x] `LavaDocumentRepository` removes `openDocuments`, `documentFlows`, `presenceFlows`, `localCarets`, `docMutationListeners`, and `documentEventListeners`, routing all mutations (`insertText`, `deleteText`, `replaceRange`, `undo`, `redo`, `applyChange`, `mergeRemoteDocumentState`, `updateLocalCaret`) and observations (`observeDocument`, `observePresence`) through `DocumentSessionManager`.
- [x] Cold one-shot reads (`readDocumentText`, `encodeDocumentState`) read from the active `DocumentSession` in `DocumentSessionManager` if present, or decode directly from `DurableStore` without warming an idle session when closed.
- [x] All `core` and `app/shared` document session, coalescing, undo/redo, and repository tests pass with `./kotlin test -p jvm -m core`.
