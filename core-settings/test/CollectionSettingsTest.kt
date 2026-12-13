package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore as LegacyInMemoryDurableStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.jvm.JvmInline
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import us.tractat.kuilt.store.InMemoryDurableStore

private enum class Role {
    ADMIN,
    MEMBER,
}

@JvmInline @Serializable private value class CollectionItemId(val raw: String)

@Serializable private data class CompositeKey(val a: String, val b: Int)

@Serializable
private data class ItemRecord(
    val label: String = "",
    val count: Int = 0,
    @LocalOnly val localNote: String = "",
)

@Serializable
private sealed interface Badge {
    @Serializable data object None : Badge

    @Serializable data class Custom(val title: String) : Badge
}

@Serializable
private data class DeleteWinsMapSettings(
    val items: Map<String, ItemRecord> = emptyMap(),
)

@Serializable
private data class AddWinsMapSettings(
    @AddWins val items: Map<String, ItemRecord> = emptyMap(),
)

@Serializable
private data class MultiKeyMapSettings(
    val intMap: Map<Int, String> = emptyMap(),
    val enumMap: Map<Role, String> = emptyMap(),
    val inlineMap: Map<CollectionItemId, Badge> = emptyMap(),
    val nestedMap: Map<String, Map<Int, String>> = emptyMap(),
)

@Serializable
private data class SetSettings(
    val tags: Set<String> = emptySet(),
    val roles: Set<Role> = emptySet(),
    val composites: Set<CollectionItemId> = emptySet(),
)

@Serializable
private data class AtomicCollectionSettings(
    @Atomic val atomicMap: Map<String, Int> = emptyMap(),
    @Atomic val atomicSet: Set<String> = emptySet(),
)

@Serializable
private data class NonEmptyDefaultCollections(
    val items: Map<String, Int> = mapOf("a" to 1, "b" to 2),
    val tags: Set<String> = setOf("x", "y"),
)

@Serializable
private data class InvalidCompositeKeyMap(
    val items: Map<CompositeKey, String> = emptyMap(),
)

@Serializable
private data class InvalidLocalOnlyInAtomicMap(
    @Atomic val items: Map<String, ItemRecord> = emptyMap(),
)

@Serializable private data class LocalOnlyItem(@LocalOnly val secret: String = "")

@Serializable
private data class InvalidLocalOnlyInOrSet(
    val items: Set<LocalOnlyItem> = emptySet(),
)

@Serializable
private data class InvalidDeleteWinsOnSet(
    @DeleteWins val tags: Set<String> = emptySet(),
)

@Serializable
private data class InvalidAddAndDeleteWinsOnMap(
    @AddWins @DeleteWins val items: Map<String, Int> = emptyMap(),
)

@Serializable
private data class InvalidAtomicAndAddWinsOnSet(
    @Atomic @AddWins val tags: Set<String> = emptySet(),
)

private class FakeClock(private var nowMs: Long = 1000L) : Clock {
    override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs++)
}

private fun newStore(
    durable: InMemoryDurableStore = InMemoryDurableStore(),
    clock: FakeClock = FakeClock(),
): LavaSettingsStore =
    LavaSettingsStore(
        store = durable,
        identityStore = LavaIdentityStore(LegacyInMemoryDurableStore()),
        clock = clock,
    )

val CollectionSettingsTest by testSuite {
    testSuite("Maps") {
        test("delete-wins map merges concurrent sibling edits and resolves delete vs edit as delete-wins.") {
            val storeA = newStore(clock = FakeClock(1000L))
            val storeB = newStore(clock = FakeClock(2000L))
            val key =
                SettingsKey(
                    name = "dw-map",
                    serializer = DeleteWinsMapSettings.serializer(),
                    defaultValue = DeleteWinsMapSettings(),
                )
            val sliceA = storeA.slice(key)
            val sliceB = storeB.slice(key)

            sliceA.update {
                it.copy(items = mapOf("k1" to ItemRecord(label = "init", count = 1)))
            }
            storeB.applyRemoteState(storeA.encodeState())

            // Concurrent sibling-field edits on k1
            sliceA.update {
                it.copy(items = mapOf("k1" to it.items.getValue("k1").copy(label = "from-A")))
            }
            sliceB.update {
                it.copy(items = mapOf("k1" to it.items.getValue("k1").copy(count = 42)))
            }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())
            val merged = ItemRecord(label = "from-A", count = 42)
            assertEquals(merged, sliceA.state.first { it.items["k1"] == merged }.items["k1"])
            assertEquals(merged, sliceB.state.first { it.items["k1"] == merged }.items["k1"])

            // Concurrent delete on A vs field edit on B -> delete-wins with zero zombies
            sliceA.update { it.copy(items = emptyMap()) }
            sliceB.update {
                it.copy(items = mapOf("k1" to it.items.getValue("k1").copy(label = "edited-B")))
            }
            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())
            assertTrue(sliceA.state.first { it.items.isEmpty() }.items.isEmpty())
            assertTrue(sliceB.state.first { it.items.isEmpty() }.items.isEmpty())

            storeA.close()
            storeB.close()
        }

        test("delete-wins map emits minimal per-field deltas without keys churn and decodes sorted.") {
            val store = newStore()
            val key =
                SettingsKey(
                    name = "dw-minimal",
                    serializer = DeleteWinsMapSettings.serializer(),
                    defaultValue = DeleteWinsMapSettings(),
                )
            val slice = store.slice(key)
            slice.update {
                it.copy(
                    items =
                        mapOf(
                            "z" to ItemRecord(label = "Z", count = 1),
                            "a" to ItemRecord(label = "A", count = 2),
                        ),
                )
            }
            // Verify encode/decode sorts keys deterministically
            val encodedBefore =
                SettingsCodec.encode(
                    DeleteWinsMapSettings.serializer(),
                    slice.state.first(),
                    listOf("user", "dw-minimal"),
                )
            val updated =
                slice.state.first().let { s ->
                    s.copy(
                        items =
                            s.items + ("a" to s.items.getValue("a").copy(count = 99)),
                    )
                }
            val encodedAfter =
                SettingsCodec.encode(
                    DeleteWinsMapSettings.serializer(),
                    updated,
                    listOf("user", "dw-minimal"),
                )
            assertEquals(encodedBefore.replicatedSets, encodedAfter.replicatedSets)
            val changedLeaves =
                encodedAfter.replicated.filter { (k, v) -> encodedBefore.replicated[k] != v }
            assertEquals(1, changedLeaves.size)

            store.close()
        }

        test("add-wins map resolves concurrent delete vs edit as add-wins and isolates special keys.") {
            val storeA = newStore(clock = FakeClock(1000L))
            val storeB = newStore(clock = FakeClock(2000L))
            val key =
                SettingsKey(
                    name = "aw-map",
                    serializer = AddWinsMapSettings.serializer(),
                    defaultValue = AddWinsMapSettings(),
                )
            val sliceA = storeA.slice(key)
            val sliceB = storeB.slice(key)

            val specialKeys = listOf("\$HOME", "\$present", "a/b/c")
            sliceA.update {
                it.copy(
                    items =
                        specialKeys.associateWith { k -> ItemRecord(label = k, count = 1) },
                )
            }
            storeB.applyRemoteState(storeA.encodeState())

            // Delete "$HOME" on A, edit "$HOME" on B -> add-wins
            sliceA.update { it.copy(items = it.items - "\$HOME") }
            sliceB.update {
                it.copy(
                    items =
                        it.items +
                            ("\$HOME" to it.items.getValue("\$HOME").copy(count = 77)),
                )
            }
            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            val stateA = sliceA.state.first { it.items["\$HOME"]?.count == 77 }
            val stateB = sliceB.state.first { it.items["\$HOME"]?.count == 77 }
            assertEquals(77, stateA.items["\$HOME"]?.count)
            assertEquals(1, stateA.items["\$present"]?.count)
            assertEquals(1, stateA.items["a/b/c"]?.count)
            assertEquals(stateA.items.keys, stateB.items.keys)
            assertEquals(77, stateB.items["\$HOME"]?.count)

            storeA.close()
            storeB.close()
        }

        test("supports scalar key types, recursive values, and prunes localOnly on entry removal.") {
            val durable = InMemoryDurableStore()
            val store = newStore(durable = durable)
            val multiKey =
                SettingsKey(
                    name = "multi-key",
                    serializer = MultiKeyMapSettings.serializer(),
                    defaultValue = MultiKeyMapSettings(),
                )
            val multiSlice = store.slice(multiKey)
            multiSlice.update {
                MultiKeyMapSettings(
                    intMap = mapOf(2 to "two", 1 to "one"),
                    enumMap = mapOf(Role.ADMIN to "admin"),
                    inlineMap = mapOf(CollectionItemId("id-1") to Badge.Custom("Gold")),
                    nestedMap = mapOf("outer" to mapOf(10 to "ten")),
                )
            }

            val dwKey =
                SettingsKey(
                    name = "dw-local",
                    serializer = DeleteWinsMapSettings.serializer(),
                    defaultValue = DeleteWinsMapSettings(),
                )
            val dwSlice = store.slice(dwKey)
            dwSlice.update {
                it.copy(
                    items =
                        mapOf(
                            "k1" to ItemRecord(label = "L1", count = 1, localNote = "secret-1"),
                        ),
                )
            }
            assertEquals("secret-1", dwSlice.state.first().items["k1"]?.localNote)
            store.close()

            // Restart and verify persistence
            val restarted = newStore(durable = durable)
            val reloadedMulti = restarted.slice(multiKey).state.first { it.intMap.isNotEmpty() }
            assertEquals(
                listOf(1, 2),
                reloadedMulti.intMap.keys.toList(),
            )
            assertEquals("admin", reloadedMulti.enumMap[Role.ADMIN])
            assertEquals(
                Badge.Custom("Gold"),
                reloadedMulti.inlineMap[CollectionItemId("id-1")],
            )
            assertEquals(
                "ten",
                reloadedMulti.nestedMap["outer"]?.get(10),
            )
            assertEquals(
                "secret-1",
                restarted.slice(dwKey).state.first { it.items.isNotEmpty() }.items["k1"]?.localNote,
            )

            // Remove entry and verify localOnly field is pruned
            restarted.slice(dwKey).update { it.copy(items = emptyMap()) }
            restarted.close()

            val restarted2 = newStore(durable = durable)
            assertTrue(restarted2.slice(dwKey).state.first().items.isEmpty())
            restarted2.close()
        }
    }

    testSuite("Sets and atomic collections") {
        test("merges concurrent adds and removes via ORSet and uses LWW for atomic collections.") {
            val storeA = newStore(clock = FakeClock(1000L))
            val storeB = newStore(clock = FakeClock(2000L))
            val setKey =
                SettingsKey(
                    name = "sets",
                    serializer = SetSettings.serializer(),
                    defaultValue = SetSettings(),
                )
            val setA = storeA.slice(setKey)
            val setB = storeB.slice(setKey)

            setA.update {
                SetSettings(
                    tags = setOf("a", "b"),
                    roles = setOf(Role.ADMIN),
                    composites = setOf(CollectionItemId("i1")),
                )
            }
            storeB.applyRemoteState(storeA.encodeState())

            setA.update { it.copy(tags = it.tags - "a" + "c") }
            setB.update { it.copy(tags = it.tags + "d") }

            storeA.applyRemoteState(storeB.encodeState())
            storeB.applyRemoteState(storeA.encodeState())

            val mergedSetA = setA.state.first { it.tags == setOf("b", "c", "d") }
            val mergedSetB = setB.state.first { it.tags == setOf("b", "c", "d") }
            assertEquals(mergedSetA, mergedSetB)

            val atomicKey =
                SettingsKey(
                    name = "atomic-col",
                    serializer = AtomicCollectionSettings.serializer(),
                    defaultValue = AtomicCollectionSettings(),
                )
            val atomicA = storeA.slice(atomicKey)
            val atomicB = storeB.slice(atomicKey)
            atomicA.update { AtomicCollectionSettings(atomicMap = mapOf("x" to 1), atomicSet = setOf("s1")) }
            atomicB.update { AtomicCollectionSettings(atomicMap = mapOf("y" to 2), atomicSet = setOf("s2")) }
            storeA.applyRemoteState(storeB.encodeState())
            val mergedAtomicA = atomicA.state.first { it.atomicMap == mapOf("y" to 2) }
            assertEquals(mapOf("y" to 2), mergedAtomicA.atomicMap)
            assertEquals(setOf("s2"), mergedAtomicA.atomicSet)

            storeA.close()
            storeB.close()
        }

        test("keeps cleared maps and sets with non-empty defaultValue empty across restarts and syncs.") {
            val durable = InMemoryDurableStore()
            val storeA = newStore(durable = durable)
            val key =
                SettingsKey(
                    name = "non-empty-default",
                    serializer = NonEmptyDefaultCollections.serializer(),
                    defaultValue = NonEmptyDefaultCollections(),
                )
            val sliceA = storeA.slice(key)
            assertEquals(mapOf("a" to 1, "b" to 2), sliceA.state.first().items)
            assertEquals(setOf("x", "y"), sliceA.state.first().tags)

            sliceA.update { NonEmptyDefaultCollections(items = emptyMap(), tags = emptySet()) }
            val clearedA = sliceA.state.first { it.items.isEmpty() && it.tags.isEmpty() }
            assertTrue(clearedA.items.isEmpty())
            assertTrue(clearedA.tags.isEmpty())
            storeA.close()

            val restarted = newStore(durable = durable)
            val restartedCleared =
                restarted.slice(key).state.first { it.items.isEmpty() && it.tags.isEmpty() }
            assertTrue(restartedCleared.items.isEmpty())
            assertTrue(restartedCleared.tags.isEmpty())

            val storeB = newStore()
            storeB.applyRemoteState(restarted.encodeState())
            val syncedCleared =
                storeB.slice(key).state.first { it.items.isEmpty() && it.tags.isEmpty() }
            assertTrue(syncedCleared.items.isEmpty())
            assertTrue(syncedCleared.tags.isEmpty())

            restarted.close()
            storeB.close()
        }

        test("persists localOnly scoped maps and sets across restarts.") {
            val durable = InMemoryDurableStore()
            val store = newStore(durable = durable)
            val key =
                SettingsKey(
                    name = "local-collections",
                    serializer = NonEmptyDefaultCollections.serializer(),
                    defaultValue = NonEmptyDefaultCollections(),
                    scopePolicy = SettingsScopePolicy.LocalOnly,
                )
            val slice = store.slice(key, SettingsScope.LocalOnly)
            slice.update {
                NonEmptyDefaultCollections(
                    items = mapOf("k" to 99),
                    tags = setOf("only"),
                )
            }
            store.close()

            val restarted = newStore(durable = durable)
            val reloaded = restarted.slice(key, SettingsScope.LocalOnly).state.first { it.items.containsKey("k") }
            assertEquals(mapOf("k" to 99), reloaded.items)
            assertEquals(setOf("only"), reloaded.tags)
            assertFalse(restarted.encodeState().isEmpty())

            restarted.close()
        }
    }

    testSuite("Descriptor validation") {
        test("rejects composite keys, localOnly in atomic or ORSet, and invalid annotations.") {
            val store = newStore()
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-key",
                        InvalidCompositeKeyMap.serializer(),
                        InvalidCompositeKeyMap(),
                    ),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-atomic-map",
                        InvalidLocalOnlyInAtomicMap.serializer(),
                        InvalidLocalOnlyInAtomicMap(),
                    ),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-orset",
                        InvalidLocalOnlyInOrSet.serializer(),
                        InvalidLocalOnlyInOrSet(),
                    ),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-dw-set",
                        InvalidDeleteWinsOnSet.serializer(),
                        InvalidDeleteWinsOnSet(),
                    ),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-aw-dw-map",
                        InvalidAddAndDeleteWinsOnMap.serializer(),
                        InvalidAddAndDeleteWinsOnMap(),
                    ),
                )
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(
                    SettingsKey(
                        "bad-atomic-aw-set",
                        InvalidAtomicAndAddWinsOnSet.serializer(),
                        InvalidAtomicAndAddWinsOnSet(),
                    ),
                )
            }

            store.close()
        }
    }
}
