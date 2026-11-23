package io.github.ptitjes.lava.core.sync

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.document.LavaDocumentStore
import io.github.ptitjes.lava.core.settings.LavaSettingsStore
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.core.storage.InMemoryDurableStore
import io.github.ptitjes.lava.core.tree.LavaTreeStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.Serializable

@Serializable
private data class SyncedEditorPrefs(
    val tabSize: Int = 4,
    val wordWrap: Boolean = true,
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

        val sliceA = settingsA.slice("editor", SyncedEditorPrefs.serializer(), SettingsScope.User)
        val sliceB = settingsB.slice("editor", SyncedEditorPrefs.serializer(), SettingsScope.User)

        sliceA.update { it.copy(tabSize = 2, wordWrap = false) }
        providerA.refreshSummaries()

        val bindingA = assertNotNull(providerA.openBinding(UserSyncKey.Settings))
        val bindingB = assertNotNull(providerB.openBinding(UserSyncKey.Settings))

        val payload = bindingA.encodeFullState()
        val outcome = bindingB.decodeAndMerge(payload)
        assertTrue(outcome.changed)

        assertEquals(2, sliceB.state.value.tabSize)
        assertEquals(false, sliceB.state.value.wordWrap)

        settingsA.close()
        settingsB.close()
    }
}
