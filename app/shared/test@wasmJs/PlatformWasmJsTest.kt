package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.ui.di.WasmJsAppGraphs
import io.github.ptitjes.lava.ui.di.getPlatformAppGraph
import io.kotest.assertions.nondeterministic.until
import io.kotest.assertions.withClue
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

val PlatformWasmJsTest by testSuite {
    test("reports a non-blank platform app graph.") {
        assertTrue(getPlatformAppGraph().peerId.isNotBlank())
    }

    test("End-to-end two-instance shared editing over localhost WebSockets: Share Root -> Join Shared Root -> Open Document -> Concurrent Fugue Editing, FTS5/Backlinks Projection, & Live Presence Carets") {
        val graphHost = WasmJsAppGraphs.create(peerId = "peer-wasm-host")
        val graphJoiner = WasmJsAppGraphs.create(peerId = "peer-wasm-joiner")

        try {
            // 1. Host creates a Root and an initial Document
            val hostRoot = graphHost.treeRepository.createRoot("Shared Team Vault", rootId = "root-team-e2e")
            graphHost.treeRepository.createDocRef(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                name = "DesignDoc.md",
            )
            graphHost.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                offset = 0,
                text = "Hello",
            )

            // 2. Host shares the Root via SyncRepository.hostSharedRoot (as triggered by RootAccessPolicyPresenter)
            val inviteUri = graphHost.syncRepository.hostSharedRoot(hostRoot.rootId)
            val parsedInvite = requireNotNull(LavaRendezvous.parseRootInviteUri(inviteUri))
            assertEquals("root-team-e2e", parsedInvite.rootId)
            assertTrue(parsedInvite.roomKey.isNotBlank())

            // 3. Joiner joins the Shared Root via SyncRepository.joinSharedRoot (as triggered by TreeNavigatorPresenter)
            val joinedRoot = graphJoiner.syncRepository.joinSharedRoot(parsedInvite)
            assertEquals("root-team-e2e", joinedRoot.rootId)
            assertTrue(joinedRoot.isShared)

            // 4. Verify DesignDoc.md replicates to Joiner's TreeRepository and its initial content converges
            val joinerTreeFlow = graphJoiner.treeRepository.observeTree(hostRoot.rootId)
            withClue("Step 4 DesignDoc in tree") { until(15.seconds) { joinerTreeFlow.value.any { it.name == "DesignDoc.md" } } }

            // 5. Both Host and Joiner open DesignDoc.md in DocumentSession / DocumentEditorPresenter
            val handleHost = graphHost.documentRepository.acquireSession(hostRoot.rootId, "doc-collab-1")
            val handleJoiner = graphJoiner.documentRepository.acquireSession(hostRoot.rootId, "doc-collab-1")

            val hostDocFlow = graphHost.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-1")
            val joinerDocFlow = graphJoiner.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-1")
            val hostPresenceFlow = graphHost.documentRepository.observePresence("doc-collab-1")
            val joinerPresenceFlow = graphJoiner.documentRepository.observePresence("doc-collab-1")

            withClue("Step 5 Joiner text == Hello") {
                until(15.seconds) {
                    joinerDocFlow.value.text == "Hello"
                }
            }

            // 6. Joiner appends " World" and moves cursor to offset 11; Host observes live text and caret convergence
            graphJoiner.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-1",
                offset = 5,
                text = " World {?schema:mentions}TargetNote{/}",
            )
            graphJoiner.documentRepository.updateLocalCaret(
                docId = "doc-collab-1",
                offset = 11,
                selectionStart = 6,
                selectionEnd = 11,
            )

            withClue("Step 6 Host text updated (was '${hostDocFlow.value.text}')") {
                until(15.seconds) {
                    hostDocFlow.value.text == "Hello World {?schema:mentions}TargetNote{/}"
                }
            }
            assertEquals("Hello World {?schema:mentions}TargetNote{/}", hostDocFlow.value.text)

            // Verify Host's FTS5 search index and Quad Store backlinks were updated by remote DocumentReplicator merge
            withClue("Step 6 FTS5 search") {
                until(15.seconds) {
                    graphHost.searchRepository.search("World").any { it.docId == "doc-collab-1" }
                }
            }
            withClue("Step 6 Backlinks") {
                until(15.seconds) {
                    graphHost.searchRepository.getBacklinks("TargetNote").any { it.sourceDocId == "doc-collab-1" }
                }
            }

            // Verify Host observes Joiner's live remote caret over PresenceChannel
            withClue("Step 6 Host observes Joiner caret") {
                until(15.seconds) {
                    hostPresenceFlow.value.remoteCarets.any {
                        it.peerId == graphJoiner.peerId && it.offset == 11 && it.selectionStart == 6 && it.selectionEnd == 11
                    }
                }
            }

            // 7. Host updates its local caret; Joiner observes Host's remote caret
            graphHost.documentRepository.updateLocalCaret(
                docId = "doc-collab-1",
                offset = 5,
            )
            withClue("Step 7 Joiner observes Host caret") {
                until(15.seconds) {
                    joinerPresenceFlow.value.remoteCarets.any {
                        it.peerId == graphHost.peerId && it.offset == 5
                    }
                }
            }

            // 8. Host creates a second document AFTER the room is connected, types into it, and Joiner opens it in EditorGridPresenter
            graphHost.treeRepository.createDocRef(
                rootId = hostRoot.rootId,
                docId = "doc-collab-2",
                name = "LateCreated.md",
            )
            graphHost.documentRepository.insertText(
                rootId = hostRoot.rootId,
                docId = "doc-collab-2",
                offset = 0,
                text = "Late document content",
            )

            withClue("Step 8 LateCreated in tree") { until(15.seconds) { joinerTreeFlow.value.any { it.name == "LateCreated.md" } } }
            val joinerLateDocFlow = graphJoiner.documentRepository.observeDocument(hostRoot.rootId, "doc-collab-2")
            withClue("Step 8 Joiner late doc text") {
                until(15.seconds) {
                    joinerLateDocFlow.value.text == "Late document content"
                }
            }
            assertEquals("Late document content", joinerLateDocFlow.value.text)

            handleHost.close()
            handleJoiner.close()
        } finally {
            graphJoiner.close()
            graphHost.close()
        }
    }
}
