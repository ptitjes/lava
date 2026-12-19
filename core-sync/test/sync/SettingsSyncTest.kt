package io.github.ptitjes.lava.core.sync
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.identity.LavaDeviceRegistryStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.settings.LocalOnly
import io.github.ptitjes.lava.core.settings.SettingsKey
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.settings.SettingsScopePolicy
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import us.tractat.kuilt.store.InMemoryDurableStore

@Serializable
private data class SyncedEditorPrefs(
    val tabSize: Int = 4,
    val wordWrap: Boolean = true,
    @LocalOnly val localSecret: String = "",
)

private val SyncedEditorUserKey =
    SettingsKey(
        name = "editor",
        serializer = SyncedEditorPrefs.serializer(),
        defaultValue = SyncedEditorPrefs(),
        scopePolicy = SettingsScopePolicy.User,
    )

private val SyncedEditorDeviceKey =
    SettingsKey(
        name = "editor",
        serializer = SyncedEditorPrefs.serializer(),
        defaultValue = SyncedEditorPrefs(),
        scopePolicy = SettingsScopePolicy.Device,
    )

private val SyncedEditorLocalKey =
    SettingsKey(
        name = "editor",
        serializer = SyncedEditorPrefs.serializer(),
        defaultValue = SyncedEditorPrefs(),
        scopePolicy = SettingsScopePolicy.LocalOnly,
    )

val SettingsSyncTest by testSuite {
    test("syncs UserSyncKey.Settings between two UserSyncEntityProviders.") {
        val durableA = InMemoryDurableStore()
        val settingsA = LavaSettingsStore(durableA, LavaIdentityStore(durableA))
        val providerA =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                settingsStore = settingsA,
            )

        val durableB = InMemoryDurableStore()
        val settingsB = LavaSettingsStore(durableB, LavaIdentityStore(durableB))
        val providerB =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                settingsStore = settingsB,
            )

        val sliceA = settingsA.slice(SyncedEditorUserKey)
        val sliceB = settingsB.slice(SyncedEditorUserKey)

        sliceA.update { it.copy(tabSize = 2, wordWrap = false) }
        providerA.refreshSummaries()

        val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Settings))
        val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Settings))

        val payload = bindingA.encodeFullState()
        val outcome = bindingB.decodeAndMerge(payload)
        assertTrue(outcome.changed)

        assertEquals(2, sliceB.state.first { it.tabSize == 2 }.tabSize)
        assertEquals(false, sliceB.state.value.wordWrap)

        settingsA.close()
        settingsB.close()
    }

    test("isolates Device Settings by DeviceId, keeps them readable across peers, and excludes LocalOnly.") {
        val durableA = InMemoryDurableStore()
        val settingsA = LavaSettingsStore(durableA, LavaIdentityStore(durableA))
        val providerA =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                settingsStore = settingsA,
            )

        val durableB = InMemoryDurableStore()
        val settingsB = LavaSettingsStore(durableB, LavaIdentityStore(durableB))
        val providerB =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                settingsStore = settingsB,
            )

        val devASliceOnA = settingsA.slice(SyncedEditorDeviceKey, SettingsScope.Device("dev-a"))
        val localOnA = settingsA.slice(SyncedEditorLocalKey)
        devASliceOnA.update { it.copy(tabSize = 8, localSecret = "token-a") }
        localOnA.update { it.copy(tabSize = 12, wordWrap = false) }

        val devBSliceOnB = settingsB.slice(SyncedEditorDeviceKey, SettingsScope.Device("dev-b"))
        devBSliceOnB.update { it.copy(tabSize = 2) }

        providerA.refreshSummaries()
        val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Settings))
        val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Settings))

        val outcome = bindingB.decodeAndMerge(bindingA.encodeFullState())
        assertTrue(outcome.changed)

        // Device B's own Device Settings are not overwritten
        assertEquals(2, devBSliceOnB.state.value.tabSize)

        // Device A's Device Settings are readable on Device B
        val devASliceOnB = settingsB.slice(SyncedEditorDeviceKey, SettingsScope.Device("dev-a"))
        assertEquals(8, devASliceOnB.state.first { it.tabSize == 8 }.tabSize)
        // @LocalOnly field and LocalOnly scope never traverse UserSyncKey.Settings
        assertEquals("", devASliceOnB.state.value.localSecret)
        val localOnB = settingsB.slice(SyncedEditorLocalKey)
        assertEquals(4, localOnB.state.value.tabSize)
        assertEquals(true, localOnB.state.value.wordWrap)

        settingsA.close()
        settingsB.close()
    }

    test("revoking a device in DeviceRegistryStore prunes its Device Settings and replicates removal to peers.") {
        val durableA = InMemoryDurableStore()
        val identityA = LavaIdentityStore(durableA)
        val registryA = LavaDeviceRegistryStore(durableA, identityA)
        val settingsA = LavaSettingsStore(durableA, identityA, registryA)
        val providerA =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                deviceRegistryStore = registryA,
                settingsStore = settingsA,
            )

        val durableB = InMemoryDurableStore()
        val identityB = LavaIdentityStore(durableB)
        val registryB = LavaDeviceRegistryStore(durableB, identityB)
        val settingsB = LavaSettingsStore(durableB, identityB, registryB)
        val providerB =
            UserSyncEntityProvider(
                documentStore = LavaDocumentStore(InMemoryDurableStore()),
                treeStore = LavaTreeStore(InMemoryDurableStore()),
                deviceRegistryStore = registryB,
                settingsStore = settingsB,
            )

        val personaA = assertNotNull(identityA.getActivePersona())
        val secondaryKeyStore = us.tractat.kuilt.identity.InMemoryDeviceKeyStore()
        val secondaryPersonaKey = secondaryKeyStore.newPersonaKey()
        val secondarySealingBytes = secondaryKeyStore.deviceKey().id.compressedPoint()
        identityA.getPersonaStore().endorse(
            persona = personaA.id,
            by = personaA.key,
            key = secondaryPersonaKey.id,
            sealingKey = us.tractat.kuilt.identity.PersonaSealingKey(secondarySealingBytes),
            rank = us.tractat.kuilt.identity.DeviceRank.Trusted,
        )
        identityA.refreshPersonaGraph()

        val enrolled =
            registryA.enrollDevice(
                deviceName = "Old Phone",
                signingPubKeyHex = secondaryPersonaKey.id.value,
                encryptionPubKeyHex = secondarySealingBytes.toHexString(),
            )
        val revokedId = enrolled.deviceId

        val revokedSliceA = settingsA.slice(SyncedEditorDeviceKey, SettingsScope.Device(revokedId))
        revokedSliceA.update { it.copy(tabSize = 6) }

        providerA.refreshSummaries()
        val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Settings))
        val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Settings))
        bindingB.decodeAndMerge(bindingA.encodeFullState())

        val revokedSliceB = settingsB.slice(SyncedEditorDeviceKey, SettingsScope.Device(revokedId))
        assertEquals(6, revokedSliceB.state.first { it.tabSize == 6 }.tabSize)

        // Revoke device on A; LavaSettingsStore observes DeviceRegistryStore and prunes its settings
        registryA.revokeDevice(revokedId)
        revokedSliceA.state.first { it.tabSize == 4 }

        // Replicate the pruned state to B
        providerA.refreshSummaries()
        val outcome = bindingB.decodeAndMerge(bindingA.encodeFullState())
        assertTrue(outcome.changed)
        assertEquals(4, revokedSliceB.state.first { it.tabSize == 4 }.tabSize)

        settingsA.close()
        settingsB.close()
    }
}
