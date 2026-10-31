package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.LavaIdentityRepository
import io.github.ptitjes.lava.core.storage.FileSystemDurableStore
import io.github.ptitjes.lava.core.storage.ProfileDirectoryResolver
import io.github.ptitjes.lava.core.storage.StoreKey
import kotlinx.coroutines.flow.first
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private fun deleteRecursively(path: Path, fs: FileSystem = SystemFileSystem) {
    if (!fs.exists(path)) return
    val metadata = fs.metadataOrNull(path)
    if (metadata?.isDirectory == true) {
        for (child in fs.list(path)) {
            deleteRecursively(child, fs)
        }
    }
    fs.delete(path, mustExist = false)
}

private fun createTestTempDirectory(prefix: String): Path {
    val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
    val suffix = (1..12).map { chars.random() }.joinToString("")
    val dir = Path(SystemTemporaryDirectory, "${prefix}${suffix}")
    SystemFileSystem.createDirectories(dir)
    return dir
}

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
            val tempDir = createTestTempDirectory("lava_store_test_")
            try {
                val storePath = tempDir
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
                deleteRecursively(tempDir)
            }
        }
    }

    testSuite("Identity bootstrapping and profile isolation") {
        test("bootstraps and persists UserIdentity, DeviceKeyPair, DeviceCertificate, and peerId on first launch") {
            val tempDir = createTestTempDirectory("lava_identity_test_")
            try {
                val store = FileSystemDurableStore(tempDir, SystemFileSystem)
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

                repo1.enrolledDevices.first { it.isNotEmpty() }
                repo2.enrolledDevices.first { it.isNotEmpty() }

                repo2.close()
                store.close()
            } finally {
                deleteRecursively(tempDir)
            }
        }

        test("separate profile directories create completely isolated identities and peerIds") {
            val tempDir1 = createTestTempDirectory("lava_prof1_")
            val tempDir2 = createTestTempDirectory("lava_prof2_")
            try {
                val store1 = FileSystemDurableStore(tempDir1, SystemFileSystem)
                val store2 = FileSystemDurableStore(tempDir2, SystemFileSystem)

                val repo1 = LavaIdentityRepository(store1)
                val repo2 = LavaIdentityRepository(store2)

                val id1 = repo1.getOrCreateIdentity()
                val id2 = repo2.getOrCreateIdentity()

                assertNotEquals(id1.userId, id2.userId)
                assertNotEquals(id1.masterPublicKeyHex, id2.masterPublicKeyHex)
                assertNotEquals(repo1.getPeerId(), repo2.getPeerId())

                repo1.enrolledDevices.first { it.isNotEmpty() }
                repo2.enrolledDevices.first { it.isNotEmpty() }

                repo1.close()
                repo2.close()
                store1.close()
                store2.close()
            } finally {
                deleteRecursively(tempDir1)
                deleteRecursively(tempDir2)
            }
        }

        test("persists updated device name to disk and falls back to Lava Device when blank") {
            val tempDir = createTestTempDirectory("lava_devname_test_")
            try {
                val store = FileSystemDurableStore(tempDir, SystemFileSystem)
                val repo1 = LavaIdentityRepository(store)

                repo1.getOrCreateIdentity()
                val initialName = repo1.getCurrentDeviceName()
                assertEquals("Primary Workstation", initialName)

                // Update device name to custom value
                repo1.updateCurrentDeviceName("Alice Dev Station")
                assertEquals("Alice Dev Station", repo1.getCurrentDeviceName())
                assertEquals("Alice Dev Station", repo1.enrolledDevices.value.first { it.isCurrentDevice }.deviceName)

                // Update device name to blank string -> should fallback to "Lava Device"
                repo1.updateCurrentDeviceName("   ")
                assertEquals("Lava Device", repo1.getCurrentDeviceName())
                assertEquals("Lava Device", repo1.enrolledDevices.value.first { it.isCurrentDevice }.deviceName)

                // Update to another valid name and simulate restart
                repo1.updateCurrentDeviceName("Alice Linux Laptop")
                repo1.close()

                val repo2 = LavaIdentityRepository(store)
                repo2.getOrCreateIdentity()
                assertEquals("Alice Linux Laptop", repo2.getCurrentDeviceName())
                assertEquals("Alice Linux Laptop", repo2.enrolledDevices.value.first { it.isCurrentDevice }.deviceName)

                repo2.close()
                store.close()
            } finally {
                deleteRecursively(tempDir)
            }
        }
    }
}
