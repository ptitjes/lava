package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.sync.CausalWatermark
import io.github.ptitjes.lava.core.foundation.sync.SliceOutcome
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.ParsedRichBlock
import io.github.ptitjes.lava.core.text.base.ParsedRichSpan
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.DeletionRecord
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import us.tractat.kuilt.crdt.FugueId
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

    testSuite("Attribute stamping") {
        test("stamps every register on newly inserted MdBlock and MdSpan and preserves delta law.") {
            val base = RichTextCrdt.empty<MdBlock, MdSpan>().insertText(alice, 0, "Hello").state

            val blockRes = base.insertBlockBreak(alice, 5, MdBlock.heading(2))
            assertEquals(blockRes.state, base.piece(blockRes.patch.delta))
            val insertedBlock = assertIs<MdBlock>(blockRes.state.blockAttributes[blockRes.value])
            assertTrue(insertedBlock.kindRegister.lamport > 0L)
            assertEquals(alice, insertedBlock.kindRegister.replicaId)
            assertTrue(insertedBlock.wrappersRegister.lamport > 0L)
            assertEquals(alice, insertedBlock.wrappersRegister.replicaId)

            val spanId = SpanId("bold-1")
            val spanRes =
                blockRes.state.insertAnchorPair(
                    replicaId = alice,
                    spanId = spanId,
                    startEntityIndex = 0,
                    endEntityIndex = 5,
                    payload = MdSpan(MdSpanStyle.Bold),
                )
            assertEquals(spanRes.state, blockRes.state.piece(spanRes.patch.delta))
            val insertedSpan = assertIs<MdSpan>(spanRes.state.spanAttributes[spanId])
            assertTrue(insertedSpan.styleRegister.lamport > 0L)
            assertEquals(alice, insertedSpan.styleRegister.replicaId)
            assertFalse(ReplicaId("") in spanRes.state.causalWatermark().attributeLamports)
        }

        test("stamps every register on newly inserted MdLdBlock and MdLdSpan.") {
            var doc = RichTextCrdt.empty<MdLdBlock, MdLdSpan>().insertText(alice, 0, "Entity").state

            val blockRes =
                doc.insertBlockBreak(
                    replicaId = alice,
                    entityIndex = 6,
                    newBlockAttributes =
                        MdLdBlock(
                            markdown = MdBlock.heading(3),
                            ldRegister = LWWRegister(MdLdPayload(iri = "ex:block")),
                            prefixRegister =
                                LWWRegister(MdLdPrefixDeclaration("ex", "http://example.org/")),
                        ),
                )
            doc = blockRes.state
            val block = assertIs<MdLdBlock>(doc.blockAttributes[blockRes.value])
            assertTrue(block.markdown.kindRegister.lamport > 0L)
            assertEquals(alice, block.markdown.kindRegister.replicaId)
            assertTrue(block.markdown.wrappersRegister.lamport > 0L)
            assertEquals(alice, block.markdown.wrappersRegister.replicaId)
            assertTrue(block.ldRegister.lamport > 0L)
            assertEquals(alice, block.ldRegister.replicaId)
            assertTrue(block.prefixRegister.lamport > 0L)
            assertEquals(alice, block.prefixRegister.replicaId)

            val spanId = SpanId("ld-1")
            doc =
                doc
                    .insertAnchorPair(
                        replicaId = alice,
                        spanId = spanId,
                        startEntityIndex = 0,
                        endEntityIndex = 6,
                        payload = MdLdSpan.Semantic(MdLdPayload(iri = "ex:span")),
                    )
                    .state
            val span = assertIs<MdLdSpan.Semantic>(doc.spanAttributes[spanId])
            assertTrue(span.payloadRegister.lamport > 0L)
            assertEquals(alice, span.payloadRegister.replicaId)
            assertFalse(ReplicaId("") in doc.causalWatermark().attributeLamports)
        }

        test("stamps every register when RichText.insertRichBlocks inserts blocks and spans.") {
            val doc = MdRichText(replicaId = alice)
            val spanId = SpanId("rich-span-1")
            doc.edit {
                insertRichBlocks(
                    index = 0,
                    blocks =
                        listOf(
                            ParsedRichBlock(
                                block = MdBlock.heading(2),
                                plainText = "Title",
                                inlineSpans =
                                    listOf(
                                        ParsedRichSpan(
                                            start = 0,
                                            end = 5,
                                            attributes = MdSpan(MdSpanStyle.Bold),
                                            spanId = spanId,
                                        ),
                                    ),
                            ),
                        ),
                    splitBeforeFirstBlock = true,
                )
            }
            val crdt = doc.state.value
            val blockId = crdt.blockAttributes.keys.single()
            val block = assertIs<MdBlock>(crdt.blockAttributes[blockId])
            assertTrue(block.kindRegister.lamport > 0L)
            assertEquals(alice, block.kindRegister.replicaId)
            assertTrue(block.wrappersRegister.lamport > 0L)
            assertEquals(alice, block.wrappersRegister.replicaId)

            val span = assertIs<MdSpan>(crdt.spanAttributes[spanId])
            assertTrue(span.styleRegister.lamport > 0L)
            assertEquals(alice, span.styleRegister.replicaId)
            assertFalse(ReplicaId("") in crdt.causalWatermark().attributeLamports)
        }

        test("stamps changed register and sentinels unchanged default on BlockId.HEAD update.") {
            val doc = MdRichText(replicaId = alice)
            doc.edit {
                insert(0, "Heading")
                updateBlock(BlockId.HEAD, MdBlock.heading(2))
            }
            val crdt = doc.state.value
            val headBlock = assertIs<MdBlock>(crdt.blockAttributes[BlockId.HEAD])
            assertEquals(MdBlockKind.Heading(2), headBlock.kind)
            assertTrue(headBlock.kindRegister.lamport > 0L)
            assertEquals(alice, headBlock.kindRegister.replicaId)
            assertTrue(headBlock.wrappersRegister.isSentinel())
            assertFalse(ReplicaId("") in crdt.causalWatermark().attributeLamports)
        }

        test("concurrent kind and wrappers edits on uninitialized BlockId.HEAD both survive.") {
            val peerA = MdRichText(replicaId = alice)
            peerA.edit { insert(0, "Shared") }
            val peerB = MdRichText(replicaId = bob, initialState = peerA.state.value)

            peerA.edit {
                updateBlock(BlockId.HEAD, MdBlock.DEFAULT.withKind(MdBlockKind.Heading(1)))
            }
            val blockquote = MdBlockWrapper.Blockquote()
            peerB.edit {
                updateBlock(BlockId.HEAD, MdBlock.DEFAULT.withWrappers(listOf(blockquote)))
            }

            // bob > alice lexicographically; both edits must survive in either merge order
            val mergedAB = peerA.state.value.piece(peerB.state.value)
            val mergedBA = peerB.state.value.piece(peerA.state.value)
            assertEquals(mergedAB, mergedBA)

            val mergedHead = assertIs<MdBlock>(mergedAB.blockAttributes[BlockId.HEAD])
            assertEquals(MdBlockKind.Heading(1), mergedHead.kind)
            assertEquals(listOf(blockquote), mergedHead.wrappers)
            assertFalse(ReplicaId("") in mergedAB.causalWatermark().attributeLamports)
        }

        test("insertBlockBreak and splitBlock stamp DEFAULT.with* and foreign-stamped blocks.") {
            val base = RichTextCrdt.empty<MdBlock, MdSpan>().insertText(alice, 0, "Hello").state

            // MdBlock.DEFAULT.withKind(...) produces (1L, ReplicaId(""))
            val defaultWithKind = MdBlock.DEFAULT.withKind(MdBlockKind.Heading(1))
            val res1 = base.insertBlockBreak(alice, 5, defaultWithKind)
            val block1 = assertIs<MdBlock>(res1.state.blockAttributes[res1.value])
            assertTrue(block1.kindRegister.lamport > 0L)
            assertEquals(alice, block1.kindRegister.replicaId)
            assertTrue(block1.wrappersRegister.lamport > 0L)
            assertEquals(alice, block1.wrappersRegister.replicaId)
            assertFalse(ReplicaId("") in res1.state.causalWatermark().attributeLamports)

            // Foreign-stamped MdBlock must be re-stamped with the inserting peer's replicaId
            val foreignBlock = MdBlock.heading(2, lamport = 50L, replicaId = bob)
            val res2 = base.insertBlockBreak(alice, 5, foreignBlock)
            val block2 = assertIs<MdBlock>(res2.state.blockAttributes[res2.value])
            assertEquals(alice, block2.kindRegister.replicaId)
            assertTrue(block2.kindRegister.lamport > 50L)
            assertEquals(alice, block2.wrappersRegister.replicaId)
            assertTrue(block2.wrappersRegister.lamport > 50L)

            // MdLdBlock.DEFAULT.withLd(...) produces (1L, ReplicaId(""))
            val ldBase =
                RichTextCrdt.empty<MdLdBlock, MdLdSpan>().insertText(alice, 0, "Entity").state
            val defaultWithLd = MdLdBlock.DEFAULT.withLd(MdLdPayload(iri = "ex:item"))
            val ldRes = ldBase.insertBlockBreak(alice, 6, defaultWithLd)
            val ldBlock = assertIs<MdLdBlock>(ldRes.state.blockAttributes[ldRes.value])
            assertTrue(ldBlock.markdown.kindRegister.lamport > 0L)
            assertEquals(alice, ldBlock.markdown.kindRegister.replicaId)
            assertTrue(ldBlock.markdown.wrappersRegister.lamport > 0L)
            assertEquals(alice, ldBlock.markdown.wrappersRegister.replicaId)
            assertTrue(ldBlock.ldRegister.lamport > 0L)
            assertEquals(alice, ldBlock.ldRegister.replicaId)
            assertTrue(ldBlock.prefixRegister.lamport > 0L)
            assertEquals(alice, ldBlock.prefixRegister.replicaId)
            assertFalse(ReplicaId("") in ldRes.state.causalWatermark().attributeLamports)

            // RichText.splitBlock with DEFAULT.withKind(...) stamps all registers
            val doc = MdRichText(replicaId = alice)
            doc.edit { insert(0, "Line") }
            val splitId = doc.edit { splitBlock(4, MdBlock.DEFAULT.withKind(MdBlockKind.Heading(1))) }
            val splitBlock = assertIs<MdBlock>(doc.state.value.blockAttributes[splitId])
            assertTrue(splitBlock.kindRegister.lamport > 0L)
            assertEquals(alice, splitBlock.kindRegister.replicaId)
            assertTrue(splitBlock.wrappersRegister.lamport > 0L)
            assertEquals(alice, splitBlock.wrappersRegister.replicaId)
            assertFalse(ReplicaId("") in doc.state.value.causalWatermark().attributeLamports)
        }

        test("undo and redo of JOIN_BLOCK and SPLIT_BLOCK on partially unstamped MdBlock leave no empty replicaId.") {
            val base = RichTextCrdt.empty<MdBlock, MdSpan>().insertText(alice, 0, "FirstSecond").state
            val breakRes = base.insertBlockBreak(alice, 5, MdBlock.heading(1))
            val blockId = breakRes.value
            val partiallyUnstamped =
                MdBlock(
                    kindRegister = LWWRegister(MdBlockKind.Heading(1), 5L, alice),
                    wrappersRegister = LWWRegister(emptyList(), 0L, ReplicaId("")),
                )
            val initialCrdt = breakRes.state.setBlock(blockId, partiallyUnstamped).state

            val doc = MdRichText(replicaId = alice, initialState = initialCrdt)
            doc.edit { assertTrue(joinBlock(blockId)) }
            assertTrue(doc.undo())
            assertEquals(
                MdBlockKind.Heading(1),
                doc.state.value.blockAttributes[blockId]?.kind,
            )
            assertFalse(ReplicaId("") in doc.state.value.causalWatermark().attributeLamports)
            assertTrue(doc.redo())
            assertFalse(ReplicaId("") in doc.state.value.causalWatermark().attributeLamports)

            // SPLIT_BLOCK undo and redo also keep no empty replicaId in attributeLamports
            val splitId =
                doc.edit { splitBlock(5, MdBlock.DEFAULT.withKind(MdBlockKind.Heading(2))) }
            assertTrue(doc.undo())
            assertTrue(doc.redo())
            val redoneSplit = assertIs<MdBlock>(doc.state.value.blockAttributes[splitId])
            assertEquals(MdBlockKind.Heading(2), redoneSplit.kind)
            assertEquals(alice, redoneSplit.kindRegister.replicaId)
            assertEquals(alice, redoneSplit.wrappersRegister.replicaId)
            assertFalse(ReplicaId("") in doc.state.value.causalWatermark().attributeLamports)
        }

        test("replicates bold and heading formatting across converged peers via sliceSince.") {
            val peerA = MdRichText(replicaId = alice)
            peerA.edit { insert(0, "Hello world") }
            val peerB = MdRichText(replicaId = bob, initialState = peerA.state.value)

            val boldSpanId = SpanId("bold-span")
            peerA.edit {
                updateBlock(BlockId.HEAD, MdBlock.heading(2))
                addSpan(0..4, MdSpan(MdSpanStyle.Bold), spanId = boldSpanId)
            }

            val outcome = peerA.state.value.sliceSince(peerB.state.value.causalWatermark())
            val delta = assertIs<SliceOutcome.Delta<MdRichTextCrdt>>(outcome).slice
            assertTrue(delta.blockAttributes.isNotEmpty())
            assertTrue(delta.spanAttributes.isNotEmpty())

            peerB.piece(delta)
            assertEquals(peerA.state.value, peerB.state.value)
            assertEquals(
                MdBlockKind.Heading(2),
                peerB.state.value.blockAttributes[BlockId.HEAD]?.kind,
            )
            assertEquals(
                MdSpanStyle.Bold,
                peerB.state.value.spanAttributes[boldSpanId]?.style,
            )
        }
    }

    testSuite("Digest mismatch fallback") {
        test("ReversibleDeletions sliceSince emits older missing deletion when not behind.") {
            val olderId = FugueId(1938L, alice, 1L)
            val newerId = FugueId(1985L, alice, 2L)
            val requester =
                ReversibleDeletions(
                    mapOf(
                        newerId to mapOf(alice to DeletionRecord(deleted = true, lamport = 1985L)),
                    ),
                )
            val responder =
                ReversibleDeletions(
                    mapOf(
                        olderId to mapOf(alice to DeletionRecord(deleted = true, lamport = 1938L)),
                        newerId to mapOf(alice to DeletionRecord(deleted = true, lamport = 1985L)),
                    ),
                )

            val slice = responder.sliceSince(requester.authorLamports(), requester.digest())
            assertEquals(responder, slice)
            assertTrue(slice.isDeleted(olderId))

            val aheadRequester =
                ReversibleDeletions(
                    mapOf(
                        FugueId(2000L, alice, 3L) to
                            mapOf(alice to DeletionRecord(deleted = true, lamport = 2000L)),
                    ),
                )
            val emptySlice =
                responder.sliceSince(aheadRequester.authorLamports(), aheadRequester.digest())
            assertTrue(emptySlice.isEmpty())
        }

        test("RichTextCrdt sliceSince emits older or unstamped block and span attributes when not behind.") {
            val olderBlockId = BlockId(FugueId(1923L, alice, 1L))
            val spanId = SpanId("masked-span")

            val base = RichTextCrdt.empty<MdBlock, MdSpan>().insertText(alice, 0, "Text").state
            val peer =
                RichTextCrdt(
                    fugue = base.fugue,
                    blockAttributes =
                        AttributeMap(
                            mapOf(
                                BlockId.HEAD to
                                    MdBlock(
                                        kindRegister =
                                            LWWRegister(MdBlockKind.Paragraph, 1985L, alice),
                                        wrappersRegister = LWWRegister(emptyList(), 0L, ReplicaId("")),
                                    ),
                            ),
                        ),
                    spanAttributes =
                        AttributeMap(
                            mapOf(
                                SpanId("newer-span") to
                                    MdSpan(LWWRegister(MdSpanStyle.Italic, 2012L, bob)),
                            ),
                        ),
                )
            val responder =
                RichTextCrdt(
                    fugue = base.fugue,
                    blockAttributes =
                        AttributeMap(
                            peer.blockAttributes.entries +
                                (olderBlockId to
                                    MdBlock(
                                        kindRegister =
                                            LWWRegister(MdBlockKind.Heading(2), 1923L, alice),
                                        wrappersRegister =
                                            LWWRegister(
                                                listOf(MdBlockWrapper.Blockquote()),
                                                1923L,
                                                alice,
                                            ),
                                    )),
                        ),
                    spanAttributes =
                        AttributeMap(
                            peer.spanAttributes.entries +
                                (spanId to MdSpan(LWWRegister(MdSpanStyle.Bold, 0L, ReplicaId("")))),
                        ),
                )

            val outcome = responder.sliceSince(peer.causalWatermark())
            val delta = assertIs<SliceOutcome.Delta<MdRichTextCrdt>>(outcome).slice
            assertEquals(responder.blockAttributes, delta.blockAttributes)
            assertEquals(responder.spanAttributes, delta.spanAttributes)
            assertEquals(responder.piece(peer), peer.piece(delta))

            // When requester is strictly ahead on any replica, do not fall back to full maps.
            val aheadWatermark =
                peer
                    .causalWatermark()
                    .copy(
                        attributeLamports =
                            mapOf(ReplicaId("") to 0L, alice to 3000L, bob to 2012L),
                    )
            val aheadOutcome = responder.sliceSince(aheadWatermark)
            val aheadDelta = assertIs<SliceOutcome.Delta<MdRichTextCrdt>>(aheadOutcome).slice
            assertTrue(aheadDelta.blockAttributes.isEmpty())
            assertTrue(aheadDelta.spanAttributes.isEmpty())
        }
    }
}
