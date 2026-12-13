package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.storage.InMemoryDurableStore as LegacyInMemoryDurableStore
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import kotlin.jvm.JvmInline
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import us.tractat.kuilt.store.InMemoryDurableStore

@Serializable
private enum class Priority {
    LOW,
    MEDIUM,
    HIGH,
}

@JvmInline @Serializable private value class ItemKey(val raw: String)

@Serializable
private data class ScalarListsSettings(
    @FractionalOrder val strings: List<String> = listOf("a", "b", "c"),
    @FractionalOrder val ints: List<Int> = emptyList(),
    @FractionalOrder val priorities: List<Priority> = emptyList(),
    @FractionalOrder val keys: List<ItemKey> = emptyList(),
)

@Serializable private data class TaskMeta(val tag: String = "default")

@Serializable
private sealed interface TaskKind {
    @Serializable data object Simple : TaskKind

    @Serializable data class Timed(val minutes: Int) : TaskKind
}

@Serializable
private data class TaskItem(
    @ItemId val id: String,
    val title: String,
    val done: Boolean = false,
    val meta: TaskMeta = TaskMeta(),
    val kind: TaskKind = TaskKind.Simple,
    @LocalOnly val localNote: String = "",
)

@Serializable
private data class TaskBoardSettings(
    @FractionalOrder
    val tasks: List<TaskItem> =
        listOf(
            TaskItem(id = "t1", title = "First"),
            TaskItem(id = "t2", title = "Second"),
        ),
)

@Serializable private data class InvalidNonList(@FractionalOrder val items: Set<String> = emptySet())

@Serializable private data class InvalidCombined(@FractionalOrder @Atomic val items: List<String> = emptyList())

@Serializable private data class MissingIdItem(val name: String)

@Serializable private data class InvalidMissingId(@FractionalOrder val items: List<MissingIdItem> = emptyList())

@Serializable private data class MultipleIdItem(@ItemId val a: String, @ItemId val b: String)

@Serializable private data class InvalidMultipleId(@FractionalOrder val items: List<MultipleIdItem> = emptyList())

@Serializable private data class NonScalarIdItem(@ItemId val id: TaskMeta)

@Serializable private data class InvalidNonScalarId(@FractionalOrder val items: List<NonScalarIdItem> = emptyList())

private fun newStore(durableStore: InMemoryDurableStore = InMemoryDurableStore()): LavaSettingsStore =
    LavaSettingsStore(
        store = durableStore,
        identityStore = LavaIdentityStore(LegacyInMemoryDurableStore()),
        clock = Clock.System,
    )

val FractionalOrderSettingsTest by testSuite {
    testSuite("Persistence and convergence") {
        test("round-trips scalar and structured FractionalOrder lists and persists localOnly fields.") {
            val durable = InMemoryDurableStore()
            val store1 = newStore(durable)
            val scalarKey = SettingsKey("scalars", ScalarListsSettings.serializer(), ScalarListsSettings())
            val boardKey = SettingsKey("board", TaskBoardSettings.serializer(), TaskBoardSettings())

            val scalarSlice = store1.slice(scalarKey)
            scalarSlice.update {
                it.copy(
                    strings = listOf("x", "y"),
                    ints = listOf(10, 20),
                    priorities = listOf(Priority.HIGH, Priority.LOW),
                    keys = listOf(ItemKey("k1"), ItemKey("k2")),
                )
            }

            val boardSlice = store1.slice(boardKey)
            boardSlice.update {
                it.copy(
                    tasks =
                        listOf(
                            TaskItem(
                                "t2",
                                "Second updated",
                                done = true,
                                TaskMeta("work"),
                                TaskKind.Timed(30),
                                localNote = "secret2",
                            ),
                            TaskItem("t1", "First", localNote = "secret1"),
                        ),
                )
            }

            val store2 = newStore(durable)
            assertEquals(
                ScalarListsSettings(
                    strings = listOf("x", "y"),
                    ints = listOf(10, 20),
                    priorities = listOf(Priority.HIGH, Priority.LOW),
                    keys = listOf(ItemKey("k1"), ItemKey("k2")),
                ),
                store2.slice(scalarKey).state.first { it.strings == listOf("x", "y") },
            )
            assertEquals(
                listOf(
                    TaskItem(
                        "t2",
                        "Second updated",
                        done = true,
                        TaskMeta("work"),
                        TaskKind.Timed(30),
                        localNote = "secret2",
                    ),
                    TaskItem("t1", "First", localNote = "secret1"),
                ),
                store2.slice(boardKey).state.first { it.tasks.firstOrNull()?.id == "t2" }.tasks,
            )

            // Remote peer does not receive @LocalOnly fields
            val remote = newStore()
            remote.applyRemoteState(store1.encodeState())
            val remoteTasks = remote.slice(boardKey).state.first { it.tasks.firstOrNull()?.id == "t2" }.tasks
            assertEquals(listOf("t2", "t1"), remoteTasks.map { it.id })
            assertEquals(listOf("", ""), remoteTasks.map { it.localNote })

            store1.close()
            store2.close()
            remote.close()
        }

        test("converges concurrent inserts at the same position deterministically.") {
            val key = SettingsKey("scalars", ScalarListsSettings.serializer(), ScalarListsSettings())
            val peerA = newStore()
            val peerB = newStore()

            // Initial shared state: ["a", "c"]
            peerA.slice(key).update { it.copy(strings = listOf("a", "c")) }
            peerB.applyRemoteState(peerA.encodeState())

            // Both peers concurrently insert between "a" and "c"
            peerA.slice(key).update { it.copy(strings = listOf("a", "beta", "c")) }
            peerB.slice(key).update { it.copy(strings = listOf("a", "alpha", "c")) }

            val stateA = peerA.encodeState()
            val stateB = peerB.encodeState()
            peerA.applyRemoteState(stateB)
            peerB.applyRemoteState(stateA)

            val expected = peerA.slice(key).state.first { it.strings.size == 4 }.strings
            assertEquals(expected, peerB.slice(key).state.first { it.strings.size == 4 }.strings)
            assertEquals(listOf("a", "alpha", "beta", "c"), expected)

            peerA.close()
            peerB.close()
        }

        test("merges concurrent reorder and field edit and emits minimal order patches.") {
            val key = SettingsKey("board", TaskBoardSettings.serializer(), TaskBoardSettings())
            val peerA = newStore()
            val peerB = newStore()

            peerA.slice(key).update {
                it.copy(
                    tasks =
                        listOf(
                            TaskItem("t1", "One"),
                            TaskItem("t2", "Two"),
                            TaskItem("t3", "Three"),
                        ),
                )
            }
            peerB.applyRemoteState(peerA.encodeState())

            // Peer A moves t3 to the front: [t3, t1, t2]
            peerA.slice(key).update {
                it.copy(tasks = listOf(it.tasks[2], it.tasks[0], it.tasks[1]))
            }
            // Peer B edits t3's title in place: [t1, t2, t3(edited)]
            peerB.slice(key).update {
                it.copy(tasks = it.tasks.map { t -> if (t.id == "t3") t.copy(title = "Three edited") else t })
            }

            val stateA = peerA.encodeState()
            val stateB = peerB.encodeState()
            peerA.applyRemoteState(stateB)
            peerB.applyRemoteState(stateA)

            val merged = peerA.slice(key).state.first { it.tasks.firstOrNull()?.title == "Three edited" }.tasks
            assertEquals(merged, peerB.slice(key).state.first { it.tasks.firstOrNull()?.title == "Three edited" }.tasks)
            assertEquals(listOf("t3", "t1", "t2"), merged.map { it.id })
            assertEquals("Three edited", merged.first().title)

            peerA.close()
            peerB.close()
        }

        test("resolves concurrent delete vs field edit or reorder as delete-wins.") {
            val key = SettingsKey("board", TaskBoardSettings.serializer(), TaskBoardSettings())
            val peerA = newStore()
            val peerB = newStore()

            peerA.slice(key).update {
                it.copy(tasks = listOf(TaskItem("t1", "One"), TaskItem("t2", "Two")))
            }
            peerB.applyRemoteState(peerA.encodeState())

            // Peer A deletes t1
            peerA.slice(key).update { it.copy(tasks = it.tasks.filter { t -> t.id != "t1" }) }
            // Peer B edits t1 and reorders it
            peerB.slice(key).update {
                it.copy(tasks = listOf(TaskItem("t2", "Two"), TaskItem("t1", "One edited")))
            }

            val stateA = peerA.encodeState()
            val stateB = peerB.encodeState()
            peerA.applyRemoteState(stateB)
            peerB.applyRemoteState(stateA)

            assertEquals(listOf("t2"), peerA.slice(key).state.first { it.tasks.size == 1 }.tasks.map { it.id })
            assertEquals(listOf("t2"), peerB.slice(key).state.first { it.tasks.size == 1 }.tasks.map { it.id })

            peerA.close()
            peerB.close()
        }

        test("keeps cleared FractionalOrder list with non-empty default empty across restarts and sync.") {
            val durable = InMemoryDurableStore()
            val key = SettingsKey("scalars", ScalarListsSettings.serializer(), ScalarListsSettings())
            val store1 = newStore(durable)

            store1.slice(key).update { it.copy(strings = emptyList()) }
            assertEquals(emptyList(), store1.slice(key).state.value.strings)

            val restarted = newStore(durable)
            assertEquals(emptyList(), restarted.slice(key).state.first { it.strings.isEmpty() }.strings)

            val peer = newStore()
            peer.applyRemoteState(store1.encodeState())
            assertEquals(emptyList(), peer.slice(key).state.first { it.strings.isEmpty() }.strings)

            store1.close()
            restarted.close()
            peer.close()
        }
    }

    testSuite("Validation") {
        test("throws IllegalArgumentException on duplicate identities in update without mutating state.") {
            val key = SettingsKey("board", TaskBoardSettings.serializer(), TaskBoardSettings())
            val store = newStore()
            val slice = store.slice(key)
            val before = slice.state.first()

            assertFailsWith<IllegalArgumentException> {
                slice.update {
                    it.copy(tasks = listOf(TaskItem("dup", "A"), TaskItem("dup", "B")))
                }
            }
            assertEquals(before, slice.state.value)

            store.close()
        }

        test("rejects invalid FractionalOrder and ItemId declarations.") {
            val store = newStore()
            assertFailsWith<IllegalArgumentException> {
                store.slice(SettingsKey("inv1", InvalidNonList.serializer(), InvalidNonList()))
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(SettingsKey("inv2", InvalidCombined.serializer(), InvalidCombined()))
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(SettingsKey("inv3", InvalidMissingId.serializer(), InvalidMissingId()))
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(SettingsKey("inv4", InvalidMultipleId.serializer(), InvalidMultipleId()))
            }
            assertFailsWith<IllegalArgumentException> {
                store.slice(SettingsKey("inv5", InvalidNonScalarId.serializer(), InvalidNonScalarId()))
            }

            store.close()
        }
    }
}
