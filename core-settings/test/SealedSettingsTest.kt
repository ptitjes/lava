package io.github.ptitjes.lava.core.settings

import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class SealedSettingsTest {

    @Serializable
    sealed interface Auth {
        @Serializable @SerialName("none") data object None : Auth

        @Serializable
        @SerialName("token")
        data class Token(
            val endpoint: String = "https://api.example.com",
            val retries: Int = 3,
            @LocalOnly val secret: String = "local-secret",
        ) : Auth

        @Serializable
        @SerialName("oauth")
        data class OAuth(
            val clientId: String = "client-1",
            val scope: String = "read",
        ) : Auth
    }

    @Serializable
    sealed interface AuthV2 {
        @Serializable @SerialName("none") data object None : AuthV2

        @Serializable
        @SerialName("token")
        data class Token(
            val endpoint: String = "https://api.example.com",
            val retries: Int = 3,
            @LocalOnly val secret: String = "local-secret",
        ) : AuthV2

        @Serializable
        @SerialName("oauth")
        data class OAuth(
            val clientId: String = "client-1",
            val scope: String = "read",
        ) : AuthV2

        @Serializable
        @SerialName("passkey")
        data class Passkey(
            val rpId: String = "example.com",
            val userHandle: String = "user-42",
        ) : AuthV2
    }

    @Serializable
    data class NestedAuthConfig(
        val label: String = "default",
        val auth: Auth = Auth.None,
        val optionalAuth: Auth? = null,
    )

    @Serializable
    data class NestedAuthConfigV2(
        val label: String = "default",
        val auth: AuthV2 = AuthV2.None,
        val optionalAuth: AuthV2? = null,
    )

    @Serializable
    data class AtomicAuthConfig(
        @Atomic val auth: AuthNoLocal = AuthNoLocal.None,
    )

    @Serializable
    sealed interface AuthNoLocal {
        @Serializable @SerialName("none") data object None : AuthNoLocal

        @Serializable
        @SerialName("token")
        data class Token(val endpoint: String = "https://api.example.com", val retries: Int = 3) :
            AuthNoLocal
    }

    @Serializable
    data class BadAtomicSealedWithLocal(
        @Atomic val auth: Auth = Auth.None,
    )

    private class AdvancingClock(private var nowMs: Long = 1000L) : Clock {
        override fun now() = kotlin.time.Instant.fromEpochMilliseconds(nowMs++)
    }

    private fun createStore(
        store: InMemoryDurableStore = InMemoryDurableStore(),
        identityStore: IdentityStore = LavaIdentityStore(InMemoryDurableStore()),
        clock: Clock = AdvancingClock(),
    ): LavaSettingsStore =
        LavaSettingsStore(store = store, identityStore = identityStore, clock = clock)

    @Test
    fun `root nested and nullable sealed interfaces with data object data class and localOnly`() =
        runTest {
            val peerA = createStore()
            val peerB = createStore()

            val rootKey =
                SettingsKey(
                    name = "rootAuth",
                    serializer = Auth.serializer(),
                    defaultValue = Auth.None,
                )
            val nestedKey =
                SettingsKey(
                    name = "nestedAuth",
                    serializer = NestedAuthConfig.serializer(),
                    defaultValue = NestedAuthConfig(),
                )

            val rootA = peerA.slice(rootKey)
            val rootB = peerB.slice(rootKey)
            assertEquals(Auth.None, rootA.state.value)

            rootA.update {
                Auth.Token(endpoint = "https://a.test", retries = 5, secret = "s-a")
            }
            assertEquals(
                Auth.Token(endpoint = "https://a.test", retries = 5, secret = "s-a"),
                rootA.state.value,
            )

            // Replicate to peerB: @LocalOnly secret stays default on peerB
            peerB.applyRemoteState(peerA.encodeState())
            assertEquals(
                Auth.Token(endpoint = "https://a.test", retries = 5, secret = "local-secret"),
                rootB.state.first { it is Auth.Token },
            )

            // Nested & nullable sealed
            val nestedA = peerA.slice(nestedKey)
            val nestedB = peerB.slice(nestedKey)
            assertNull(nestedA.state.value.optionalAuth)
            nestedA.update {
                NestedAuthConfig(
                    label = "prod",
                    auth = Auth.OAuth(clientId = "cid", scope = "write"),
                    optionalAuth = Auth.None,
                )
            }
            peerB.applyRemoteState(peerA.encodeState())
            assertEquals(
                NestedAuthConfig(
                    label = "prod",
                    auth = Auth.OAuth(clientId = "cid", scope = "write"),
                    optionalAuth = Auth.None,
                ),
                nestedB.state.first { it.label == "prod" },
            )
        }

    @Test
    fun `concurrent edits to same active variant merge and variant switch retains dormant subtrees`() =
        runTest {
            val peerA = createStore()
            val peerB = createStore()

            val key =
                SettingsKey(
                    name = "auth",
                    serializer = Auth.serializer(),
                    defaultValue = Auth.Token(),
                )

            val sliceA = peerA.slice(key)
            val sliceB = peerB.slice(key)

            // Both start on Token
            sliceA.update { Auth.Token(endpoint = "https://init", retries = 1) }
            peerB.applyRemoteState(peerA.encodeState())
            sliceB.state.first { (it as? Auth.Token)?.endpoint == "https://init" }

            // Concurrent edits to different fields of Token
            sliceA.update { Auth.Token(endpoint = "https://updated-a", retries = 1) }
            sliceB.update { Auth.Token(endpoint = "https://init", retries = 9) }

            peerA.applyRemoteState(peerB.encodeState())
            peerB.applyRemoteState(peerA.encodeState())

            val merged =
                sliceA.state.first {
                    it is Auth.Token && it.endpoint == "https://updated-a" && it.retries == 9
                } as Auth.Token
            assertEquals("https://updated-a", merged.endpoint)
            assertEquals(9, merged.retries)
            assertEquals(merged, sliceB.state.first { it == merged })

            // Switch to OAuth on peerA, then verify convergence
            sliceA.update { Auth.OAuth(clientId = "oauth-1", scope = "admin") }
            peerB.applyRemoteState(peerA.encodeState())
            assertEquals(
                Auth.OAuth(clientId = "oauth-1", scope = "admin"),
                sliceB.state.first { it is Auth.OAuth },
            )
        }

    @Test
    fun `nullable sealed property resolves concurrent set null vs active variant edit as null wins`() =
        runTest {
            val peerA = createStore()
            val peerB = createStore()

            val key =
                SettingsKey(
                    name = "nested",
                    serializer = NestedAuthConfig.serializer(),
                    defaultValue = NestedAuthConfig(),
                )

            val sliceA = peerA.slice(key)
            val sliceB = peerB.slice(key)

            sliceA.update {
                NestedAuthConfig(optionalAuth = Auth.Token(endpoint = "https://init", retries = 2))
            }
            peerB.applyRemoteState(peerA.encodeState())
            sliceB.state.first { it.optionalAuth != null }

            // Peer A clears optionalAuth to null; Peer B concurrently edits Token.retries
            sliceA.update { it.copy(optionalAuth = null) }
            sliceB.update {
                it.copy(optionalAuth = Auth.Token(endpoint = "https://init", retries = 10))
            }

            peerA.applyRemoteState(peerB.encodeState())
            peerB.applyRemoteState(peerA.encodeState())

            assertNull(sliceA.state.first { it.optionalAuth == null }.optionalAuth)
            assertNull(sliceB.state.first { it.optionalAuth == null }.optionalAuth)
        }

    @Test
    fun `atomic sealed property encodes as ObjVal and rejects LocalOnly in any subtype`() =
        runTest {
            assertFailsWith<IllegalArgumentException> {
                SettingsDescriptorValidator.validate(BadAtomicSealedWithLocal.serializer().descriptor)
            }

            val peerA = createStore()
            val peerB = createStore()
            val key =
                SettingsKey(
                    name = "atomicAuth",
                    serializer = AtomicAuthConfig.serializer(),
                    defaultValue = AtomicAuthConfig(),
                )

            val sliceA = peerA.slice(key)
            val sliceB = peerB.slice(key)
            sliceA.update { AtomicAuthConfig(auth = AuthNoLocal.Token("https://atomic", 7)) }

            peerB.applyRemoteState(peerA.encodeState())
            assertEquals(
                AtomicAuthConfig(auth = AuthNoLocal.Token("https://atomic", 7)),
                sliceB.state.first { it.auth is AuthNoLocal.Token },
            )
        }

    @Test
    fun `vN peer falls back to defaultValue on unknown vN+1 subtype and preserves unknown data across edits and restart`() =
        runTest {
            val durableVn = InMemoryDurableStore()
            val identityVn = LavaIdentityStore(InMemoryDurableStore())
            val peerVn = createStore(store = durableVn, identityStore = identityVn)
            val peerVnPlus1 = createStore()

            val keyV1 =
                SettingsKey(
                    name = "config",
                    serializer = NestedAuthConfig.serializer(),
                    defaultValue = NestedAuthConfig(label = "v1-default", auth = Auth.None),
                )
            val keyV2 =
                SettingsKey(
                    name = "config",
                    serializer = NestedAuthConfigV2.serializer(),
                    defaultValue = NestedAuthConfigV2(label = "v2-default", auth = AuthV2.None),
                )

            val sliceV1 = peerVn.slice(keyV1)
            val sliceV2 = peerVnPlus1.slice(keyV2)

            // vN+1 sets unknown Passkey variant
            sliceV2.update {
                NestedAuthConfigV2(
                    label = "from-v2",
                    auth = AuthV2.Passkey(rpId = "lava.app", userHandle = "u-99"),
                )
            }

            // vN merges snapshot from vN+1: falls back to defaultValue.auth (Auth.None)
            peerVn.applyRemoteState(peerVnPlus1.encodeState())
            val readOnV1 = sliceV1.state.first { it.label == "from-v2" }
            assertEquals(Auth.None, readOnV1.auth)

            // vN performs an unrelated sibling edit (label) and restarts
            sliceV1.update { it.copy(label = "edited-on-v1") }
            val restartedVn = createStore(store = durableVn, identityStore = identityVn)
            val restartedSliceV1 = restartedVn.slice(keyV1)
            restartedSliceV1.update { it }

            // Re-syncing to vN+1 preserves unknown $type and $variants/passkey/* intact
            peerVnPlus1.applyRemoteState(restartedVn.encodeState())
            val readOnV2 = sliceV2.state.first { it.label == "edited-on-v1" }
            assertEquals("edited-on-v1", readOnV2.label)
            assertEquals(AuthV2.Passkey(rpId = "lava.app", userHandle = "u-99"), readOnV2.auth)
        }
}
