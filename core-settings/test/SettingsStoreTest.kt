package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import us.tractat.kuilt.crdt.Patch
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.store.InMemoryDurableStore

@Serializable private enum class TestThemeMode { System, Dark, Light }

@Serializable private enum class TestThemeModeV2 { System, Dark, Light, HighContrast }

@Serializable
private data class TestAppearanceSettings(
    val theme: TestThemeMode = TestThemeMode.System,
    val fontSize: Int = 14,
    @LocalOnly val localToken: String = "",
)

@Serializable
private data class TestAppearanceSettingsV2(
    val theme: TestThemeModeV2 = TestThemeModeV2.System,
    val fontSize: Int = 14,
    val accentColor: String = "blue",
    @LocalOnly val localToken: String = "",
)

@Serializable
private data class TestAppearanceWithFallback(
    @FallbackKeys("colorTheme", "legacyTheme") val theme: TestThemeMode = TestThemeMode.System,
    val fontSize: Int = 14,
)

@Serializable
private data class TestEditorSettings(
    val tabSize: Int = 4,
    val wordWrap: Boolean = true,
)

@Serializable
private data class TestWorkspaceSettings(
    val appearance: TestAppearanceSettings = TestAppearanceSettings(),
    val editor: TestEditorSettings = TestEditorSettings(),
)

private val AppearanceUserKey =
    SettingsKey(
        name = "appearance",
        serializer = TestAppearanceSettings.serializer(),
        defaultValue = TestAppearanceSettings(),
        scopePolicy = SettingsScopePolicy.User,
    )

private val AppearanceDeviceKey =
    SettingsKey(
        name = "appearance",
        serializer = TestAppearanceSettings.serializer(),
        defaultValue = TestAppearanceSettings(),
        scopePolicy = SettingsScopePolicy.Device,
    )

private val AppearanceLocalKey =
    SettingsKey(
        name = "window",
        serializer = TestAppearanceSettings.serializer(),
        defaultValue = TestAppearanceSettings(),
        scopePolicy = SettingsScopePolicy.LocalOnly,
    )

private val AppearanceV2UserKey =
    SettingsKey(
        name = "appearance",
        serializer = TestAppearanceSettingsV2.serializer(),
        defaultValue = TestAppearanceSettingsV2(),
        scopePolicy = SettingsScopePolicy.User,
    )

private val WorkspaceUserKey =
    SettingsKey(
        name = "workspace",
        serializer = TestWorkspaceSettings.serializer(),
        defaultValue = TestWorkspaceSettings(),
        scopePolicy = SettingsScopePolicy.User,
    )

val SettingsStoreTest by testSuite {
    testSuite("Scopes and @LocalOnly") {
        test("separates User, Device, and LocalOnly scopes and routes @LocalOnly fields locally.") {
            val store = InMemoryDurableStore()
            val settingsStore = LavaSettingsStore(store, LavaIdentityStore(InMemoryDurableStore()))

            val userSlice = settingsStore.slice(AppearanceUserKey)
            val dev1 = "dev-1"
            val devSlice = settingsStore.slice(AppearanceDeviceKey, SettingsScope.Device(dev1))
            val localSlice = settingsStore.slice(AppearanceLocalKey)

            userSlice.update { it.copy(theme = TestThemeMode.Dark, localToken = "secret-123") }
            devSlice.update { it.copy(fontSize = 18) }
            localSlice.update { it.copy(theme = TestThemeMode.Light, fontSize = 22) }

            assertEquals(TestThemeMode.Dark, userSlice.state.value.theme)
            assertEquals("secret-123", userSlice.state.value.localToken)
            assertEquals(18, devSlice.state.value.fontSize)
            assertEquals(TestThemeMode.Light, localSlice.state.value.theme)

            // Replicate state to a remote store: @LocalOnly field and LocalOnly scope must NOT replicate
            val remoteStore = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            remoteStore.applyRemoteState(settingsStore.encodeState())

            val remoteUser = remoteStore.slice(AppearanceUserKey)
            val remoteDev = remoteStore.slice(AppearanceDeviceKey, SettingsScope.Device(dev1))
            val remoteLocal = remoteStore.slice(AppearanceLocalKey)

            assertEquals(TestThemeMode.Dark, remoteUser.state.first { it.theme == TestThemeMode.Dark }.theme)
            assertEquals("", remoteUser.state.value.localToken)
            assertEquals(18, remoteDev.state.first { it.fontSize == 18 }.fontSize)
            assertEquals(TestThemeMode.System, remoteLocal.state.value.theme)
            assertEquals(14, remoteLocal.state.value.fontSize)

            settingsStore.close()
            remoteStore.close()
        }

        test("LocalSettingsTree isolates path segments containing '/' and restores across restarts.") {
            val durable = InMemoryDurableStore()
            val storeA = LavaSettingsStore(durable, LavaIdentityStore(InMemoryDurableStore()))

            val keyWithSlash =
                SettingsKey(
                    name = "a/b",
                    serializer = TestEditorSettings.serializer(),
                    defaultValue = TestEditorSettings(),
                    scopePolicy = SettingsScopePolicy.LocalOnly,
                )
            val sliceA = storeA.slice(keyWithSlash)
            sliceA.set(TestEditorSettings(tabSize = 2, wordWrap = false))
            storeA.close()

            val storeB = LavaSettingsStore(durable, LavaIdentityStore(InMemoryDurableStore()))
            val sliceB = storeB.slice(keyWithSlash)
            sliceB.state.first { it.tabSize == 2 }
            assertEquals(false, sliceB.state.value.wordWrap)
            storeB.close()
        }
    }

    testSuite("SettingsScopePolicy and CurrentDevice") {
        test("does not bootstrap or persist identity when reading slices on a fresh profile.") {
            val store = InMemoryDurableStore()
            val identity = LavaIdentityStore(store)
            val registry = LavaDeviceRegistryStore(store, identity)
            val settingsStore = LavaSettingsStore(store, identity, registry)

            val userSlice = settingsStore.slice(AppearanceUserKey)
            val deviceSlice = settingsStore.slice(AppearanceDeviceKey, SettingsScope.CurrentDevice)
            val localSlice = settingsStore.slice(AppearanceLocalKey)
            localSlice.update { it.copy(fontSize = 18) }

            withContext(Dispatchers.Default) { delay(100) }

            assertFalse(identity.hasPersistedIdentity())
            assertFalse(IdentityStore.hasPersistedIdentity(store))
            assertEquals(TestThemeMode.System, userSlice.state.value.theme)
            assertEquals(14, deviceSlice.state.value.fontSize)
            assertEquals(18, localSlice.state.value.fontSize)

            // Once onboarding persists an identity, CurrentDevice writes and reads resolve cleanly.
            val created = identity.getOrCreateIdentity()
            assertTrue(identity.hasPersistedIdentity())
            deviceSlice.update { it.copy(fontSize = 22) }
            val explicitDeviceSlice =
                settingsStore.slice(
                    AppearanceDeviceKey,
                    SettingsScope.Device(created.deviceDidKey!!),
                )
            assertEquals(22, explicitDeviceSlice.state.first { it.fontSize == 22 }.fontSize)

            settingsStore.close()
            registry.close()
            identity.close()
        }

        test("enforces scopePolicy and rejects mismatched scopes with IllegalArgumentException.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            assertFailsWith<IllegalArgumentException> {
                store.slice(AppearanceLocalKey, SettingsScope.User)
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(AppearanceLocalKey, SettingsScope.CurrentDevice)
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(AppearanceUserKey, SettingsScope.LocalOnly)
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(AppearanceUserKey, SettingsScope.Device("dev-1"))
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(AppearanceDeviceKey, SettingsScope.User)
            }

            store.close()
        }

        test("CurrentDevice resolves to canonical localDeviceId and is readable by peers.") {
            val durableA = InMemoryDurableStore()
            val identityA = LavaIdentityStore(InMemoryDurableStore())
            val localDeviceId = identityA.getOrCreateIdentity().deviceDidKey ?: identityA.getLocalDeviceKeyPair().didKey.value
            val storeA = LavaSettingsStore(durableA, identityA)

            val currentSlice = storeA.slice(AppearanceDeviceKey)
            currentSlice.update { it.copy(fontSize = 20) }

            val storeB = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            storeB.applyRemoteState(storeA.encodeState())

            val remotePeerSlice = storeB.slice(AppearanceDeviceKey, SettingsScope.Device(localDeviceId))
            assertEquals(20, remotePeerSlice.state.first { it.fontSize == 20 }.fontSize)

            storeA.close()
            storeB.close()
        }
    }

    testSuite("Slice caching and collision detection") {
        test("returns identical cached handle for same key and scope, and fails on colliding descriptor.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val s1 = store.slice(AppearanceUserKey)
            val s2 = store.slice(AppearanceUserKey)
            assertSame(s1, s2)

            val collidingKey =
                SettingsKey(
                    name = "appearance",
                    serializer = TestEditorSettings.serializer(),
                    defaultValue = TestEditorSettings(),
                    scopePolicy = SettingsScopePolicy.User,
                )
            assertFailsWith<IllegalArgumentException> {
                store.slice(collidingKey)
            }

            store.close()
        }
    }

    testSuite("set and lens") {
        test("set and composable lens propagate updates and emit patches only for modified fields.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val patches = mutableListOf<Patch<SettingsTree>>()
            val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                store.patches.collect { patches.add(it) }
            }

            val workspace = store.slice(WorkspaceUserKey)
            val editorLens = workspace.lens(
                get = { it.editor },
                set = { ws, ed -> ws.copy(editor = ed) },
            )
            val tabSizeLens = editorLens.lens(
                get = { it.tabSize },
                set = { ed, ts -> ed.copy(tabSize = ts) },
            )

            assertEquals(4, tabSizeLens.state.value)
            tabSizeLens.set(2)
            assertEquals(2, tabSizeLens.state.value)
            assertEquals(2, workspace.state.value.editor.tabSize)
            assertEquals(true, workspace.state.value.editor.wordWrap)

            // Only tabSize should have been patched
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                while (patches.isEmpty()) {
                    kotlinx.coroutines.delay(10)
                }
            }
            assertEquals(1, patches.size)

            job.cancel()
            store.close()
        }
    }

    testSuite("Schema evolution") {
        test("preserves unknown vN+1 keys on vN across edits, restarts, and re-syncs, and falls back on unknown enum.") {
            val v2Store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val v2Slice = v2Store.slice(AppearanceV2UserKey)
            v2Slice.update {
                it.copy(theme = TestThemeModeV2.HighContrast, fontSize = 16, accentColor = "purple")
            }

            val v1Durable = InMemoryDurableStore()
            val v1Store = LavaSettingsStore(v1Durable, LavaIdentityStore(InMemoryDurableStore()))
            v1Store.applyRemoteState(v2Store.encodeState())
            val v1Slice = v1Store.slice(AppearanceUserKey)
            assertEquals(16, v1Slice.state.first { it.fontSize == 16 }.fontSize)
            assertEquals(TestThemeMode.System, v1Slice.state.value.theme)

            v1Slice.update { it.copy(fontSize = 20) }
            v1Store.close()

            val v1Restarted = LavaSettingsStore(v1Durable, LavaIdentityStore(InMemoryDurableStore()))
            val v1RestartedSlice = v1Restarted.slice(AppearanceUserKey)
            v1RestartedSlice.state.first { it.fontSize == 20 }

            v2Store.applyRemoteState(v1Restarted.encodeState())
            assertEquals(20, v2Slice.state.first { it.fontSize == 20 }.fontSize)
            assertEquals("purple", v2Slice.state.value.accentColor)
            assertEquals(TestThemeModeV2.HighContrast, v2Slice.state.value.theme)

            v2Store.close()
            v1Restarted.close()
        }

        test("resolves @FallbackKeys in order on read without mutating SettingsTree.") {
            val durable = InMemoryDurableStore()
            val identity = LavaIdentityStore(InMemoryDurableStore())
            val store = LavaSettingsStore(durable, identity)

            var tree = SettingsTree()
            val rep = ReplicaId("peer-legacy")
            tree = tree.piece(tree.setLeaf(rep, listOf("user", "appearance", "legacyTheme"), SettingValue.Str("Dark"), 10L).delta)
            tree = tree.piece(tree.setLeaf(rep, listOf("user", "appearance", "colorTheme"), SettingValue.Str("Light"), 11L).delta)
            store.applyRemoteState(DefaultKeyedQuiltCbor.encodeToByteArray(SettingsTree.serializer(), tree))

            val fallbackKey =
                SettingsKey(
                    name = "appearance",
                    serializer = TestAppearanceWithFallback.serializer(),
                    defaultValue = TestAppearanceWithFallback(),
                    scopePolicy = SettingsScopePolicy.User,
                )
            val slice = store.slice(fallbackKey)
            assertEquals(TestThemeMode.Light, slice.state.first { it.theme == TestThemeMode.Light }.theme)
            store.close()
        }

        test("migrate hook falls back to normal decoding when returning null and performs zero eager CRDT writes.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            var tree = SettingsTree()
            val rep = ReplicaId("peer-legacy")
            tree = tree.piece(tree.setLeaf(rep, listOf("user", "appearance", "legacyScale"), SettingValue.IntVal(2), 10L).delta)
            tree = tree.piece(tree.setLeaf(rep, listOf("user", "appearance", "fontSize"), SettingValue.IntVal(16), 10L).delta)
            store.applyRemoteState(DefaultKeyedQuiltCbor.encodeToByteArray(SettingsTree.serializer(), tree))

            val migrateKey =
                SettingsKey(
                    name = "appearance",
                    serializer = TestAppearanceSettings.serializer(),
                    defaultValue = TestAppearanceSettings(),
                    scopePolicy = SettingsScopePolicy.User,
                    migrate = { reader ->
                        val legacyScale = (reader.getLeaf(listOf("user", "appearance", "legacyScale")) as? SettingValue.IntVal)?.value
                        if (legacyScale != null && legacyScale > 2) {
                            TestAppearanceSettings(fontSize = legacyScale * 10)
                        } else {
                            null // fall through to normal decoding
                        }
                    },
                )
            val slice = store.slice(migrateKey)
            assertEquals(16, slice.state.first { it.fontSize == 16 }.fontSize)

            // Zero eager CRDT writes on read: legacyScale is still in tree, no patches emitted
            val decoded = DefaultKeyedQuiltCbor.decodeFromByteArray(SettingsTree.serializer(), store.encodeState())
            assertNotNull(decoded.getLeaf(listOf("user", "appearance", "legacyScale")))

            store.close()
        }
    }

    testSuite("Persistence and device revocation") {
        test("restores settings across restarts and prunes revoked device subtree.") {
            val durable = InMemoryDurableStore()
            val legacyStore = InMemoryDurableStore()
            val identity = LavaIdentityStore(legacyStore)
            val registry = LavaDeviceRegistryStore(legacyStore, identity)
            val store = LavaSettingsStore(durable, identity, registry)

            val persona = assertNotNull(identity.getActivePersona())
            val secKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
            val secPersonaKey = secKeyStore.newPersonaKey()
            val secSealingBytes = secKeyStore.deviceKey().id.compressedPoint()
            identity.getPersonaStore().endorse(
                persona = persona.id,
                by = persona.key,
                key = secPersonaKey.id,
                sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(secSealingBytes),
                rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
            )
            identity.refreshPersonaGraph()

            val enrolled =
                registry.enrollDevice(
                    deviceName = "Tablet",
                    signingPubKeyHex = secPersonaKey.id.value,
                    encryptionPubKeyHex = secSealingBytes.joinToString("") { b ->
                        ((b.toInt() ushr 4) and 0xF).toString(16) + (b.toInt() and 0xF).toString(16)
                    },
                )
            val devId = enrolled.deviceId

            val devSlice = store.slice(AppearanceDeviceKey, SettingsScope.Device(devId))
            devSlice.update { it.copy(fontSize = 24) }
            store.close()

            val restarted = LavaSettingsStore(durable, identity, registry)
            val restartedDevSlice = restarted.slice(AppearanceDeviceKey, SettingsScope.Device(devId))
            restartedDevSlice.state.first { it.fontSize == 24 }

            registry.revokeDevice(devId)
            restartedDevSlice.state.first { it.fontSize == 14 }
            restarted.close()
        }
    }
}
