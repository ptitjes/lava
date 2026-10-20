package io.github.ptitjes.lava.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.repository.SqliteTreeExpansionStorage
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import us.tractat.kuilt.ext.tree.FileSystemDurableStore
import us.tractat.kuilt.ext.tree.StoreKey
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

val DualTierPersistenceAndIdentityBootstrappingTest by testSuite {

    testSuite("Profile directory resolution rules") {
        test("honors explicit --data-dir with equals sign first") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = arrayOf("--data-dir=/custom/profile/path"),
                env = mapOf("XDG_DATA_HOME" to "/xdg/data", "LAVA_DATA_DIR" to "/ignored/lava"),
                osName = "Linux",
                userHome = "/home/alice",
            )
            assertEquals("/custom/profile/path", resolved)
        }

        test("honors explicit --data-dir with space separation first") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = arrayOf("--verbose", "--data-dir", "/space/profile/dir", "--port", "8080"),
                env = mapOf("XDG_DATA_HOME" to "/xdg/data"),
                osName = "Linux",
                userHome = "/home/alice",
            )
            assertEquals("/space/profile/dir", resolved)
        }

        test("falls back to XDG_DATA_HOME/lava when non-blank") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = emptyArray(),
                env = mapOf("XDG_DATA_HOME" to "/home/alice/.config/data", "LAVA_DATA_DIR" to "/ignored"),
                osName = "Linux",
                userHome = "/home/alice",
            )
            assertEquals("/home/alice/.config/data/lava", resolved)
        }

        test("ignores LAVA_DATA_DIR and XDG_DATA_DIRS") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = emptyArray(),
                env = mapOf("LAVA_DATA_DIR" to "/ignored/dir", "XDG_DATA_DIRS" to "/ignored/dirs"),
                osName = "Linux",
                userHome = "/home/alice",
            )
            assertEquals("/home/alice/.local/share/lava", resolved)
        }

        test("defaults to ~/.local/share/lava on Linux when XDG_DATA_HOME is missing") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = emptyArray(),
                env = emptyMap(),
                osName = "Linux",
                userHome = "/home/alice",
            )
            assertEquals("/home/alice/.local/share/lava", resolved)
        }

        test("defaults to ~/Library/Application Support/lava on macOS") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = emptyArray(),
                env = emptyMap(),
                osName = "Mac OS X",
                userHome = "/Users/alice",
            )
            assertEquals("/Users/alice/Library/Application Support/lava", resolved)
        }

        test("defaults to LOCALAPPDATA/lava on Windows") {
            val resolved = ProfileDirectoryResolver.resolve(
                args = emptyArray(),
                env = mapOf("LOCALAPPDATA" to "C:\\Users\\alice\\AppData\\Local"),
                osName = "Windows 11",
                userHome = "C:\\Users\\alice",
            )
            assertEquals("C:\\Users\\alice\\AppData\\Local\\lava", resolved)
        }
    }

    testSuite("FileSystemDurableStore with kotlinx-io") {
        test("persists, reads, lists, and deletes hierarchical keys on disk") {
            val tempDir = java.nio.file.Files.createTempDirectory("lava_store_test_").toFile()
            try {
                val storePath = Path(tempDir.absolutePath)
                var store = FileSystemDurableStore(storePath, SystemFileSystem)

                val key1 = StoreKey("roots/root-a/manifest.json")
                val key2 = StoreKey("roots/root-a/tree.crdt")
                val key3 = StoreKey("docs/doc-1/content.txt")

                store.writeAtomically(key1, "{\"name\":\"Root A\"}".encodeToByteArray())
                store.writeAtomically(key2, byteArrayOf(1, 2, 3, 4))
                store.writeAtomically(key3, "Hello World".encodeToByteArray())

                assertEquals("{\"name\":\"Root A\"}", store.read(key1)?.decodeToString())
                assertEquals("Hello World", store.read(key3)?.decodeToString())

                val rootKeys = store.list("roots/")
                assertEquals(listOf(key1, key2), rootKeys)

                val allKeys = store.list("")
                assertEquals(listOf(key3, key1, key2).sortedBy { it.path }, allKeys)

                // Close and reopen store from disk
                store.close()
                store = FileSystemDurableStore(storePath, SystemFileSystem)

                assertEquals("{\"name\":\"Root A\"}", store.read(key1)?.decodeToString())
                assertEquals("Hello World", store.read(key3)?.decodeToString())

                store.delete(key3)
                assertEquals(null, store.read(key3))
                assertEquals(listOf(key1, key2), store.list(""))

                store.close()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }

    testSuite("Identity bootstrapping and profile isolation") {
        test("bootstraps and persists UserIdentity, DeviceKeyPair, DeviceCertificate, and peerId on first launch") {
            val tempDir = java.nio.file.Files.createTempDirectory("lava_identity_test_").toFile()
            try {
                val store = FileSystemDurableStore(Path(tempDir.absolutePath), SystemFileSystem)
                val repo1 = LavaIdentityRepository(store)

                val identity1 = repo1.getOrCreateIdentity()
                val peerId1 = repo1.getPeerId()
                val cert1 = repo1.getDeviceCertificate()

                assertNotNull(identity1.userId)
                assertNotNull(identity1.masterPublicKeyHex)
                assertNotNull(identity1.deviceSigningPublicKeyHex)
                assertNotNull(identity1.deviceEncryptionPublicKeyHex)
                assertTrue(peerId1.startsWith("peer-"))
                assertNotNull(cert1)

                // Add a trusted contact
                repo1.addTrustedContact(
                    ContactCardState(
                        userId = "user-bob",
                        displayName = "Bob",
                        masterPublicKeyHex = "01020304",
                    ),
                )
                assertEquals(1, repo1.trustedContacts.value.size)
                repo1.close()

                // Simulate restart: Create a new repository instance pointing to the same store
                val repo2 = LavaIdentityRepository(store)
                val identity2 = repo2.getOrCreateIdentity()
                val peerId2 = repo2.getPeerId()
                val cert2 = repo2.getDeviceCertificate()

                assertEquals(identity1.userId, identity2.userId)
                assertEquals(identity1.masterPublicKeyHex, identity2.masterPublicKeyHex)
                assertEquals(identity1.deviceSigningPublicKeyHex, identity2.deviceSigningPublicKeyHex)
                assertEquals(identity1.deviceEncryptionPublicKeyHex, identity2.deviceEncryptionPublicKeyHex)
                assertEquals(peerId1, peerId2)
                assertNotNull(cert2)
                assertEquals(cert1.signature.toList(), cert2.signature.toList())

                // Verify contact keyring survived restart
                assertEquals(1, repo2.trustedContacts.value.size)
                assertEquals("user-bob", repo2.trustedContacts.value[0].userId)

                repo2.close()
                store.close()
            } finally {
                tempDir.deleteRecursively()
            }
        }

        test("separate profile directories create completely isolated identities and peerIds") {
            val tempDir1 = java.nio.file.Files.createTempDirectory("lava_prof1_").toFile()
            val tempDir2 = java.nio.file.Files.createTempDirectory("lava_prof2_").toFile()
            try {
                val store1 = FileSystemDurableStore(Path(tempDir1.absolutePath), SystemFileSystem)
                val store2 = FileSystemDurableStore(Path(tempDir2.absolutePath), SystemFileSystem)

                val repo1 = LavaIdentityRepository(store1)
                val repo2 = LavaIdentityRepository(store2)

                val id1 = repo1.getOrCreateIdentity()
                val id2 = repo2.getOrCreateIdentity()

                assertNotEquals(id1.userId, id2.userId)
                assertNotEquals(id1.masterPublicKeyHex, id2.masterPublicKeyHex)
                assertNotEquals(repo1.getPeerId(), repo2.getPeerId())

                repo1.close()
                repo2.close()
                store1.close()
                store2.close()
            } finally {
                tempDir1.deleteRecursively()
                tempDir2.deleteRecursively()
            }
        }
    }

    testSuite("SQLDelight projection persistence and self-healing recovery") {
        test("persists TreeProjection, FTS5 index, QuadStore, and expansion state across restarts") {
            val tempDir = java.nio.file.Files.createTempDirectory("lava_proj_test_").toFile()
            try {
                val storePath = Path(tempDir.absolutePath, "store")
                val dbFile = File(tempDir, "projection.db")
                val store = FileSystemDurableStore(storePath, SystemFileSystem)

                // Session 1: Create engine backed by disk store and disk SQLite database
                var driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                var engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                var expansionStorage = SqliteTreeExpansionStorage(driver)

                val root = engine.createRoot("Research Workspace", "root-research")
                val folder = root.createFolder("Articles")
                val docRef = root.createDocRef("CRDT Deep Dive", "doc-crdt", "markdown-ld", parentFolderId = folder.nodeId)
                val doc = engine.openDocument("doc-crdt", "root-research")
                doc.appendText("# CRDT Deep Dive\nExplaining state-based replication.")
                doc.save(store, "doc-crdt")

                // Update expansion state in SQLite
                expansionStorage.setNodeExpanded("root-research", folder.nodeId, true)
                val expandedBefore = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedBefore.contains(folder.nodeId))

                // Flush projections
                engine.projectionManager?.catchUp()

                val searchRes1 = engine.searchDocuments("replication")
                assertEquals(1, searchRes1.size)
                assertEquals("doc-crdt", searchRes1[0].docId)

                // Close Session 1
                engine.close()
                driver.close()

                // Session 2: Reopen from disk without deleting database
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)
                expansionStorage = SqliteTreeExpansionStorage(driver)

                // Verify folder expansion survived restart
                val expandedAfter = expansionStorage.loadExpandedNodes("root-research")
                assertTrue(expandedAfter.contains(folder.nodeId))

                // Verify search index survived restart
                val searchRes2 = engine.searchDocuments("replication")
                assertEquals(1, searchRes2.size)
                assertEquals("doc-crdt", searchRes2[0].docId)

                engine.close()
                driver.close()

                // Session 3: Disaster Recovery Simulation - Delete projection.db
                assertTrue(dbFile.delete())
                assertFalse(dbFile.exists())

                // Reopen with fresh empty SQLite DB - ProjectionManager catches up and reconstructs everything
                driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                engine = LavaEngine(store = store, peerId = "peer-alpha", userId = "user-alpha", projectionDriver = driver)

                // Catch-up / rebuild projections from authoritative FileSystemDurableStore
                engine.projectionManager?.catchUp()

                val searchRes3 = engine.searchDocuments("replication")
                assertEquals(1, searchRes3.size)
                assertEquals("doc-crdt", searchRes3[0].docId)

                val recoveredRoot = engine.openRoot("root-research")
                assertNotNull(recoveredRoot)
                val treeNodes = recoveredRoot.listChildren(folder.nodeId)
                assertEquals(1, treeNodes.size)
                assertEquals("CRDT Deep Dive", treeNodes[0].name)

                engine.close()
                driver.close()
                store.close()
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
