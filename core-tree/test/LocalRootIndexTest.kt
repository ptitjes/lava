package io.github.ptitjes.lava.core.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.foundation.toRootId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import us.tractat.kuilt.crdt.LWWMap
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val LocalRootIndexTest by testSuite {

    test("creating personal roots durably records their RootIds in the local Root index.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))

        val personal1 = treeStore.createRoot("Personal Notes", rootId = RootId("root-personal-1"))
        val personal2 = treeStore.createRoot("Work Projects", rootId = RootId("root-personal-2"))

        val index = store.readLocalRootIndex()
        assertEquals(setOf(RootId("root-personal-1"), RootId("root-personal-2")), index)

        val directIndex = store.read(DurableStoreKeys.localRootIndex())
        assertEquals(setOf(RootId("root-personal-1"), RootId("root-personal-2")), directIndex)

        treeStore.close()
    }

    test("marking a root as shared durably records its RootId in the local Root index.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))

        val root = treeStore.createRoot("Team Space", rootId = RootId("root-team"))
        treeStore.setRootShared(root.rootId, isShared = true)

        val index = store.readLocalRootIndex()
        assertTrue(index.contains(RootId("root-team")))

        val manifest = store.read(DurableStoreKeys.rootManifest(RootId("root-team")))
        assertNotNull(manifest)
        assertTrue(manifest.isShared)

        treeStore.close()
    }

    test("joining and opening a shared root in another TreeStore records its RootId in the local Root index.") {
        val store = InMemoryDurableStore()

        // Peer 1 creates shared root
        val treeStore1 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        val sharedRoot = treeStore1.createRoot("Shared Docs", rootId = RootId("root-shared-docs"))
        treeStore1.setRootShared(sharedRoot.rootId, isShared = true)
        treeStore1.close()

        // Peer 2 joins existing shared root by opening it
        val treeStore2 = LavaTreeStore(store = store, peerId = ReplicaId("peer-2"))
        val opened = treeStore2.getOrOpenRoot(RootId("root-shared-docs"))
        assertNotNull(opened)
        assertEquals("Shared Docs", opened.manifest.name)
        assertTrue(opened.manifest.isShared)

        val index = store.readLocalRootIndex()
        assertTrue(index.contains(RootId("root-shared-docs")))

        treeStore2.close()
    }

    test("merging a remote Personal Root Catalog persists all RootIds in the local Root index.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-local"))

        var remoteCatalog = LWWMap.empty<String, RootManifest>()
        val manifestA = RootManifest(rootId = RootId("root-remote-a"), name = "Remote A", createdAt = 1000L)
        val manifestB = RootManifest(rootId = RootId("root-remote-b"), name = "Remote B", createdAt = 2000L)
        val patchA = remoteCatalog.set(ReplicaId("peer-remote"), 1L, manifestA.rootId.value, manifestA)
        remoteCatalog = remoteCatalog.piece(patchA.delta)
        val patchB = remoteCatalog.set(ReplicaId("peer-remote"), 2L, manifestB.rootId.value, manifestB)
        remoteCatalog = remoteCatalog.piece(patchB.delta)

        treeStore.mergeRootCatalog(remoteCatalog)

        val index = store.readLocalRootIndex()
        assertTrue(index.contains(RootId("root-remote-a")))
        assertTrue(index.contains(RootId("root-remote-b")))

        val roots = treeStore.roots.value
        assertEquals(2, roots.size)
        assertTrue(roots.any { it.rootId == RootId("root-remote-a") && it.name == "Remote A" })
        assertTrue(roots.any { it.rootId == RootId("root-remote-b") && it.name == "Remote B" })

        treeStore.close()
    }

    test("closing and reopening TreeStore rediscovers all personal and shared roots with accurate metadata.") {
        val store = InMemoryDurableStore()

        // Session 1: Create personal and shared roots
        val treeStore1 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        val r1 = treeStore1.createRoot("Personal Vault", rootId = RootId("root-p1"))
        val r2 = treeStore1.createRoot("Shared Workspace", rootId = RootId("root-s1"))
        treeStore1.setRootShared(r2.rootId, isShared = true)
        treeStore1.renameRoot(r1.rootId, "Renamed Vault")
        treeStore1.close()

        // Session 2: Reopen TreeStore against same DurableStore
        val treeStore2 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        treeStore2.refreshRoots()

        val restoredRoots = treeStore2.roots.value
        assertEquals(2, restoredRoots.size)

        val personalItem = restoredRoots.find { it.rootId == RootId("root-p1") }
        assertNotNull(personalItem)
        assertEquals("Renamed Vault", personalItem.name)
        assertFalse(personalItem.isShared)

        val sharedItem = restoredRoots.find { it.rootId == RootId("root-s1") }
        assertNotNull(sharedItem)
        assertEquals("Shared Workspace", sharedItem.name)
        assertTrue(sharedItem.isShared)

        treeStore2.close()
    }

    test("post-restart writes to TreeStore advance the root catalog Lamport clock and preserve updates") {
        val store = InMemoryDurableStore()

        // Session 1: Create a root
        val treeStore1 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        val r1 = treeStore1.createRoot("Initial Name", rootId = RootId("root-persist-clock"))
        treeStore1.close()

        // Session 2: Reopen TreeStore and perform a modification
        val treeStore2 = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        treeStore2.refreshRoots()
        treeStore2.renameRoot(r1.rootId, "Updated Name")

        val catalog2 = treeStore2.getRootCatalog()
        assertEquals("Updated Name", catalog2.entries["root-persist-clock"]?.name)

        // Remote peer has a concurrent edit at timestamp 1L
        var remoteCatalog = LWWMap.empty<String, RootManifest>()
        val staleRemoteManifest = RootManifest(rootId = r1.rootId, name = "Stale Remote Name")
        val patch =
            remoteCatalog.set(ReplicaId("peer-2"), 1L, r1.rootId.value, staleRemoteManifest)
        remoteCatalog = remoteCatalog.piece(patch.delta)

        // Merge stale remote: local rename at timestamp 2L MUST win over timestamp 1L
        treeStore2.mergeRootCatalog(remoteCatalog)
        assertEquals("Updated Name", treeStore2.getRootCatalog().entries["root-persist-clock"]?.name)

        treeStore2.close()
    }

    test("concurrent root creations and joins safely record all roots into the local Root index.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-concurrent"))

        val count = 20
        coroutineScope {
            val jobs = (1..count).map { i ->
                async {
                    treeStore.createRoot("Root $i", rootId = RootId("root-$i"))
                }
            }
            jobs.awaitAll()
        }

        val index = store.readLocalRootIndex()
        assertEquals(count, index.size)
        for (i in 1..count) {
            assertTrue(index.contains(RootId("root-$i")))
        }

        treeStore.close()
    }

    test("merging a remote catalog replaces a placeholder manifest on an already-open root and persists it.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-phone"))
        val remoteRootId = RootId("root-d45b842")

        // Simulate remote tree arriving before catalog: getOrOpenRoot persists a placeholder with name = rootId
        val opened = treeStore.getOrOpenRoot(remoteRootId)
        assertNotNull(opened)
        assertEquals(remoteRootId.value, opened.manifest.name)

        var remoteCatalog = LWWMap.empty<String, RootManifest>()
        val realManifest = RootManifest(rootId = remoteRootId, name = "Personal", createdAt = 4200L)
        val patch = remoteCatalog.set(ReplicaId("peer-desktop"), 1L, remoteRootId.value, realManifest)
        remoteCatalog = remoteCatalog.piece(patch.delta)

        treeStore.mergeRootCatalog(remoteCatalog)

        assertEquals("Personal", opened.manifest.name)
        assertEquals("Personal", treeStore.roots.value.find { it.rootId == remoteRootId }?.name)
        assertEquals("Personal", store.read(DurableStoreKeys.rootManifest(remoteRootId))?.name)
        assertEquals(4200L, store.read(DurableStoreKeys.rootManifest(remoteRootId))?.createdAt)

        treeStore.close()

        // Restarting still sees the real name from disk
        val reopened = LavaTreeStore(store = store, peerId = ReplicaId("peer-phone"))
        reopened.refreshRoots()
        assertEquals("Personal", reopened.roots.value.find { it.rootId == remoteRootId }?.name)
        reopened.close()
    }

    test("merging a remote catalog applies a remote rename while preserving local isShared.") {
        val store = InMemoryDurableStore()
        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        val root = treeStore.createRoot("Original", rootId = RootId("root-shared-rename"))
        treeStore.setRootShared(root.rootId, isShared = true)

        var remoteCatalog = LWWMap.empty<String, RootManifest>()
        val renamedManifest =
            RootManifest(rootId = root.rootId, name = "Renamed Remotely", isShared = false)
        val patch = remoteCatalog.set(ReplicaId("peer-2"), 10L, root.rootId.value, renamedManifest)
        remoteCatalog = remoteCatalog.piece(patch.delta)

        treeStore.mergeRootCatalog(remoteCatalog)

        val updated = treeStore.roots.value.find { it.rootId == root.rootId }
        assertNotNull(updated)
        assertEquals("Renamed Remotely", updated.name)
        assertTrue(updated.isShared)
        assertEquals("Renamed Remotely", store.read(DurableStoreKeys.rootManifest(root.rootId))?.name)
        assertTrue(store.read(DurableStoreKeys.rootManifest(root.rootId))?.isShared == true)

        treeStore.close()
    }

    test("merging remote tree state from a newly created root populates the name on a placeholder root.") {
        val desktopStore = InMemoryDurableStore()
        val phoneStore = InMemoryDurableStore()
        val desktop = LavaTreeStore(store = desktopStore, peerId = ReplicaId("peer-desktop"))
        val phone = LavaTreeStore(store = phoneStore, peerId = ReplicaId("peer-phone"))

        try {
            val remoteRoot = desktop.createRoot("Personal", rootId = RootId("root-d45b842"))
            val treeBytes = desktop.encodeTreeState(remoteRoot.rootId)
            assertNotNull(treeBytes)

            val merged = phone.mergeRemoteTreeState(remoteRoot.rootId, treeBytes)
            assertTrue(merged)

            val phoneRoot = phone.roots.value.find { it.rootId == remoteRoot.rootId }
            assertNotNull(phoneRoot)
            assertEquals("Personal", phoneRoot.name)
            assertEquals(
                "Personal",
                phoneStore.read(DurableStoreKeys.rootManifest(remoteRoot.rootId))?.name,
            )
        } finally {
            phone.close()
            desktop.close()
        }
    }

    test("blank root IDs are rejected and pruned from the local Root index.") {
        val store = InMemoryDurableStore()
        store.write(
            DurableStoreKeys.localRootIndex(),
            setOf(RootId(""), RootId.DEFAULT_PERSONAL),
        )
        store.write(
            DurableStoreKeys.rootManifest(RootId("")),
            RootManifest(rootId = RootId(""), name = "", createdAt = 0L, isShared = false),
        )
        store.write(
            DurableStoreKeys.rootManifest(RootId.DEFAULT_PERSONAL),
            RootManifest(rootId = RootId.DEFAULT_PERSONAL, name = "Personal", createdAt = 1000L),
        )

        val treeStore = LavaTreeStore(store = store, peerId = ReplicaId("peer-1"))
        try {
            assertNull(treeStore.getOrOpenRoot(RootId("")))
            assertNull(treeStore.getOrOpenRoot(RootId("   ")))
            assertFailsWith<IllegalArgumentException> {
                treeStore.createRoot("Bogus", rootId = RootId(""))
            }

            var remoteCatalog = LWWMap.empty<String, RootManifest>()
            val blankManifest = RootManifest(rootId = RootId(""), name = "", createdAt = 0L)
            val patch = remoteCatalog.set(ReplicaId("peer-remote"), 1L, "", blankManifest)
            remoteCatalog = remoteCatalog.piece(patch.delta)
            treeStore.mergeRootCatalog(remoteCatalog)

            treeStore.refreshRoots()
            assertEquals(listOf(RootId.DEFAULT_PERSONAL), treeStore.roots.value.map { it.rootId })
            assertEquals(setOf(RootId.DEFAULT_PERSONAL), store.readLocalRootIndex())
        } finally {
            treeStore.close()
        }
    }
}
