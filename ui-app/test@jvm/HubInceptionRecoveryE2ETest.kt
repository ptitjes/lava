package io.github.ptitjes.lava

import com.slack.circuit.runtime.presenter.Presenter
import com.slack.circuit.test.FakeNavigator
import com.slack.circuit.test.test
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.read
import io.github.ptitjes.lava.core.identity.HubInceptionLookupException
import io.github.ptitjes.lava.core.identity.HubPersonaRecord
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.RecoveryPhrase
import io.github.ptitjes.lava.core.settings.HubSettings
import io.github.ptitjes.lava.core.settings.SettingsScope
import io.github.ptitjes.lava.net.KtorHubInceptionLookup
import io.github.ptitjes.lava.ui.contracts.WorkbenchScreen
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import io.github.ptitjes.lava.ui.identity.onboarding.RestoreRecoveryPhraseScreen
import io.github.ptitjes.lava.ui.testing.composeUiTest
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import us.tractat.kuilt.identity.DeviceRank
import us.tractat.kuilt.identity.InMemoryDeviceKeyStore
import us.tractat.kuilt.identity.PersonaSealingKey
import us.tractat.kuilt.store.InMemoryDurableStore
import us.tractat.kuilt.websocket.tls.HostCertificateAuthority
import us.tractat.kuilt.websocket.tls.HostNames
import us.tractat.kuilt.websocket.tls.LeafLifetime
import us.tractat.kuilt.websocket.tls.PermittedNames
import us.tractat.kuilt.websocket.tls.hostTlsConnector

val HubInceptionRecoveryE2ETest by testSuite(testConfig = TestConfig.composeUiTest()) {

    @Suppress("UNCHECKED_CAST")
    test("End-to-end Hub-backed recovery over pinned TLS restores original PersonaId and rejects wrong phrase, untrusted Hub, unreachable Hub, and missing Persona") {
        // Mint an original Persona on device 1 and endorse an extra device so statements > 1
        val originalPhrase = RecoveryPhrase.generate()
        val wrongPhrase = RecoveryPhrase.generate()
        val (originCore, originApp) =
            JvmAppGraphs.createInMemory(
                peerId = "origin-peer",
                deviceKeyStore = InMemoryDeviceKeyStore(),
            )
        val (originPersona, originBundle) =
            originCore.identityStore.mintPersona(originalPhrase, "Original Desktop")
        val originPersonaStore = originCore.identityStore.getPersonaStore()
        val secondDeviceKey = originCore.deviceKeyStore.newPersonaKey()
        originPersonaStore.endorse(
            persona = originPersona.id,
            by = originPersona.key,
            key = secondDeviceKey.id,
            sealingKey = PersonaSealingKey(secondDeviceKey.id.compressedPoint()),
            rank = DeviceRank.Trusted,
        )
        val originStatementsHex =
            checkNotNull(originPersonaStore.graph(originPersona.id)).statements.map {
                it.wire.toHexString()
            }

        val serverCa =
            HostCertificateAuthority.mint(
                commonName = "Lava Test Hub CA",
                permittedNames = PermittedNames.LocalNetwork,
                lifetime = 7.days,
                clock = Clock.System,
            )
        val serverIdentity =
            serverCa.issue(
                names =
                    HostNames(
                        dnsNames = listOf("localhost"),
                        ipAddresses = listOf(InetAddress.getByName("127.0.0.1")),
                    ),
                lifetime = LeafLifetime(1),
                clock = Clock.System,
            )
        val matchingPem = serverCa.certificatePem()

        val untrustedCa =
            HostCertificateAuthority.mint(
                commonName = "Untrusted Test Hub CA",
                permittedNames = PermittedNames.LocalNetwork,
                lifetime = 7.days,
                clock = Clock.System,
            )
        val mismatchedPem = untrustedCa.certificatePem()

        var returnEmpty = false
        val receivedPaths = CopyOnWriteArrayList<String>()
        val server =
            embeddedServer(
                    factory = Netty,
                    configure = {
                        hostTlsConnector(identity = serverIdentity, host = "127.0.0.1", port = 0)
                    },
                    module = {
                        routing {
                            get("/kuilt-persona/inceptions") {
                                receivedPaths.add(call.request.local.uri)
                                val payload =
                                    if (returnEmpty) {
                                        "[]"
                                    } else {
                                        Json.encodeToString(
                                            listOf(
                                                HubPersonaRecord(
                                                    personaId = originBundle.personaId,
                                                    inceptionWireHex = originBundle.wireHex,
                                                    statementWiresHex = originStatementsHex,
                                                ),
                                            ),
                                        )
                                    }
                                call.respondText(
                                    text = payload,
                                    contentType = ContentType.Application.Json,
                                    status = HttpStatusCode.OK,
                                )
                            }
                        }
                    },
                )
                .start(wait = false)

        val port = server.engine.resolvedConnectors().first().port
        val hubWssUrl = "wss://127.0.0.1:$port/ws"

        try {
            // 1. Successful Hub-backed recovery with only 24-word phrase + Hub URL + pinned CA
            val store1 = InMemoryDurableStore()
            val (core1, app1) = JvmAppGraphs.createInMemory(peerId = "recovery-ok", store = store1)
            try {
                val nav1 = FakeNavigator(RestoreRecoveryPhraseScreen)
                val presenter1 =
                    checkNotNull(app1.circuit.presenter(RestoreRecoveryPhraseScreen, nav1))
                        as Presenter<RestoreRecoveryPhraseScreen.State>
                presenter1.test {
                    var state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(originalPhrase.phrase))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput(hubWssUrl))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput(matchingPem))
                    state = awaitItem()

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
                    do {
                        state = awaitItem()
                    } while (state.isValidatingPhrase || state.isLookingUpHub)

                    assertNull(state.hubLookupError)
                    assertEquals(RestoreRecoveryPhraseScreen.Step.NAMES, state.step)
                    assertEquals(originPersona.id.value, state.resolvedPersonaId)

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDisplayName("Alice"))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateDeviceName("Replacement Laptop"))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromNames)
                    state = awaitItem()
                    assertEquals(RestoreRecoveryPhraseScreen.Step.BIOMETRIC_PREFERENCE, state.step)

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.Complete)
                    var done = awaitItem()
                    while (done.isSubmitting) {
                        done = awaitItem()
                    }

                    val reset = nav1.awaitResetRoot()
                    assertEquals(WorkbenchScreen(showUsageTourPrompt = true), reset.newRoot)

                    val restoredPersona = core1.identityStore.getActivePersona()
                    assertNotNull(restoredPersona)
                    assertEquals(originPersona.id, restoredPersona.id)
                    val restoredGraph =
                        checkNotNull(core1.identityStore.getPersonaStore().graph(originPersona.id))
                    assertTrue(restoredGraph.isValid(secondDeviceKey.id))
                    assertTrue(restoredGraph.isValid(restoredPersona.key.id))

                    val savedHubSettings =
                        core1.settingsStore.slice(HubSettings.Key, SettingsScope.User).state.value
                    assertEquals(hubWssUrl, savedHubSettings.hubUrl)
                    assertEquals(matchingPem.trim(), savedHubSettings.pinnedCaCertificate)

                    // Ensure recovery phrase words were never sent over HTTP
                    assertTrue(receivedPaths.isNotEmpty())
                    for (uri in receivedPaths) {
                        for (word in originalPhrase.words) {
                            assertFalse(uri.contains(word), "Recovery phrase leaked in URI: $uri")
                        }
                    }

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                app1.close()
                core1.close()
            }

            // 2. Wrong-phrase rejection (fetched Inception's RecordedRecovery.P256 doesn't match)
            val store2 = InMemoryDurableStore()
            val (core2, app2) = JvmAppGraphs.createInMemory(peerId = "recovery-wrong-phrase", store = store2)
            try {
                val nav2 = FakeNavigator(RestoreRecoveryPhraseScreen)
                val presenter2 =
                    checkNotNull(app2.circuit.presenter(RestoreRecoveryPhraseScreen, nav2))
                        as Presenter<RestoreRecoveryPhraseScreen.State>
                presenter2.test {
                    var state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(wrongPhrase.phrase))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput(hubWssUrl))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput(matchingPem))
                    state = awaitItem()

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
                    do {
                        state = awaitItem()
                    } while (state.isValidatingPhrase || state.isLookingUpHub)

                    assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
                    assertTrue(
                        state.hubLookupError?.contains("No matching Inception", ignoreCase = true) == true,
                        "Expected mismatch error, got: ${state.hubLookupError}",
                    )
                    assertFalse(core2.identityStore.hasPersistedIdentity())
                    assertNull(store2.read(IdentityStore.Companion.SelfIdentityKey))
                    assertTrue(core2.identityStore.getPersonaStore().personas().isEmpty())

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                app2.close()
                core2.close()
            }

            // 3. Untrusted-Hub / TLS pin mismatch rejection
            val store3 = InMemoryDurableStore()
            val (core3, app3) = JvmAppGraphs.createInMemory(peerId = "recovery-bad-pin", store = store3)
            try {
                val nav3 = FakeNavigator(RestoreRecoveryPhraseScreen)
                val presenter3 =
                    checkNotNull(app3.circuit.presenter(RestoreRecoveryPhraseScreen, nav3))
                        as Presenter<RestoreRecoveryPhraseScreen.State>
                presenter3.test {
                    var state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(originalPhrase.phrase))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput(hubWssUrl))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput(mismatchedPem))
                    state = awaitItem()

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
                    do {
                        state = awaitItem()
                    } while (state.isValidatingPhrase || state.isLookingUpHub)

                    assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
                    assertTrue(
                        state.hubLookupError?.contains("TLS", ignoreCase = true) == true ||
                            state.hubLookupError?.contains("certificate", ignoreCase = true) == true,
                        "Expected TLS pin mismatch error, got: ${state.hubLookupError}",
                    )
                    assertFalse(core3.identityStore.hasPersistedIdentity())
                    assertNull(store3.read(IdentityStore.Companion.SelfIdentityKey))
                    assertTrue(core3.identityStore.getPersonaStore().personas().isEmpty())

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                app3.close()
                core3.close()
            }

            // 4a. Missing-persona lookup (Hub returns empty list)
            returnEmpty = true
            val store4a = InMemoryDurableStore()
            val (core4a, app4a) = JvmAppGraphs.createInMemory(peerId = "recovery-empty-hub", store = store4a)
            try {
                val nav4a = FakeNavigator(RestoreRecoveryPhraseScreen)
                val presenter4a =
                    checkNotNull(app4a.circuit.presenter(RestoreRecoveryPhraseScreen, nav4a))
                        as Presenter<RestoreRecoveryPhraseScreen.State>
                presenter4a.test {
                    var state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(originalPhrase.phrase))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput(hubWssUrl))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePinnedCaCertificateInput(matchingPem))
                    state = awaitItem()

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
                    do {
                        state = awaitItem()
                    } while (state.isValidatingPhrase || state.isLookingUpHub)

                    assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
                    assertTrue(
                        state.hubLookupError?.contains("No Persona Inception records", ignoreCase = true) == true,
                        "Expected missing-persona error, got: ${state.hubLookupError}",
                    )
                    assertFalse(core4a.identityStore.hasPersistedIdentity())
                    assertNull(store4a.read(IdentityStore.Companion.SelfIdentityKey))

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                app4a.close()
                core4a.close()
            }

            // 4b. Hub unreachable error
            val store4b = InMemoryDurableStore()
            val (core4b, app4b) = JvmAppGraphs.createInMemory(peerId = "recovery-unreachable", store = store4b)
            try {
                val nav4b = FakeNavigator(RestoreRecoveryPhraseScreen)
                val presenter4b =
                    checkNotNull(app4b.circuit.presenter(RestoreRecoveryPhraseScreen, nav4b))
                        as Presenter<RestoreRecoveryPhraseScreen.State>
                presenter4b.test {
                    var state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdatePhraseInput(originalPhrase.phrase))
                    state = awaitItem()
                    state.eventSink(RestoreRecoveryPhraseScreen.Event.UpdateHubUrlInput("ws://127.0.0.1:1/ws"))
                    state = awaitItem()

                    state.eventSink(RestoreRecoveryPhraseScreen.Event.NextFromPhrase)
                    do {
                        state = awaitItem()
                    } while (state.isValidatingPhrase || state.isLookingUpHub)

                    assertEquals(RestoreRecoveryPhraseScreen.Step.RECOVERY_PHRASE, state.step)
                    assertTrue(
                        state.hubLookupError?.contains("Unable to reach Hub", ignoreCase = true) == true,
                        "Expected unreachable Hub error, got: ${state.hubLookupError}",
                    )
                    assertFalse(core4b.identityStore.hasPersistedIdentity())
                    assertNull(store4b.read(IdentityStore.Companion.SelfIdentityKey))

                    cancelAndIgnoreRemainingEvents()
                }
            } finally {
                app4b.close()
                core4b.close()
            }
        } finally {
            server.stop(100, 500)
            originApp.close()
            originCore.close()
        }
    }

    test("KtorHubInceptionLookup handles HTTP 404, HTTP 500, and malformed JSON responses cleanly") {
        var responseStatus = HttpStatusCode.NotFound
        var responseBody = ""
        val server =
            embeddedServer(Netty, host = "127.0.0.1", port = 0) {
                    routing {
                        get("/kuilt-persona/inceptions") {
                            call.respondText(
                                text = responseBody,
                                contentType = ContentType.Application.Json,
                                status = responseStatus,
                            )
                        }
                    }
                }
                .start(wait = false)
        val port = server.engine.resolvedConnectors().first().port
        val lookup = KtorHubInceptionLookup()
        val hubUrl = "ws://127.0.0.1:$port/ws"

        try {
            responseStatus = HttpStatusCode.NotFound
            responseBody = "Not found"
            assertTrue(lookup.fetchInceptions(hubUrl).isEmpty())

            responseStatus = HttpStatusCode.InternalServerError
            responseBody = "Server error"
            assertFailsWith<HubInceptionLookupException.HubUnreachable> {
                lookup.fetchInceptions(hubUrl)
            }

            responseStatus = HttpStatusCode.OK
            responseBody = "{bad-json"
            assertFailsWith<HubInceptionLookupException.InvalidResponse> {
                lookup.fetchInceptions(hubUrl)
            }
        } finally {
            server.stop(100, 500)
        }
    }
}
