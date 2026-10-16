package io.github.ptitjes.lava.core.settings

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.DefaultKeyedQuiltCbor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.piece

val SettingsTreeTest by testSuite {
    val repA = ReplicaId("peer-a")
    val repB = ReplicaId("peer-b")
    val repC = ReplicaId("peer-c")

    testSuite("CRDT laws") {
        test("satisfies commutativity, associativity, and idempotence.") {
            var a = SettingsTree()
            a = a.piece(a.setLeaf(repA, listOf("user", "theme"), SettingValue.Str("dark"), 10L))
            a = a.piece(a.addToSet(repA, listOf("user", "tags"), SettingValue.Str("v1")))

            var b = SettingsTree()
            b = b.piece(b.setLeaf(repB, listOf("user", "theme"), SettingValue.Str("light"), 20L))
            b = b.piece(b.setLeaf(repB, listOf("user", "fontSize"), SettingValue.IntVal(14), 21L))
            b = b.piece(b.addToSet(repB, listOf("user", "tags"), SettingValue.Str("v2")))

            var c = SettingsTree()
            c = c.piece(c.setLeaf(repC, listOf("user", "fontSize"), SettingValue.IntVal(16), 15L))
            c = c.piece(c.removeFromSet(repC, listOf("user", "tags"), SettingValue.Str("v1")))

            // Idempotence
            assertEquals(a, a.piece(a))
            assertEquals(b, b.piece(b))

            // Commutativity
            assertEquals(a.piece(b), b.piece(a))
            assertEquals(b.piece(c), c.piece(b))

            // Associativity
            assertEquals(a.piece(b).piece(c), a.piece(b.piece(c)))
        }

        test("resolves cross-type conflicts with Object > Set > Leaf precedence.") {
            val base = SettingsTree()
            val leafTree =
                base.piece(base.setLeaf(repA, listOf("user", "x"), SettingValue.Str("leaf"), 100L))
            val setTree =
                base.piece(base.addToSet(repB, listOf("user", "x"), SettingValue.Str("item")))
            val objTree =
                base.piece(base.setLeaf(repC, listOf("user", "x", "nested"), SettingValue.Bool(true), 1L))

            // Set > Leaf
            val leafVsSet = leafTree.piece(setTree)
            assertEquals(leafVsSet, setTree.piece(leafTree))
            assertEquals(setOf(SettingValue.Str("item")), leafVsSet.getSet(listOf("user", "x")))

            // Object > Set
            val setVsObj = setTree.piece(objTree)
            assertEquals(setVsObj, objTree.piece(setTree))
            assertEquals(SettingValue.Bool(true), setVsObj.getLeaf(listOf("user", "x", "nested")))

            // Object > Leaf
            val leafVsObj = leafTree.piece(objTree)
            assertEquals(leafVsObj, objTree.piece(leafTree))
            assertEquals(SettingValue.Bool(true), leafVsObj.getLeaf(listOf("user", "x", "nested")))
        }
    }

    testSuite("HLC & LWW") {
        test("advances HLC monotonically and breaks ties by ReplicaId.") {
            var tree = SettingsTree()
            assertEquals(100L, tree.nextHlc(100L))
            tree = tree.piece(tree.setLeaf(repA, listOf("user", "k"), SettingValue.Str("a"), 100L))
            assertEquals(101L, tree.nextHlc(50L))
            assertEquals(200L, tree.nextHlc(200L))

            // Tie-breaking: repB ("peer-b") > repA ("peer-a") at same timestamp
            val treeA =
                SettingsTree().let {
                    it.piece(it.setLeaf(repA, listOf("user", "k"), SettingValue.Str("fromA"), 100L))
                }
            val treeB =
                SettingsTree().let {
                    it.piece(it.setLeaf(repB, listOf("user", "k"), SettingValue.Str("fromB"), 100L))
                }
            assertEquals(SettingValue.Str("fromB"), treeA.piece(treeB).getLeaf(listOf("user", "k")))
            assertEquals(SettingValue.Str("fromB"), treeB.piece(treeA).getLeaf(listOf("user", "k")))
        }
    }

    testSuite("Key removal & ORSet") {
        test("removes keys and supports add-wins on concurrent put vs remove.") {
            var a = SettingsTree()
            a = a.piece(a.setLeaf(repA, listOf("device", "dev1", "scale"), SettingValue.DoubleVal(1.5), 10L))

            // Sync to B
            var b = SettingsTree().piece(a)

            // A removes dev1, B concurrently updates dev1
            val removePatch = a.removeKey(repA, listOf("device", "dev1"))
            a = a.piece(removePatch)
            assertNull(a.getNode(listOf("device", "dev1")))

            val updatePatch = b.setLeaf(repB, listOf("device", "dev1", "scale"), SettingValue.DoubleVal(2.0), 20L)
            b = b.piece(updatePatch)

            val merged = a.piece(b)
            assertEquals(SettingValue.DoubleVal(2.0), merged.getLeaf(listOf("device", "dev1", "scale")))
        }
    }

    testSuite("Serialization") {
        test("round-trips all SettingsNode variants and SettingValue types via DefaultKeyedQuiltCbor.") {
            var tree = SettingsTree()
            tree = tree.piece(tree.setLeaf(repA, listOf("bool"), SettingValue.Bool(true), 1L))
            tree = tree.piece(tree.setLeaf(repA, listOf("int"), SettingValue.IntVal(42), 2L))
            tree = tree.piece(tree.setLeaf(repA, listOf("long"), SettingValue.LongVal(123456789L), 3L))
            tree = tree.piece(tree.setLeaf(repA, listOf("double"), SettingValue.DoubleVal(3.14), 4L))
            tree = tree.piece(tree.setLeaf(repA, listOf("str"), SettingValue.Str("hello"), 5L))
            val listVal = SettingValue.ListVal(listOf(SettingValue.Str("a"), SettingValue.Str("b")))
            val objVal = SettingValue.ObjVal(mapOf("nested" to SettingValue.IntVal(7), "items" to listVal))
            tree = tree.piece(tree.setLeaf(repA, listOf("list"), listVal, 6L))
            tree = tree.piece(tree.setLeaf(repA, listOf("obj"), objVal, 6L))
            tree = tree.piece(tree.setLeaf(repA, listOf("null"), SettingValue.Null, 7L))
            tree = tree.piece(tree.addToSet(repA, listOf("set"), SettingValue.Str("item1")))
            tree = tree.piece(tree.setLeaf(repA, listOf("nested", "key"), SettingValue.Str("v"), 8L))

            val bytes = DefaultKeyedQuiltCbor.encodeToByteArray(SettingsTree.serializer(), tree)
            val decoded = DefaultKeyedQuiltCbor.decodeFromByteArray(SettingsTree.serializer(), bytes)

            assertEquals(tree, decoded)
            assertEquals(SettingValue.Bool(true), decoded.getLeaf(listOf("bool")))
            assertEquals(SettingValue.IntVal(42), decoded.getLeaf(listOf("int")))
            assertEquals(SettingValue.LongVal(123456789L), decoded.getLeaf(listOf("long")))
            assertEquals(SettingValue.DoubleVal(3.14), decoded.getLeaf(listOf("double")))
            assertEquals(SettingValue.Str("hello"), decoded.getLeaf(listOf("str")))
            assertEquals(listVal, decoded.getLeaf(listOf("list")))
            assertEquals(objVal, decoded.getLeaf(listOf("obj")))
            assertEquals(SettingValue.Null, decoded.getLeaf(listOf("null")))
            assertEquals(setOf(SettingValue.Str("item1")), decoded.getSet(listOf("set")))
            assertEquals(SettingValue.Str("v"), decoded.getLeaf(listOf("nested", "key")))
        }
    }
}
