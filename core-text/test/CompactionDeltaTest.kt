package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.SliceOutcome
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import us.tractat.kuilt.crdt.FugueOp
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

val CompactionDeltaTest by testSuite {
    val alice = ReplicaId("alice")
    val bob = ReplicaId("bob")

    testSuite("Compaction patch delta minimality") {
        test("TextCrdt compact patch delta is minimal and does not contain surviving inserts.") {
            var state = TextCrdt.empty()
            val bodyRes = state.insertText(alice, 0, "A".repeat(2000))
            state = bodyRes.state
            val toDeleteRes = state.insertText(alice, state.entityCount, "xyz")
            state = toDeleteRes.state

            // Delete trailing "xyz" so none of its chars are live anchors of surviving inserts
            state = state.deleteByIds(alice, toDeleteRes.value).state
            val fullBeforeCompact = TextCrdt.encode(state)

            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)

            val deltaBytes = TextCrdt.encode(patch.delta)
            val fullAfterCompact = TextCrdt.encode(compacted)
            assertEquals(19, TextCrdt.encode(TextCrdt.empty()).size)
            assertTrue(fullBeforeCompact.isNotEmpty())

            // Applying compaction delta to prior state must match compacted state (Delta-Mutator Law)
            assertEquals(compacted, state.piece(patch.delta))

            // Delta must contain only FugueOp.Compact, never surviving Insert/Remove ops
            val deltaOps = patch.delta.baseSequence.operations().toList()
            assertTrue(
                deltaOps.all { it is FugueOp.Compact },
                "Expected compact delta to contain only FugueOp.Compact, got ${deltaOps.size} ops: " +
                    deltaOps.groupingBy { it::class.simpleName }.eachCount(),
            )
            assertTrue(
                deltaBytes.size < fullAfterCompact.size / 4,
                "Expected compact delta (${deltaBytes.size}B) to be much smaller than full state (${fullAfterCompact.size}B)",
            )
        }

        test("UndoableFugue compact does not bake uncompacted deletions into baseSequence as FugueOp.Remove.") {
            var state = TextCrdt.empty()
            val bodyRes = state.insertText(alice, 0, "Keep".repeat(200))
            state = bodyRes.state
            val bobRes = state.insertText(bob, state.entityCount, "temp")
            state = bobRes.state
            val stableDelRes = state.insertText(alice, state.entityCount, "gone")
            state = stableDelRes.state
            // Delete both stable ("gone" at end) and an unstable edit from bob ("temp")
            state = state.deleteByIds(alice, stableDelRes.value).state
            state = state.deleteByIds(bob, bobRes.value).state

            // Only alice's ops are in stableCut; bob's deletion MUST remain reversible in deletions
            val stable = VersionVector(mapOf(alice to 10_000L))
            val frontier = VersionVector(mapOf(alice to 10_000L, bob to 10_000L))
            val (compacted, patch) = state.compact(stable, frontier, frontier)
            assertNotNull(patch)

            val strayRemoves =
                compacted.baseSequence.operations().filterIsInstance<FugueOp.Remove<*>>().toList()
            assertTrue(
                strayRemoves.isEmpty(),
                "Expected no permanent FugueOp.Remove ops in baseSequence, got ${strayRemoves.size}: $strayRemoves",
            )
            // Bob's deletion must still be reversible via undelete
            val revived = compacted.undeleteByIds(bob, bobRes.value).state
            assertTrue(revived.text().endsWith("temp"))
            // Delta-Mutator Law
            assertEquals(compacted, state.piece(patch.delta))
        }

        test("RichTextCrdt compact patch delta is minimal for MdLdBlock and MdLdSpan.") {
            var state = RichTextCrdt.empty<MdLdBlock, MdLdSpan>()
            state = state.insertText(alice, 0, "Heading and content ".repeat(100)).state
            state =
                state
                    .updateBlock(
                        alice,
                        BlockId.HEAD,
                        MdLdBlock(
                            ldRegister = io.github.ptitjes.lava.core.text.crdt.LWWRegister(MdLdPayload(iri = "ex:doc")),
                        ),
                    )
                    .state
            val spanId = SpanId("s1")
            state =
                state
                    .insertAnchorPair(
                        alice,
                        spanId,
                        0,
                        5,
                        MdLdSpan.Semantic(MdLdPayload(iri = "ex:s1")),
                    )
                    .state
            val delRes = state.insertText(alice, state.entityCount, "del123")
            state = delRes.state
            state = state.deleteByIds(alice, delRes.value).state

            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)

            val emptyBytes =
                RichTextCrdt.encode(
                    RichTextCrdt.empty(),
                    MdLdBlock.serializer(),
                    MdLdSpan.serializer(),
                )
            val fullAfter =
                RichTextCrdt.encode(compacted, MdLdBlock.serializer(), MdLdSpan.serializer())
            val deltaBytes =
                RichTextCrdt.encode(patch.delta, MdLdBlock.serializer(), MdLdSpan.serializer())
            assertEquals(32, emptyBytes.size)
            assertEquals(1, patch.delta.baseSequence.operations().toList().size)

            assertEquals(compacted, state.piece(patch.delta))
            assertTrue(
                deltaBytes.size < fullAfter.size / 4,
                "Expected MdLd compact delta (${deltaBytes.size}B) to be much smaller than full state (${fullAfter.size}B)",
            )
            val mdEmptyBytes =
                RichTextCrdt.encode(
                    RichTextCrdt.empty(),
                    MdBlock.serializer(),
                    MdSpan.serializer(),
                )
            assertEquals(32, mdEmptyBytes.size)
        }
    }

    testSuite("Merging empty slice into compacted document") {
        test("piece with decoded empty RichTextCrdt into compacted state reports no change.") {
            var state = RichTextCrdt.empty<MdLdBlock, MdLdSpan>()
            state = state.insertText(alice, 0, "Hello world ".repeat(20)).state
            val delRes = state.insertText(alice, state.entityCount, "removed")
            state = delRes.state
            state = state.deleteByIds(alice, delRes.value).state
            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)

            val emptyBytes =
                RichTextCrdt.encode(
                    RichTextCrdt.empty(),
                    MdLdBlock.serializer(),
                    MdLdSpan.serializer(),
                )
            val decodedEmpty =
                RichTextCrdt.decode(emptyBytes, MdLdBlock.serializer(), MdLdSpan.serializer())
            val merged = compacted.piece(decodedEmpty)
            assertEquals(compacted, merged)

            val doc = MdLdRichText(replicaId = alice, initialState = compacted)
            assertFalse(doc.piece(decodedEmpty))

            // Also verify sliceSince converged watermark produces empty slice and merges as no-op
            val sliceOutcome = compacted.sliceSince(compacted.causalWatermark())
            val slice = assertIs<SliceOutcome.Delta<RichTextCrdt<MdLdBlock, MdLdSpan>>>(sliceOutcome).slice
            val sliceBytes = RichTextCrdt.encode(slice, MdLdBlock.serializer(), MdLdSpan.serializer())
            assertEquals(32, sliceBytes.size)
            assertFalse(doc.piece(RichTextCrdt.decode(sliceBytes, MdLdBlock.serializer(), MdLdSpan.serializer())))
        }

        test("routine local edit after compaction produces incremental sliceSince delta.") {
            var state = RichTextCrdt.empty<MdBlock, MdSpan>()
            state = state.insertText(alice, 0, "Paragraph text. ".repeat(100)).state
            val delRes = state.insertText(alice, state.entityCount, "temp")
            state = delRes.state
            state = state.updateBlock(alice, BlockId.HEAD, MdBlock(kind = MdBlockKind.Paragraph)).state
            val spanId = SpanId("sp")
            state = state.insertAnchorPair(alice, spanId, 0, 9, MdSpan(MdSpanStyle.Bold)).state
            state = state.deleteByIds(alice, delRes.value).state

            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)

            val persistedWatermark = compacted.causalWatermark()
            val edited = compacted.insertText(alice, compacted.entityCount, "!").state
            val outcome = edited.sliceSince(persistedWatermark)
            val slice = assertIs<SliceOutcome.Delta<RichTextCrdt<MdBlock, MdSpan>>>(outcome).slice

            val fullBytes = RichTextCrdt.encode(edited, MdBlock.serializer(), MdSpan.serializer())
            val sliceBytes = RichTextCrdt.encode(slice, MdBlock.serializer(), MdSpan.serializer())
            assertTrue(sliceBytes.size < fullBytes.size / 10)
            assertEquals(edited, compacted.piece(slice))
        }

        test("piece with empty slice after round-trip decode of compacted MdLd state reports no change.") {
            var state = RichTextCrdt.empty<MdLdBlock, MdLdSpan>()
            state = state.insertText(alice, 0, "Content ".repeat(30)).state
            val delRes = state.insertText(alice, state.entityCount, "obsolete")
            state = delRes.state
            state = state.deleteByIds(alice, delRes.value).state
            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)

            val persistedBytes =
                RichTextCrdt.encode(compacted, MdLdBlock.serializer(), MdLdSpan.serializer())
            val reloaded =
                RichTextCrdt.decode(persistedBytes, MdLdBlock.serializer(), MdLdSpan.serializer())
            val emptyBytes =
                RichTextCrdt.encode(
                    RichTextCrdt.empty(),
                    MdLdBlock.serializer(),
                    MdLdSpan.serializer(),
                )
            assertEquals(32, emptyBytes.size)
            val decodedEmpty =
                RichTextCrdt.decode(emptyBytes, MdLdBlock.serializer(), MdLdSpan.serializer())

            val doc = MdLdRichText(replicaId = alice, initialState = reloaded)
            assertFalse(doc.piece(decodedEmpty))
            assertEquals(reloaded, doc.currentState)
        }

        test("compacting the last remaining entities satisfies the Delta-Mutator Law and purges deletions.") {
            var state = TextCrdt.empty()
            val res = state.insertText(alice, 0, "ab")
            state = res.state
            state = state.deleteByIds(alice, res.value).state
            val cut = VersionVector(mapOf(alice to 10_000L))
            val (compacted, patch) = state.compact(cut, cut, cut)
            assertNotNull(patch)
            assertTrue(compacted.deletions.isEmpty())
            assertEquals(compacted, state.piece(patch.delta))
        }

        test("piece commutes for compacted state and deletion-only or attribute-only deltas.") {
            val bob = ReplicaId("bob")
            val cut = VersionVector(mapOf(alice to 10_000L, bob to 10_000L))

            // Deletion-only delta on TextCrdt
            var text = TextCrdt.empty()
            val inserted = text.insertText(alice, 0, "keep-dead")
            text = inserted.state
            val deadIds = inserted.value.takeLast(4)
            val bobDeletePatch = text.deleteByIds(bob, deadIds).patch
            assertEquals(0, bobDeletePatch.delta.baseSequence.size)
            assertTrue(bobDeletePatch.delta.deletions.isNotEmpty())

            val aliceDeleted = text.deleteByIds(alice, deadIds).state
            val (compactedText, textCompactPatch) = aliceDeleted.compact(cut, cut, cut)
            assertNotNull(textCompactPatch)
            assertEquals(
                compactedText.piece(bobDeletePatch.delta),
                bobDeletePatch.delta.piece(compactedText),
            )
            assertTrue(compactedText.piece(bobDeletePatch.delta).deletions.isEmpty())

            // Attribute-only delta on RichTextCrdt (span on compacted anchor pair)
            var rich = RichTextCrdt.empty<MdBlock, MdSpan>()
            rich = rich.insertText(alice, 0, "x").state
            val spanId = SpanId("dead-span")
            val anchorRes = rich.insertAnchorPair(alice, spanId, 0, 1, MdSpan(MdSpanStyle.Bold))
            rich = anchorRes.state
            val bobAttrPatch = rich.updateSpan(bob, spanId, MdSpan(MdSpanStyle.Italic)).patch
            assertEquals(0, bobAttrPatch.delta.baseSequence.size)
            assertTrue(bobAttrPatch.delta.spanAttributes.isNotEmpty())

            val (startId, endId) = anchorRes.value
            rich = rich.deleteByIds(alice, listOf(startId, endId)).state
            val (compactedRich, richCompactPatch) = rich.compact(cut, cut, cut)
            assertNotNull(richCompactPatch)
            assertEquals(
                compactedRich.piece(bobAttrPatch.delta),
                bobAttrPatch.delta.piece(compactedRich),
            )
            assertTrue(compactedRich.piece(bobAttrPatch.delta).spanAttributes.isEmpty())
        }
    }
}
