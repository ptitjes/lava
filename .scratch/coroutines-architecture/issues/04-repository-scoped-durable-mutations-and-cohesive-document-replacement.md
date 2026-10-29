# 04: Repository-Scoped Durable Mutations and Cohesive Document Range Replacement

**What to build:** Ensure multi-step durable state mutations in `TreeRepository`, `AccessRepository`, `SyncRepository`, `IdentityRepository`, and `DocumentSessionManager` execute atomically on the owning repository's `CoroutineScope` (`scope.async { ... }.await()`) so that cancelling a calling Circuit presenter's UI scope mid-flight never leaves half-persisted **Root**, **Root Access Policy**, **Key Epoch**, or **Document Session** state on disk. Expose a cohesive atomic range/content replacement operation on `DocumentSession` and `DocumentRepository` so `DocumentEditorPresenter` never splits full-document or block reconstructions into separate cancellable `deleteText` + `insertText` launches.

**Blocked by:** 02: Constructor-Injected Dispatchers and Main-Safe DurableStore and Repository Boundaries

**Status:** ready-for-agent

- [ ] Multi-step durable mutations in `TreeRepository` (`createRoot`, `renameRoot`, `createNode`, `moveNode`, `moveNodeAcrossRoots`, `deleteNode`, `togglePin`), `AccessRepository` (`grantAccess`, `revokeAccess`, `mergeRemotePolicy`), `IdentityRepository` (`importDelegatedIdentity`, `revokeDevice`), and `SyncRepository` (`hostSharedRoot`, `joinSharedRoot`, `rotateSharedRootEpoch`) execute on the repository's `scope` (`scope.async { ... }.await()`) so UI scope cancellation does not abort in-flight persistence or event emission while `close()` still cancels work cleanly.
- [ ] `DocumentSession` and `DocumentSessionManager` run final undo-group flushing and **Durable Store** persistence during `releaseSession` on the manager's scope (or `withContext(NonCancellable)` during teardown) so session release or editor closure never drops the final save.
- [ ] `DocumentRepository` and `DocumentSession` provide a single atomic text replacement operation (`replaceRange` / `replaceText`) that performs deletion and insertion within one **Undo Group**, one **Durable Store** write, and one `DocumentChangeEvent.ContentChanged` emission.
- [ ] `DocumentEditorPresenter` uses the single atomic replacement operation for block and frontmatter updates instead of sequential `deleteText` followed by `insertText`.
- [ ] Multiplatform tests verify that cancelling a caller's `Job` mid-way through `moveNodeAcrossRoots`, `revokeAccess`, or document text replacement still completes the full durable mutation without data loss or duplicate nodes, with `./kotlin test` passing.
