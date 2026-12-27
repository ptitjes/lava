package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.document.DocumentState
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.ui.di.WasmJsAppGraphs
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val PlatformWasmJsTest by testSuite {
    test("reports a non-blank platform app graph.") {
        val (coreGraph, appGraph) = WasmJsAppGraphs.createDefault()
        coreGraph.start()
        try {
            assertTrue(coreGraph.peerId.isNotBlank())
            assertNotNull(appGraph.circuit)
        } finally {
            appGraph.close()
            coreGraph.close()
        }
    }

    test("End-to-end two-instance shared editing over localhost WebSockets: Share Root -> Join Shared Root -> Open Document -> Concurrent Fugue Editing, FTS5/Backlinks Projection, & Live Presence Carets") {
        io.github.ptitjes.lava.core.net.InMemoryMeshLoom.reset()
        val (graphHost, appHost) = WasmJsAppGraphs.createInMemory(peerId = "peer-wasm-host")
        val (graphJoiner, appJoiner) = WasmJsAppGraphs.createInMemory(peerId = "peer-wasm-joiner")
        graphHost.start()
        graphJoiner.start()

        try {
            // 1. Host creates a Root and an initial Document
            val hostRoot = graphHost.treeStore.createRoot("Shared Team Root", rootId = RootId("root-team-e2e"))
            graphHost.treeStore.createDocRef(
                rootId = hostRoot.rootId,
                docId = DocId("doc-collab-1"),
                name = "DesignDoc.md",
            )
            graphHost.documentStore.insertText(
                docId = DocId("doc-collab-1"),
                offset = 0,
                text = "Hello",
                rootId = hostRoot.rootId,
            )

            // 2. Host authorizes Joiner's PersonaId and shares the Root via SyncCoordinator.hostSharedRoot
            val hostIdent = graphHost.identityStore.getOrCreateIdentity()
            val joinerIdent = graphJoiner.identityStore.getOrCreateIdentity()
            graphHost.accessPolicyStore.grantAccess(
                hostRoot.rootId,
                hostIdent.userId,
                io.github.ptitjes.lava.core.foundation.AccessRole.Owner,
            )
            graphHost.accessPolicyStore.grantAccess(
                hostRoot.rootId,
                joinerIdent.userId,
                io.github.ptitjes.lava.core.foundation.AccessRole.Editor,
            )
            val inviteUri = graphHost.syncCoordinator.hostSharedRoot(hostRoot.rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            assertEquals(RootId("root-team-e2e"), parsedInvite.rootId)
            assertTrue(parsedInvite.roomKey.isNotBlank())

            // 3. Joiner joins the Shared Root via SyncCoordinator.joinSharedRoot
            val joinedRoot = graphJoiner.syncCoordinator.joinSharedRoot(parsedInvite)
            assertEquals(RootId("root-team-e2e"), joinedRoot.rootId)
            assertTrue(joinedRoot.isShared)

            // 4. Verify DesignDoc.md replicates to Joiner's TreeStore and its initial content converges
            val joinerTreeFlow = graphJoiner.treeStore.observeTree(hostRoot.rootId)
            withClue("Step 4 DesignDoc in tree") { until(15.seconds) { joinerTreeFlow.value.any { it.name == "DesignDoc.md" } } }

            // 5. Both Host and Joiner open DesignDoc.md in DocumentStore / DocumentEditorPresenter
            val handleHost = graphHost.documentStore.acquireLease(DocId("doc-collab-1"))
            val handleJoiner = graphJoiner.documentStore.acquireLease(DocId("doc-collab-1"))

            var hostDocState = DocumentState(DocId("doc-collab-1"), hostRoot.rootId, "doc-collab-1", "")
            var joinerDocState = DocumentState(DocId("doc-collab-1"), hostRoot.rootId, "doc-collab-1", "")
            val hostDocJob = graphHost.projectionPipeline.scope.launch {
                graphHost.documentStore.observeDocument(DocId("doc-collab-1"), hostRoot.rootId).collect { hostDocState = it }
            }
            val joinerDocJob = graphJoiner.projectionPipeline.scope.launch {
                graphJoiner.documentStore.observeDocument(DocId("doc-collab-1"), hostRoot.rootId).collect { joinerDocState = it }
            }
            val hostPresenceFlow = graphHost.presenceService.observePresenceState(DocId("doc-collab-1"))
            val joinerPresenceFlow = graphJoiner.presenceService.observePresenceState(DocId("doc-collab-1"))

            withClue("Step 5 Joiner text == Hello") {
                until(15.seconds) {
                    joinerDocState.text == "Hello"
                }
            }

            // 6. Joiner appends " World" and moves cursor to offset 11; Host observes live text and caret convergence
            graphJoiner.documentStore.insertText(
                docId = DocId("doc-collab-1"),
                offset = 5,
                text = " World [TargetNote]{?schema:mentions}",
                rootId = hostRoot.rootId,
            )
            graphJoiner.presenceService.updateLocalCaret(
                docId = DocId("doc-collab-1"),
                offset = 11,
                selectionStart = 6,
                selectionEnd = 11,
            )

            withClue("Step 6 Host text updated (was '${hostDocState.text}')") {
                until(15.seconds) {
                    hostDocState.text == "Hello World TargetNote"
                }
            }
            assertEquals("Hello World TargetNote", hostDocState.text)

            // Verify Host's FTS5 search index and Quad Store backlinks were updated by remote DocumentReplicator merge
            withClue("Step 6 FTS5 search") {
                until(15.seconds) {
                    graphHost.searchQueryService.search("World").any { it.docId == DocId("doc-collab-1") }
                }
            }
            withClue("Step 6 Backlinks") {
                until(15.seconds) {
                    graphHost.searchQueryService.getBacklinks("TargetNote").any { it.sourceDocId == DocId("doc-collab-1") }
                }
            }

            // Verify Host observes Joiner's live remote caret over PresenceChannel
            withClue("Step 6 Host observes Joiner caret") {
                until(15.seconds) {
                    hostPresenceFlow.value.remoteCarets.any {
                        it.peerId.value == graphJoiner.peerId &&
                            it.personaId == joinerIdent.userId &&
                            it.offset == 11 &&
                            it.selectionStart == 6 &&
                            it.selectionEnd == 11
                    }
                }
            }

            // 7. Host updates its local caret; Joiner observes Host's remote caret
            graphHost.presenceService.updateLocalCaret(
                docId = DocId("doc-collab-1"),
                offset = 5,
            )
            withClue("Step 7 Joiner observes Host caret") {
                until(15.seconds) {
                    joinerPresenceFlow.value.remoteCarets.any {
                        it.peerId.value == graphHost.peerId &&
                            it.personaId == hostIdent.userId &&
                            it.offset == 5
                    }
                }
            }

            // 8. Host creates a second document AFTER the room is connected, types into it, and Joiner opens it
            graphHost.treeStore.createDocRef(
                rootId = hostRoot.rootId,
                docId = DocId("doc-collab-2"),
                name = "LateCreated.md",
            )
            graphHost.documentStore.insertText(
                docId = DocId("doc-collab-2"),
                offset = 0,
                text = "Late document content",
                rootId = hostRoot.rootId,
            )

            withClue("Step 8 LateCreated in tree") { until(15.seconds) { joinerTreeFlow.value.any { it.name == "LateCreated.md" } } }
            var joinerLateDocState = DocumentState(DocId("doc-collab-2"), hostRoot.rootId, "doc-collab-2", "")
            val joinerLateDocJob = graphJoiner.projectionPipeline.scope.launch {
                graphJoiner.documentStore.observeDocument(DocId("doc-collab-2"), hostRoot.rootId).collect { joinerLateDocState = it }
            }
            withClue("Step 8 Joiner late doc text") {
                until(15.seconds) {
                    joinerLateDocState.text == "Late document content"
                }
            }
            assertEquals("Late document content", joinerLateDocState.text)

            handleHost.release()
            handleJoiner.release()
            hostDocJob.cancel()
            joinerDocJob.cancel()
            joinerLateDocJob.cancel()
        } finally {
            appJoiner.close()
            appHost.close()
            graphJoiner.close()
            graphHost.close()
        }
    }
}
