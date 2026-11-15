package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.RootId
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val TestLavaWorkspaceLifecycleTest by testSuite {

    test("TestLavaWorkspace close is idempotent and gracefully closes all services") {
        val store = InMemoryDurableStore()
        val ws = TestLavaWorkspace(
            store = store,
            peerId = ReplicaId("peer-lifecycle"),
        )

        val root = ws.treeStore.createRoot("Vault", rootId = RootId("root-lifecycle"))
        ws.documentStore.insertText(
            docId = DocId("Doc.md"),
            offset = 0,
            text = "Initial content",
            rootId = root.rootId,
        )

        // Initial close
        ws.close()

        // Multiple consecutive close calls must be idempotent and not throw
        ws.close()
        ws.close()
    }
}
