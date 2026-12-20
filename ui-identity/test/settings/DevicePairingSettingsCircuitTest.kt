package io.github.ptitjes.lava.ui.identity.settings

import com.slack.circuit.test.FakeNavigator
import de.infix.testBalloon.framework.core.testSuite
import dev.zacsweers.metro.createGraphFactory
import io.github.ptitjes.lava.core.foundation.storage.LavaDatabase
import io.github.ptitjes.lava.core.foundation.storage.PrefixedDurableStore
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.ui.contracts.DevicePairingScreen
import io.github.ptitjes.lava.ui.contracts.SettingsNodeId
import io.github.ptitjes.lava.ui.contracts.SettingsPanelId
import io.github.ptitjes.lava.ui.identity.IdentityTestGraph
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaCache
import us.tractat.kuilt.identity.PersonaStore
import us.tractat.kuilt.store.InMemoryDurableStore
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val DevicePairingSettingsCircuitTest by testSuite {
    testSuite("Circuit DI resolution for Device Pairing as SettingsPanel") {
        test("AppGraph.circuit resolves DevicePairingPresenter and DevicePairingUi") {
            val store = InMemoryDurableStore()
            val deviceKeyStore = InMemoryDeviceKeyStore()
            val personaStore = PersonaStore.open(PrefixedDurableStore(store), deviceKeyStore)
            val personaCache = PersonaCache.inMemory(bound = 1024, keys = deviceKeyStore)
            val coreGraph =
                createGraphFactory<CoreGraph.Factory>()
                    .create(
                        store = store,
                        database = LavaDatabase.open(LavaDatabase.IN_MEMORY_PATH),
                        peerId = "peer-pairing-settings-test",
                        loom = InMemoryMeshLoom(selfPeerId = PeerId("peer-pairing-settings-test")),
                        deviceKeyStore = deviceKeyStore,
                        personaStore = personaStore,
                        personaCache = personaCache,
                        dispatcher = Dispatchers.Default,
                    )
            val appGraph =
                createGraphFactory<IdentityTestGraph.Factory>()
                    .create(
                        coreGraph = coreGraph,
                    )
            coreGraph.start()
            try {
                val circuit = appGraph.circuit
                assertNotNull(circuit)

                val screen = DevicePairingScreen()
                val presenter = circuit.presenter(screen, FakeNavigator(screen))
                assertNotNull(presenter, "DevicePairingPresenter should be registered in Circuit")

                val ui = circuit.ui(screen)
                assertNotNull(ui, "DevicePairingUi should be registered in Circuit")

                val backupScreen = PersonaBackupSettingsScreen
                val backupPresenter = circuit.presenter(backupScreen, FakeNavigator(backupScreen))
                assertNotNull(
                    backupPresenter,
                    "PersonaBackupSettingsPresenter should be registered in Circuit",
                )

                val backupUi = circuit.ui(backupScreen)
                assertNotNull(backupUi, "PersonaBackupSettingsUi should be registered in Circuit")
            } finally {
                coreGraph.close()
            }
        }

        test("SettingsGraphModule multi-binding contains Device Pairing and Persona Backup SettingsNodes and SettingsPanels") {
            val node = DevicePairingSettingsModule.provideDevicePairingSettingsNode()
            assertEquals(SettingsNodeId("devices"), node.id)
            assertEquals("Devices", node.titleKey)

            val panel = DevicePairingSettingsModule.provideDevicePairingSettingsPanel()
            assertEquals(SettingsPanelId("devices.pairing"), panel.id)
            assertEquals(SettingsNodeId("devices"), panel.nodeId)
            val pairingScreen = panel.screen as DevicePairingScreen
            assertEquals(DevicePairingScreen.Mode.DEVICE_MANAGEMENT, pairingScreen.initialMode)

            val backupPanel = DevicePairingSettingsModule.providePersonaBackupSettingsPanel()
            assertEquals(SettingsPanelId("devices.backup"), backupPanel.id)
            assertEquals(SettingsNodeId("devices"), backupPanel.nodeId)
            assertEquals(PersonaBackupSettingsScreen, backupPanel.screen)
        }
    }
}
