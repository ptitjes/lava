package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
private enum class ThemeMode {
    System,
    Light,
    Dark,
}

@Serializable
private enum class ThemeModeV2 {
    System,
    Light,
    Dark,
    HighContrast,
}

@Serializable
private data class AppearanceSettings(
    val theme: ThemeMode = ThemeMode.System,
    val fontSize: Int = 14,
    @LocalOnly val localToken: String = "",
)

@Serializable
private data class AppearanceSettingsV2(
    val theme: ThemeModeV2 = ThemeModeV2.System,
    val fontSize: Int = 14,
    val accentColor: String = "blue",
)

@Serializable
private data class LegacySettings(
    @FallbackKeys("older_name", "oldest_name") val newName: String = "default",
)

@Serializable
private data class ReshapedSettings(
    val fullName: String = "",
)

@Serializable
private data class McpServerConfig(
    val command: String = "",
    val enabled: Boolean = true,
)

val SettingsStoreTest by testSuite {
    testSuite("Scopes and @LocalOnly") {
        test("separates User, Device, and LocalOnly scopes and routes @LocalOnly fields locally.") {
            val store = InMemoryDurableStore()
            val settingsStore = LavaSettingsStore(store, LavaIdentityStore(InMemoryDurableStore()))

            val userSlice = settingsStore.slice("appearance", AppearanceSettings.serializer(), SettingsScope.User)
            val dev1 = "dev-1"
            val devSlice = settingsStore.slice("appearance", AppearanceSettings.serializer(), SettingsScope.Device(dev1))
            val localSlice = settingsStore.slice("window", AppearanceSettings.serializer(), SettingsScope.LocalOnly)

            userSlice.update { it.copy(theme = ThemeMode.Dark, localToken = "secret-123") }
            devSlice.update { it.copy(fontSize = 18) }
            localSlice.update { it.copy(fontSize = 22) }

            assertEquals(ThemeMode.Dark, userSlice.state.value.theme)
            assertEquals("secret-123", userSlice.state.value.localToken)
            assertEquals(18, devSlice.state.value.fontSize)
            assertEquals(22, localSlice.state.value.fontSize)

            // Replicated state must not contain @LocalOnly field or LocalOnly scope
            val remoteStore = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            remoteStore.applyRemoteState(settingsStore.encodeState())

            val remoteUser = remoteStore.slice("appearance", AppearanceSettings.serializer(), SettingsScope.User)
            val remoteDev = remoteStore.slice("appearance", AppearanceSettings.serializer(), SettingsScope.Device(dev1))
            val remoteLocal = remoteStore.slice("window", AppearanceSettings.serializer(), SettingsScope.LocalOnly)

            assertEquals(ThemeMode.Dark, remoteUser.state.value.theme)
            assertEquals("", remoteUser.state.value.localToken)
            assertEquals(18, remoteDev.state.value.fontSize)
            assertEquals(14, remoteLocal.state.value.fontSize)

            settingsStore.close()
            remoteStore.close()
        }
    }

    testSuite("EntityCollectionSlice") {
        test("supports put, update, remove, and delete-wins on concurrent delete vs edit.") {
            val storeA = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val storeB = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val colA = storeA.entityCollection("mcp", McpServerConfig.serializer())
            val colB = storeB.entityCollection("mcp", McpServerConfig.serializer())

            colA.put("srv1", McpServerConfig(command = "npx mcp", enabled = true))
            storeB.applyRemoteState(storeA.encodeState())
            assertEquals(McpServerConfig("npx mcp", true), colB.items.value["srv1"])

            // Concurrent: A removes srv1, B updates srv1.enabled = false
            colA.remove("srv1")
            colB.update("srv1") { it.copy(enabled = false) }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            assertFalse(colA.items.value.containsKey("srv1"))
            assertFalse(colB.items.value.containsKey("srv1"))

            storeA.close()
            storeB.close()
        }

        test("concurrent edits to different fields of the same entity merge without clobbering.") {
            val storeA = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val storeB = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val colA = storeA.entityCollection("mcp", McpServerConfig.serializer())
            val colB = storeB.entityCollection("mcp", McpServerConfig.serializer())

            colA.put("srv1", McpServerConfig(command = "npx mcp", enabled = true))
            storeB.applyRemoteState(storeA.encodeState())

            // Concurrent: A updates command, B updates enabled
            colA.update("srv1") { it.copy(command = "uvx mcp") }
            colB.update("srv1") { it.copy(enabled = false) }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            assertEquals(McpServerConfig(command = "uvx mcp", enabled = false), colA.items.value["srv1"])
            assertEquals(McpServerConfig(command = "uvx mcp", enabled = false), colB.items.value["srv1"])

            storeA.close()
            storeB.close()
        }

        test("put diffs against existing item state and only emits deltas for changed fields.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val col = store.entityCollection("mcp", McpServerConfig.serializer())

            col.put("srv1", McpServerConfig(command = "npx mcp", enabled = true))

            val emitted = mutableListOf<Any>()
            val job =
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
                    store.patches.collect { emitted.add(it) }
                }

            // Putting identical item emits 0 patches
            col.put("srv1", McpServerConfig(command = "npx mcp", enabled = true))
            assertEquals(0, emitted.size)

            // Putting with only one changed field emits 1 patch (not 2 + activeIds)
            col.put("srv1", McpServerConfig(command = "npx mcp", enabled = false))
            assertEquals(1, emitted.size)

            job.cancel()
            store.close()
        }

        test("orders items deterministically by id.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val col = store.entityCollection("mcp", McpServerConfig.serializer())

            col.put("z-srv", McpServerConfig(command = "z", enabled = true))
            col.put("a-srv", McpServerConfig(command = "a", enabled = true))
            col.put("m-srv", McpServerConfig(command = "m", enabled = true))

            assertEquals(listOf("a-srv", "m-srv", "z-srv"), col.items.value.keys.toList())
            store.close()
        }
    }

    testSuite("Schema evolution") {
        test("preserves unknown vN+1 keys on vN across edits, restarts, and re-syncs, and falls back on unknown enum.") {
            val v2Store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val v2Slice = v2Store.slice("appearance", AppearanceSettingsV2.serializer())
            v2Slice.update {
                it.copy(theme = ThemeModeV2.HighContrast, fontSize = 16, accentColor = "purple")
            }

            val v1Durable = InMemoryDurableStore()
            val v1Store = LavaSettingsStore(v1Durable, LavaIdentityStore(InMemoryDurableStore()))
            v1Store.applyRemoteState(v2Store.encodeState())
            val v1Slice = v1Store.slice("appearance", AppearanceSettings.serializer())
            // Unknown enum ThemeModeV2.HighContrast falls back to Kotlin default ThemeMode.System
            assertEquals(ThemeMode.System, v1Slice.state.value.theme)
            assertEquals(16, v1Slice.state.value.fontSize)

            // v1 updates fontSize; accentColor and HighContrast must be preserved across restart & re-sync
            v1Slice.update { it.copy(fontSize = 20) }
            v1Store.close()

            val v1Restarted = LavaSettingsStore(v1Durable, LavaIdentityStore(InMemoryDurableStore()))
            val v1RestartedSlice = v1Restarted.slice("appearance", AppearanceSettings.serializer())
            v1RestartedSlice.state.first { it.fontSize == 20 }

            v2Store.applyRemoteState(v1Restarted.encodeState())
            assertEquals(20, v2Slice.state.value.fontSize)
            assertEquals("purple", v2Slice.state.value.accentColor)
            assertEquals(ThemeModeV2.HighContrast, v2Slice.state.value.theme)

            v1Restarted.close()
            v2Store.close()
        }

        test("resolves @FallbackKeys in order on read without mutating SettingsTree.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val oldestKey =
                store.key(
                    path = listOf("legacy", "oldest_name"),
                    defaultValue = "",
                    toSettingValue = { SettingValue.Str(it) },
                    fromSettingValue = { (it as? SettingValue.Str)?.value },
                )
            oldestKey.set("from-oldest")

            val emittedPatches = mutableListOf<Any>()
            val job = launch { store.patches.collect { emittedPatches.add(it) } }

            val slice = store.slice("legacy", LegacySettings.serializer())
            assertEquals("from-oldest", slice.state.value.newName)
            assertTrue(emittedPatches.isEmpty())

            // Higher-priority fallback key wins over lower-priority one
            val olderKey =
                store.key(
                    path = listOf("legacy", "older_name"),
                    defaultValue = "",
                    toSettingValue = { SettingValue.Str(it) },
                    fromSettingValue = { (it as? SettingValue.Str)?.value },
                )
            olderKey.set("from-older")
            assertEquals("from-older", slice.state.value.newName)

            job.cancel()
            store.close()
        }

        test("migrate hook on SettingsSlice and EntityCollectionSlice transforms legacy keys in memory with zero eager CRDT writes.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val firstKey =
                store.key(
                    path = listOf("profile", "first"),
                    defaultValue = "",
                    toSettingValue = { SettingValue.Str(it) },
                    fromSettingValue = { (it as? SettingValue.Str)?.value },
                )
            val lastKey =
                store.key(
                    path = listOf("profile", "last"),
                    defaultValue = "",
                    toSettingValue = { SettingValue.Str(it) },
                    fromSettingValue = { (it as? SettingValue.Str)?.value },
                )
            firstKey.set("Ada")
            lastKey.set("Lovelace")

            val col = store.entityCollection("mcp", McpServerConfig.serializer())
            col.put("srv1", McpServerConfig(command = "legacy-cmd", enabled = true))

            val emittedPatches = mutableListOf<Any>()
            val job = launch { store.patches.collect { emittedPatches.add(it) } }

            val migratedSlice =
                store.slice(
                    name = "profile",
                    serializer = ReshapedSettings.serializer(),
                    migrate = { reader ->
                        val first = (reader.getLeaf(listOf("user", "profile", "first"), false) as? SettingValue.Str)?.value ?: ""
                        val last = (reader.getLeaf(listOf("user", "profile", "last"), false) as? SettingValue.Str)?.value ?: ""
                        ReshapedSettings(fullName = "$first $last".trim())
                    },
                )
            val migratedCol =
                store.entityCollection(
                    name = "mcp",
                    serializer = McpServerConfig.serializer(),
                    migrate = { id, reader ->
                        val cmd =
                            (reader.getLeaf(listOf("user", "mcp", "items", id, "command"), false) as? SettingValue.Str)
                                ?.value ?: ""
                        McpServerConfig(command = "migrated:$cmd", enabled = true)
                    },
                )

            assertEquals("Ada Lovelace", migratedSlice.state.value.fullName)
            assertEquals("migrated:legacy-cmd", migratedCol.items.value["srv1"]?.command)
            assertTrue(emittedPatches.isEmpty())

            job.cancel()
            store.close()
        }
    }

    testSuite("Persistence and device revocation") {
        test("restores settings across restarts and prunes revoked device subtree.") {
            val durable = InMemoryDurableStore()
            val store1 = LavaSettingsStore(durable, LavaIdentityStore(InMemoryDurableStore()))
            val devId = "revoked-dev"
            val devSlice1 = store1.slice("appearance", AppearanceSettings.serializer(), SettingsScope.Device(devId))
            devSlice1.update { it.copy(fontSize = 24) }
            store1.close()

            val store2 = LavaSettingsStore(durable, LavaIdentityStore(InMemoryDurableStore()))
            val devSlice2 = store2.slice("appearance", AppearanceSettings.serializer(), SettingsScope.Device(devId))
            devSlice2.state.first { it.fontSize == 24 }
            assertEquals(24, devSlice2.state.value.fontSize)

            store2.pruneDevice(devId)
            assertEquals(14, devSlice2.state.value.fontSize)
            assertTrue(store2.encodeState().isNotEmpty())
            store2.close()
        }
    }

    testSuite("SettingKey and sibling-field convergence") {
        test("SettingKey reads/writes scalar leaf and updates observing SettingsSlice.") {
            val store = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val slice = store.slice("appearance", AppearanceSettings.serializer(), SettingsScope.User)
            val fontSizeKey =
                store.key(
                    path = listOf("appearance", "fontSize"),
                    defaultValue = 14,
                    toSettingValue = { SettingValue.IntVal(it) },
                    fromSettingValue = { (it as? SettingValue.IntVal)?.value },
                    scope = SettingsScope.User,
                )

            assertEquals(14, fontSizeKey.state.value)
            fontSizeKey.set(22)
            assertEquals(22, fontSizeKey.state.value)
            assertEquals(22, slice.state.value.fontSize)
            store.close()
        }

        test("concurrent sibling-field edits on separate replicas merge without clobbering.") {
            val storeA = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))
            val storeB = LavaSettingsStore(InMemoryDurableStore(), LavaIdentityStore(InMemoryDurableStore()))

            val sliceA = storeA.slice("appearance", AppearanceSettings.serializer(), SettingsScope.User)
            val sliceB = storeB.slice("appearance", AppearanceSettings.serializer(), SettingsScope.User)

            sliceA.update { it.copy(theme = ThemeMode.Dark) }
            sliceB.update { it.copy(fontSize = 20) }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            assertEquals(ThemeMode.Dark, sliceA.state.value.theme)
            assertEquals(20, sliceA.state.value.fontSize)
            assertEquals(ThemeMode.Dark, sliceB.state.value.theme)
            assertEquals(20, sliceB.state.value.fontSize)

            storeA.close()
            storeB.close()
        }
    }
}
