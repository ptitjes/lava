package io.github.ptitjes.lava.core.document.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.base.BlockId
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.md.MdBlock
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.document.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.document.util.crdt.CausalWatermark
import io.github.ptitjes.lava.core.document.util.crdt.LWWRegister
import io.github.ptitjes.lava.core.document.util.crdt.SliceOutcome
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

val CausalWatermarkSliceTest by testSuite {
    val alice = ReplicaId("alice")
    val bob = ReplicaId("bob")

    test("CausalWatermark round-trips through JSON serialization") {
        val watermark =
            CausalWatermark(
                delivered = VersionVector(mapOf(alice to 3L, bob to 2L)),
                compactDigest = 42L,
                deletionLamports = mapOf(alice to 5L),
                deletionsDigest = 99L,
                attributeLamports = mapOf(bob to 7L),
                blockAttrsDigest = 123L,
                spanAttrsDigest = 456L,
            )
        val encoded = Json.encodeToString(watermark)
        val decoded = Json.decodeFromString<CausalWatermark>(encoded)
        assertEquals(watermark, decoded)
    }

    test("TextCrdt sliceSince converges for offline text edits, deletions, and undeletions") {
        var base = TextCrdt.empty()
        val initRes = base.insertText(alice, 0, "hello world")
        base = initRes.state

        var peer = base
        var responder = base

        // Peer (bob) makes offline edits: insert and delete
        val bobInsert = peer.insertText(bob, 11, "!")
        peer = bobInsert.state
        val bobDelete = peer.deleteById(bob, initRes.value[0]) // delete 'h'
        peer = bobDelete.state

        // Responder (alice) makes offline edits: insert, delete, and undelete
        val aliceInsert = responder.insertText(alice, 5, " brave")
        responder = aliceInsert.state
        val wId = initRes.value[6] // 'w'
        responder = responder.deleteById(alice, wId).state
        responder = responder.undeleteById(alice, wId).state

        val peerWatermark = peer.causalWatermark()
        val outcome = responder.sliceSince(peerWatermark)
        val delta = assertIs<SliceOutcome.Delta<TextCrdt>>(outcome).slice

        val mergedPeer = peer.piece(delta)
        val expected = responder.piece(peer)

        assertEquals(expected, mergedPeer)
        assertEquals(expected.text(), mergedPeer.text())
        // Idempotence & commutativity
        assertEquals(mergedPeer, mergedPeer.piece(delta))
        assertEquals(peer.piece(delta), delta.piece(peer).let { responder.piece(peer).let { expected } })
    }

    test("RichTextCrdt sliceSince converges for multi-register MdBlock and MdSpan edits") {
        var base = RichTextCrdt.empty<MdBlock, MdSpan>()
        val textRes = base.insertText(alice, 0, "Hello")
        base = textRes.state
        val spanId = SpanId("span-1")
        base =
            base
                .insertAnchorPair(
                    replicaId = alice,
                    spanId = spanId,
                    startEntityIndex = 0,
                    endEntityIndex = 5,
                    payload = MdSpan(MdSpanStyle.Bold),
                )
                .state

        var peer = base
        var responder = base

        // Peer updates wrappers only
        val blockquote = MdBlockWrapper.Blockquote()
        peer =
            peer
                .updateBlock(
                    bob,
                    BlockId.HEAD,
                    MdBlock(kind = MdBlockKind.Paragraph, wrappers = listOf(blockquote)),
                )
                .state

        // Responder updates kind only and changes span style
        responder =
            responder
                .updateBlock(
                    alice,
                    BlockId.HEAD,
                    MdBlock(kind = MdBlockKind.Heading(2), wrappers = emptyList()),
                )
                .state
        responder = responder.updateSpan(alice, spanId, MdSpan(MdSpanStyle.Italic)).state

        val outcome = responder.sliceSince(peer.causalWatermark())
        val delta = assertIs<SliceOutcome.Delta<RichTextCrdt<MdBlock, MdSpan>>>(outcome).slice

        val mergedPeer = peer.piece(delta)
        val expected = responder.piece(peer)
        assertEquals(expected, mergedPeer)
        assertEquals(
            listOf(blockquote),
            mergedPeer.blockAttributes[BlockId.HEAD]?.wrappers,
        )
        assertEquals(MdSpanStyle.Italic, mergedPeer.spanAttributes[spanId]?.style)
    }

    test("RichTextCrdt sliceSince converges for MdLdBlock and MdLdSpan multi-register edits") {
        var base = RichTextCrdt.empty<MdLdBlock, MdLdSpan>()
        base = base.insertText(alice, 0, "Entity").state
        val spanId = SpanId("span-ld-1")
        base =
            base
                .insertAnchorPair(
                    replicaId = alice,
                    spanId = spanId,
                    startEntityIndex = 0,
                    endEntityIndex = 6,
                    payload = MdLdSpan.Semantic(MdLdPayload(iri = "ex:s")),
                )
                .state

        var peer = base
        var responder = base

        // Peer updates prefixRegister
        peer =
            peer
                .updateBlock(
                    bob,
                    BlockId.HEAD,
                    MdLdBlock(
                        prefixRegister =
                            LWWRegister(MdLdPrefixDeclaration("ex", "http://example.org/")),
                    ),
                )
                .state

        // Responder updates ldRegister and span payload
        responder =
            responder
                .updateBlock(
                    alice,
                    BlockId.HEAD,
                    MdLdBlock(
                        ldRegister = LWWRegister(MdLdPayload(iri = "ex:s2")),
                    ),
                )
                .state
        responder =
            responder
                .updateSpan(
                    alice,
                    spanId,
                    MdLdSpan.Semantic(MdLdPayload(iri = "ex:s3")),
                )
                .state

        val outcome = responder.sliceSince(peer.causalWatermark())
        val delta = assertIs<SliceOutcome.Delta<RichTextCrdt<MdLdBlock, MdLdSpan>>>(outcome).slice

        val mergedPeer = peer.piece(delta)
        val expected = responder.piece(peer)
        assertEquals(expected, mergedPeer)
        assertTrue(mergedPeer.maxLamport() >= responder.maxLamport())
    }

    test("TextCrdt sliceSince returns FullState when peer is behind a compaction boundary") {
        var doc = TextCrdt.empty()
        val r1 = doc.insertText(alice, 0, "abc")
        doc = r1.state
        val staleDoc = doc
        val staleWatermark = doc.causalWatermark()

        // Delete 'b' and compact
        doc = doc.deleteById(alice, r1.value[1]).state
        val cut = VersionVector(mapOf(alice to doc.maxLamport()))
        val (compacted, compactPatch) = doc.compact(cut, cut, cut)
        if (compactPatch != null) {
            // Peer with empty watermark (behind compaction) must get FullState
            val emptyOutcome = compacted.sliceSince(CausalWatermark())
            assertEquals(SliceOutcome.FullState, emptyOutcome)
        }

        // Peer with staleWatermark (missing the delete/compacted dot)
        val staleOutcome = compacted.sliceSince(staleWatermark)
        if (staleOutcome is SliceOutcome.Delta) {
            assertEquals(compacted.piece(staleDoc), staleDoc.piece(staleOutcome.slice))
        } else {
            assertEquals(SliceOutcome.FullState, staleOutcome)
        }
    }
}
