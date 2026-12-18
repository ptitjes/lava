package io.github.ptitjes.lava.core.runtime
import io.github.ptitjes.lava.core.text.Document
import io.github.ptitjes.lava.core.text.Text

import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.foundation.di.CoreConfig
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertSame

public val CoreGraphTest by testSuite {
    test("CoreGraph creation, ReplicaId provisioning, start, and idempotent close") {
        val store = InMemoryDurableStore()
        val peerId = "peer-core-test"
        val loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId))
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val personaStore = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
        val personaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)

        val graph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH),
                    peerId = peerId,
                    loom = loom,
                    deviceKeyStore = deviceKeyStore,
                    personaStore = personaStore,
                    personaCache = personaCache,
                    dispatcher = Dispatchers.Default,
                )

        assertEquals(ReplicaId(peerId), graph.replicaId)
        assertSame(graph.projectionPipeline, graph.projectionService)
        assertEquals(LavaDocumentStore.DEFAULT_EVICTION_TIMEOUT_MS, graph.config.documentEvictionTimeoutMs)
        assertEquals(LavaDocumentStore.DEFAULT_DEBOUNCE_TIMEOUT_MS, graph.config.documentDebounceTimeoutMs)

        graph.start()

        // Idempotent close: calling twice should not throw
        graph.close()
        graph.close()
    }

    test("CoreGraph close is idempotent after document and tree mutations") {
        val store = InMemoryDurableStore()
        val graph = createTestCoreGraph(store = store, peerId = "peer-lifecycle")

        val root = graph.treeStore.createRoot("Vault", rootId = io.github.ptitjes.lava.core.foundation.RootId("root-lifecycle"))
        graph.documentStore.insertText(
            docId = io.github.ptitjes.lava.core.foundation.DocId("Doc.md"),
            offset = 0,
            text = "Initial content",
            rootId = root.rootId,
        )

        graph.close()
        graph.close()
        graph.close()
    }

    test("CoreGraph supports createDynamicGraphFactory overrides with @BindingContainer") {
        val store = InMemoryDurableStore()
        val peerId = "peer-dynamic-test"
        val loom = InMemoryMeshLoom(selfPeerId = PeerId(peerId))
        val deviceKeyStore = InMemoryDeviceKeyStore()
        val personaStore = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
        val personaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)

        val graph =
            createGraphFactory<CoreGraph.Factory>()
                .create(
                    store = store,
                    database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH),
                    peerId = peerId,
                    loom = loom,
                    deviceKeyStore = deviceKeyStore,
                    personaStore = personaStore,
                    personaCache = personaCache,
                    dispatcher = Dispatchers.Default,
                    config = CoreConfig(
                        documentEvictionTimeoutMs = 0L,
                        documentDebounceTimeoutMs = 0L,
                        userId = "test-user-override",
                    ),
                )

        assertEquals(0L, graph.config.documentEvictionTimeoutMs)
        assertEquals(0L, graph.config.documentDebounceTimeoutMs)
        assertEquals("test-user-override", graph.config.userId)
        val docStore = graph.documentStore as LavaDocumentStore
        assertEquals(0L, docStore.evictionTimeoutMs)
        assertEquals(0L, docStore.debounceTimeoutMs)

        graph.close()
    }
}
