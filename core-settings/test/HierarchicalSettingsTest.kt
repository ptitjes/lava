package io.github.ptitjes.lava.core.settings

import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Contextual
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.contextual

class HierarchicalSettingsTest {

    enum class ThemeMode {
        LIGHT,
        DARK,
        SYSTEM,
    }

    @JvmInline @Serializable value class PortNumber(val value: Int)

    @Serializable object MarkerObject

    data class CustomTag(val raw: String)

    object CustomTagSerializer : KSerializer<CustomTag> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor("CustomTag", PrimitiveKind.STRING)

        override fun serialize(encoder: Encoder, value: CustomTag) {
            encoder.encodeString("tag:${value.raw}")
        }

        override fun deserialize(decoder: Decoder): CustomTag {
            val s = decoder.decodeString()
            return CustomTag(s.removePrefix("tag:"))
        }
    }

    @Serializable
    data class DeepLeaf(
        val flag: Boolean = false,
        val byteVal: Byte = 1,
        val shortVal: Short = 2,
        val charVal: Char = 'a',
        val port: PortNumber = PortNumber(8080),
        val mode: ThemeMode = ThemeMode.SYSTEM,
        val marker: MarkerObject = MarkerObject,
        @Contextual val tag: CustomTag = CustomTag("init"),
    )

    @Serializable data class MidNode(val name: String = "mid", val leaf: DeepLeaf = DeepLeaf())

    @Serializable
    data class RootWithRequiredParams(val title: String, val mid: MidNode)

    @Serializable
    data class LocalNested(val secret: String = "s", val count: Int = 0)

    @Serializable
    data class WithLocalAndFallback(
        @LocalOnly val local: LocalNested = LocalNested(),
        @FallbackKeys("legacyTitle") val title: String = "default",
    )

    @Serializable
    data class NullableChild(val a: Int = 1, val b: String = "x")

    @Serializable
    data class WithNullableChild(val child: NullableChild? = null)

    @Serializable
    data class AtomicPayload(val x: Int = 1, val nested: NullableChild = NullableChild())

    @Serializable
    data class WithAtomicAndLists(
        @Atomic val atomicObj: AtomicPayload = AtomicPayload(),
        @Atomic val atomicNullable: AtomicPayload? = AtomicPayload(),
        val intList: List<Int> = emptyList(),
        val objList: List<NullableChild> = emptyList(),
        val nestedList: List<List<String>> = emptyList(),
    )

    @Serializable
    data class BadAtomicWithLocal(
        @Atomic val bad: WithLocalAndFallback = WithLocalAndFallback(),
    )

    @Serializable
    data class BadListWithLocal(
        val bad: List<WithLocalAndFallback> = emptyList(),
    )

    @Serializable
    data class BadAtomicPrimitive(
        @Atomic val count: Int = 0,
    )

    private class AdvancingClock(private var nowMs: Long = 1000L) : Clock {
        override fun now() = kotlin.time.Instant.fromEpochMilliseconds(nowMs++)
    }

    private suspend fun createStore(
        store: InMemoryDurableStore = InMemoryDurableStore(),
        identityStore: IdentityStore = LavaIdentityStore(InMemoryDurableStore()),
        clock: Clock = AdvancingClock(),
    ): LavaSettingsStore =
        LavaSettingsStore(store = store, identityStore = identityStore, clock = clock)

    @Test
    fun `nested data classes primitives value classes objects and contextual serializers`() =
        runTest {
            val module = SerializersModule { contextual(CustomTagSerializer) }
            val key =
                SettingsKey(
                    name = "deep",
                    serializer = RootWithRequiredParams.serializer(),
                    defaultValue =
                        RootWithRequiredParams(
                            title = "parent-default",
                            mid =
                                MidNode(
                                    name = "parent-mid",
                                    leaf =
                                        DeepLeaf(
                                            flag = true,
                                            byteVal = 42,
                                            shortVal = 1234,
                                            charVal = 'Z',
                                            port = PortNumber(9090),
                                            mode = ThemeMode.DARK,
                                            marker = MarkerObject,
                                            tag = CustomTag("custom"),
                                        ),
                                ),
                        ),
                    serializersModule = module,
                )

            val storeA = createStore()
            val storeB = createStore()
            val sliceA = storeA.slice(key)
            val sliceB = storeB.slice(key)

            // Default overlay works even with required constructor params
            assertEquals("parent-default", sliceA.state.value.title)
            assertEquals(PortNumber(9090), sliceA.state.value.mid.leaf.port)
            assertEquals('Z', sliceA.state.value.mid.leaf.charVal)
            assertEquals(CustomTag("custom"), sliceA.state.value.mid.leaf.tag)

            // Concurrent sibling edits on A and B
            sliceA.update { it.copy(mid = it.mid.copy(name = "from-A")) }
            sliceB.update {
                it.copy(
                    mid =
                        it.mid.copy(
                            leaf = it.mid.leaf.copy(byteVal = 99, shortVal = 4321, charVal = 'Q'),
                        ),
                )
            }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            assertEquals("from-A", sliceA.state.first { it.mid.name == "from-A" && it.mid.leaf.byteVal == 99.toByte() }.mid.name)
            assertEquals(sliceA.state.value, sliceB.state.first { it == sliceA.state.value })
            assertEquals("from-A", sliceA.state.value.mid.name)
            assertEquals(99.toByte(), sliceA.state.value.mid.leaf.byteVal)
            assertEquals(4321.toShort(), sliceA.state.value.mid.leaf.shortVal)
            assertEquals('Q', sliceA.state.value.mid.leaf.charVal)
        }

    @Test
    fun `localOnly nested subtree never replicates and survives restart`() = runTest {
        val durableA = InMemoryDurableStore()
        val identityA = LavaIdentityStore(InMemoryDurableStore())
        val key =
            SettingsKey(
                name = "local_nested",
                serializer = WithLocalAndFallback.serializer(),
                defaultValue = WithLocalAndFallback(),
            )

        val storeA = createStore(store = durableA, identityStore = identityA)
        val sliceA = storeA.slice(key)
        sliceA.update {
            it.copy(
                local = LocalNested(secret = "top-secret", count = 7),
                title = "replicated-title",
            )
        }

        val storeB = createStore()
        val sliceB = storeB.slice(key)
        storeB.applyRemoteState(storeA.encodeState())

        // Replicated field arrives, localOnly nested subtree does not
        assertEquals("replicated-title", sliceB.state.first { it.title == "replicated-title" }.title)
        assertEquals(LocalNested(secret = "s", count = 0), sliceB.state.value.local)

        // Restart A: localOnly nested subtree survives
        val storeA2 = createStore(store = durableA, identityStore = identityA)
        val sliceA2 = storeA2.slice(key)
        // Wait for async load
        sliceA2.update { it }
        assertEquals(LocalNested(secret = "top-secret", count = 7), sliceA2.state.value.local)
    }

    @Test
    fun `nullable nested object null-wins against concurrent child edit`() = runTest {
        val key =
            SettingsKey(
                name = "nullable_nested",
                serializer = WithNullableChild.serializer(),
                defaultValue = WithNullableChild(child = NullableChild(a = 10, b = "init")),
            )

        val storeA = createStore(clock = AdvancingClock(1000L))
        val storeB = createStore(clock = AdvancingClock(1000L))
        val sliceA = storeA.slice(key)
        val sliceB = storeB.slice(key)

        // Both start with non-null child
        sliceA.update { WithNullableChild(NullableChild(a = 10, b = "init")) }
        storeB.applyRemoteState(storeA.encodeState())
        assertEquals(NullableChild(a = 10, b = "init"), sliceB.state.first { it.child != null }.child)

        // Peer A edits child field; Peer B sets child = null (at a later or concurrent time)
        sliceA.update { it.copy(child = it.child?.copy(a = 42)) }
        sliceB.update { WithNullableChild(child = null) }

        storeA.applyRemoteState(storeB.encodeState())
        storeB.applyRemoteState(storeA.encodeState())

        assertNull(sliceA.state.first { it.child == null }.child)
        assertNull(sliceB.state.first { it.child == null }.child)

        // Transition back to non-null
        sliceA.update { WithNullableChild(NullableChild(a = 99, b = "restored")) }
        storeB.applyRemoteState(storeA.encodeState())
        assertEquals(NullableChild(a = 99, b = "restored"), sliceB.state.first { it.child?.a == 99 }.child)
    }

    @Test
    fun `atomic nested objects and arbitrary lists converge via LWW`() = runTest {
        val key =
            SettingsKey(
                name = "atomic_lists",
                serializer = WithAtomicAndLists.serializer(),
                defaultValue = WithAtomicAndLists(),
            )

        val storeA = createStore(clock = AdvancingClock(1000L))
        val storeB = createStore(clock = AdvancingClock(2000L))
        val sliceA = storeA.slice(key)
        val sliceB = storeB.slice(key)

        sliceA.update {
            it.copy(
                atomicObj = AtomicPayload(x = 10, nested = NullableChild(a = 1, b = "A")),
                atomicNullable = AtomicPayload(x = 20, nested = NullableChild(a = 2, b = "A2")),
                intList = listOf(1, 2, 3),
                objList = listOf(NullableChild(1, "one")),
                nestedList = listOf(listOf("a", "b"), listOf("c")),
            )
        }
        sliceB.update {
            it.copy(
                atomicObj = AtomicPayload(x = 99, nested = NullableChild(a = 9, b = "B")),
                atomicNullable = null,
                intList = listOf(4, 5),
                objList = listOf(NullableChild(2, "two"), NullableChild(3, "three")),
                nestedList = listOf(listOf("x")),
            )
        }

        storeA.applyRemoteState(storeB.encodeState())
        storeB.applyRemoteState(storeA.encodeState())

        assertEquals(sliceB.state.value, sliceA.state.first { it == sliceB.state.value })
        assertEquals(99, sliceA.state.value.atomicObj.x)
        assertNull(sliceA.state.value.atomicNullable)
        assertEquals(listOf(4, 5), sliceA.state.value.intList)
        assertEquals(2, sliceA.state.value.objList.size)
        assertEquals(listOf(listOf("x")), sliceA.state.value.nestedList)
    }

    @Test
    fun `descriptor validation fails fast on invalid annotation pairings`() = runTest {
        val store = createStore()

        assertFailsWith<IllegalArgumentException> {
            store.slice(
                SettingsKey(
                    name = "bad_atomic_local",
                    serializer = BadAtomicWithLocal.serializer(),
                    defaultValue = BadAtomicWithLocal(),
                ),
            )
        }

        assertFailsWith<IllegalArgumentException> {
            store.slice(
                SettingsKey(
                    name = "bad_list_local",
                    serializer = BadListWithLocal.serializer(),
                    defaultValue = BadListWithLocal(),
                ),
            )
        }

        assertFailsWith<IllegalArgumentException> {
            store.slice(
                SettingsKey(
                    name = "bad_atomic_prim",
                    serializer = BadAtomicPrimitive.serializer(),
                    defaultValue = BadAtomicPrimitive(),
                ),
            )
        }
    }
}
