package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import us.tractat.kuilt.store.InMemoryDurableStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore

val HubSettingsTest by testSuite {
    test("default HubSettings is unconfigured") {
        val settings = HubSettings()
        assertNull(settings.hubUrl)
        assertNull(settings.pinnedCaCertificate)
        assertFalse(settings.isConfigured)
    }

    test("HubSettings isConfigured when hubUrl is present") {
        val configured = HubSettings(hubUrl = "wss://hub.example.com/ws", pinnedCaCertificate = "PEM_DATA")
        assertEquals("wss://hub.example.com/ws", configured.hubUrl)
        assertEquals("PEM_DATA", configured.pinnedCaCertificate)
        assertTrue(configured.isConfigured)

        val blankUrl = HubSettings(hubUrl = "   ")
        assertFalse(blankUrl.isConfigured)
    }

    test("persists HubSettings in SettingsStore") {
        val store = InMemoryDurableStore()
        val settingsStore = LavaSettingsStore(store, LavaIdentityStore(InMemoryDurableStore()))
        val slice = settingsStore.slice(HubSettings.Key)

        assertEquals(HubSettings(), slice.state.value)

        slice.update {
            it.copy(
                hubUrl = "wss://hub.test.local/ws",
                pinnedCaCertificate = "-----BEGIN CERTIFICATE-----\ntest\n-----END CERTIFICATE-----",
            )
        }

        val updated = slice.state.value
        assertEquals("wss://hub.test.local/ws", updated.hubUrl)
        assertEquals("-----BEGIN CERTIFICATE-----\ntest\n-----END CERTIFICATE-----", updated.pinnedCaCertificate)
        assertTrue(updated.isConfigured)
    }
}
