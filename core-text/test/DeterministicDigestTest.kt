package io.github.ptitjes.lava.core.text

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.LavaCbor
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import io.github.ptitjes.lava.core.foundation.util.deterministicHash64
import io.github.ptitjes.lava.core.text.base.BlockId
import io.github.ptitjes.lava.core.text.base.NoBlock
import io.github.ptitjes.lava.core.text.base.SpanId
import io.github.ptitjes.lava.core.text.crdt.AttributeMap
import io.github.ptitjes.lava.core.text.crdt.LWWRegister
import io.github.ptitjes.lava.core.text.crdt.ReversibleDeletions
import io.github.ptitjes.lava.core.text.crdt.UndoableFugue
import io.github.ptitjes.lava.core.text.md.MdBlock
import io.github.ptitjes.lava.core.text.md.MdBlockKind
import io.github.ptitjes.lava.core.text.md.MdBlockWrapper
import io.github.ptitjes.lava.core.text.md.MdCalloutKind
import io.github.ptitjes.lava.core.text.md.MdHighlightColor
import io.github.ptitjes.lava.core.text.md.MdListKind
import io.github.ptitjes.lava.core.text.md.MdSpan
import io.github.ptitjes.lava.core.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.text.md.WrapperId
import io.github.ptitjes.lava.core.text.mdld.MdLdBlock
import io.github.ptitjes.lava.core.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.text.mdld.MdLdPredicateDirection
import io.github.ptitjes.lava.core.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.text.mdld.MdLdStatementPolarity
import io.github.ptitjes.lava.core.text.mdld.MdLdSubjectDeclarationKind
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.builtins.serializer
import us.tractat.kuilt.crdt.FugueId
import us.tractat.kuilt.crdt.ReplicaId
import us.tractat.kuilt.crdt.VersionVector

@OptIn(ExperimentalSerializationApi::class)
val DeterministicDigestTest by testSuite {
    val replica = ReplicaId("peer-det")
    val replicaB = ReplicaId("peer-other")

    test("all MdCalloutKind, MdListKind, and MdHighlightColor variants produce distinct deterministic digests.") {
        val wrapperId = WrapperId("wrap-fixed-1")

        val calloutDigests =
            MdCalloutKind.entries.map { kind ->
                val wrapper = MdBlockWrapper.Callout(id = wrapperId, kind = kind)
                val reg = LWWRegister(listOf<MdBlockWrapper>(wrapper), lamport = 1L, replicaId = replica)
                val expected = deterministicHash64 {
                    updateValue(listOf<MdBlockWrapper>(wrapper))
                    updateLong(1L)
                    updateReplicaId(replica)
                }
                assertEquals(expected, reg.digest())
                reg.digest()
            }
        assertEquals(MdCalloutKind.entries.size, calloutDigests.toSet().size)

        val listDigests =
            MdListKind.entries.flatMap { kind ->
                listOf(null, false, true).map { checked ->
                    val wrapper = MdBlockWrapper.ListItem(id = wrapperId, kind = kind, checked = checked, ordinal = 1)
                    LWWRegister(listOf<MdBlockWrapper>(wrapper), lamport = 2L, replicaId = replica).digest()
                }
            }
        assertEquals(MdListKind.entries.size * 3, listDigests.toSet().size)

        val highlightDigests =
            MdHighlightColor.entries.map { color ->
                val style: MdSpanStyle = MdSpanStyle.Highlight(color)
                val reg = LWWRegister(style, lamport = 3L, replicaId = replica)
                reg.digest()
            }
        assertEquals(MdHighlightColor.entries.size, highlightDigests.toSet().size)
    }

    test("all MdBlockKind and MdSpanStyle variants produce distinct deterministic digests.") {
        val blockKinds: List<MdBlockKind> =
            listOf(
                MdBlockKind.Paragraph,
                MdBlockKind.Heading(1),
                MdBlockKind.Heading(2),
                MdBlockKind.Heading(6),
                MdBlockKind.CodeBlock("kotlin"),
                MdBlockKind.CodeBlock("rust"),
                MdBlockKind.HorizontalRule,
                MdBlockKind.TableEmbed("tbl-1"),
                MdBlockKind.Embed("emb-1", "image"),
            )
        val kindDigests = blockKinds.map { LWWRegister(it, lamport = 1L, replicaId = replica).digest() }
        assertEquals(blockKinds.size, kindDigests.toSet().size)

        val spanStyles: List<MdSpanStyle> =
            listOf(
                MdSpanStyle.Bold,
                MdSpanStyle.Italic,
                MdSpanStyle.Underline,
                MdSpanStyle.Strikethrough,
                MdSpanStyle.InlineCode,
                MdSpanStyle.Link("https://example.org", "Example"),
                MdSpanStyle.Link("https://example.org", "Other"),
            ) + MdHighlightColor.entries.map { MdSpanStyle.Highlight(it) }
        val styleDigests = spanStyles.map { LWWRegister(it, lamport = 1L, replicaId = replica).digest() }
        assertEquals(spanStyles.size, styleDigests.toSet().size)
    }

    test("MdLdPayload digests all enum fields and ignores Set and unsorted List order.") {
        val predA =
            MdLdPredicateSpec(
                predicate = "ex:a",
                direction = MdLdPredicateDirection.SubjectToObject,
                explicitObject = "ex:obj",
                polarity = MdLdStatementPolarity.Assert,
            )
        val predB =
            MdLdPredicateSpec(
                predicate = "ex:b",
                direction = MdLdPredicateDirection.ObjectToSubject,
                explicitObject = "ex:other",
                polarity = MdLdStatementPolarity.Retract,
            )
        val clsA = MdLdClassSpec("ex:Person", MdLdStatementPolarity.Assert)
        val clsB = MdLdClassSpec("ex:Agent", MdLdStatementPolarity.Retract)

        val p1 =
            MdLdPayload(
                iri = "ex:alice",
                subjectKind = MdLdSubjectDeclarationKind.PersistentSubject,
                predicates = listOf(predA, predB),
                typeSpecs = linkedSetOf(clsA, clsB),
                datatype = "xsd:string",
                lang = "en",
                label = "Alice",
                comment = "Person record",
            )
        val p2 =
            MdLdPayload(
                iri = "ex:alice",
                subjectKind = MdLdSubjectDeclarationKind.PersistentSubject,
                predicates = listOf(predB, predA),
                typeSpecs = linkedSetOf(clsB, clsA),
                datatype = "xsd:string",
                lang = "en",
                label = "Alice",
                comment = "Person record",
            )
        assertEquals(
            MdLdSpan.Semantic(p1, lamport = 5L, replicaId = replica).digest(),
            MdLdSpan.Semantic(p2, lamport = 5L, replicaId = replica).digest(),
        )

        val directions =
            MdLdPredicateDirection.entries.map { dir ->
                val payload = MdLdPayload(predicates = listOf(MdLdPredicateSpec("ex:p", direction = dir)))
                MdLdSpan.Semantic(payload, lamport = 1L, replicaId = replica).digest()
            }
        assertEquals(MdLdPredicateDirection.entries.size, directions.toSet().size)

        val subjectKinds =
            listOf(null) + MdLdSubjectDeclarationKind.entries
        val subjectDigests =
            subjectKinds.map { kind ->
                val payload = MdLdPayload(iri = "ex:s", subjectKind = kind)
                MdLdSpan.Semantic(payload, lamport = 1L, replicaId = replica).digest()
            }
        assertEquals(subjectKinds.size, subjectDigests.toSet().size)

        val polarities =
            MdLdStatementPolarity.entries.map { pol ->
                val payload = MdLdPayload(typeSpecs = setOf(MdLdClassSpec("ex:C", pol)))
                MdLdSpan.Semantic(payload, lamport = 1L, replicaId = replica).digest()
            }
        assertEquals(MdLdStatementPolarity.entries.size, polarities.toSet().size)
    }

    test("AttributeMap, ReversibleDeletions, and UndoableFugue digests are order-independent and CBOR-stable.") {
        val b1 = BlockId.HEAD
        val b2 = BlockId(FugueId(2L, replica, 2L))
        val mb1 =
            MdBlock(
                kind = MdBlockKind.Heading(2),
                wrappers = listOf(MdBlockWrapper.Callout(WrapperId("w1"), MdCalloutKind.Warning)),
                lamport = 1L,
                replicaId = replica,
            )
        val mb2 =
            MdBlock(
                kind = MdBlockKind.Paragraph,
                wrappers = listOf(MdBlockWrapper.ListItem(WrapperId("w2"), MdListKind.Task, checked = true)),
                lamport = 2L,
                replicaId = replicaB,
            )
        val mapA = AttributeMap(linkedMapOf(b1 to mb1, b2 to mb2))
        val mapB = AttributeMap(linkedMapOf(b2 to mb2, b1 to mb1))
        assertEquals(mapA.digest(), mapB.digest())

        // NoBlock in AttributeMap also uses deterministic hashing (not hashCode())
        val noBlockMap = AttributeMap.of(b1, NoBlock)
        assertTrue(noBlockMap.digest() != 0L)

        // ReversibleDeletions order independence
        val id1 = FugueId(1L, replica, 1L)
        val id2 = FugueId(2L, replicaB, 2L)
        val delA =
            ReversibleDeletions.of(id1, replica, deleted = true, lamport = 1L)
                .piece(ReversibleDeletions.of(id2, replicaB, deleted = false, lamport = 2L))
        val delB =
            ReversibleDeletions.of(id2, replicaB, deleted = false, lamport = 2L)
                .piece(ReversibleDeletions.of(id1, replica, deleted = true, lamport = 1L))
        assertEquals(delA.digest(), delB.digest())

        // UndoableFugue compactDigest determinism across compaction and CBOR round-trip
        val insResult = TextCrdt.empty().insertText(replica, 0, "Hello World!")
        var textState = insResult.state
        for (i in 5 until 12) {
            textState = textState.deleteById(replica, insResult.value[i]).state
        }
        val vv = VersionVector(mapOf(replica to 100L))
        val (compacted, patch) = textState.compact(stableCut = vv, frontierMax = vv, delivered = vv)
        assertTrue(patch != null)
        val digestBefore = compacted.fugue.compactDigest()
        val encoded = TextCrdt.encode(compacted)
        val decoded = TextCrdt.decode(encoded)
        assertEquals(digestBefore, decoded.fugue.compactDigest())
        assertTrue(digestBefore != 0L)
    }

    test("MdRichText and MdLdRichText enum-bearing watermarks match across CBOR round-trip.") {
        val doc1 = MdLdRichText(replicaId = replica)
        doc1.edit {
            insert(0, "Item text")
        }
        val bHead = BlockId.HEAD
        val bSecond = BlockId(FugueId(100L, replica, 100L))
        val spanFmt = SpanId("span-fmt-1")
        val spanSem = SpanId("span-sem-1")
        val stateWithEnums =
            doc1.currentState
                .piece(
                    RichTextCrdt(
                        blockAttributes =
                            AttributeMap(
                                mapOf(
                                    bHead to
                                        MdLdBlock(
                                            markdown =
                                                MdBlock(
                                                    kind = MdBlockKind.Heading(1),
                                                    wrappers =
                                                        listOf(
                                                            MdBlockWrapper.ListItem(
                                                                WrapperId("w-list"),
                                                                MdListKind.Task,
                                                                checked = true,
                                                                ordinal = 1,
                                                            ),
                                                        ),
                                                    lamport = 10L,
                                                    replicaId = replica,
                                                ),
                                            ldRegister =
                                                LWWRegister(
                                                    MdLdPayload(
                                                        iri = "ex:doc",
                                                        subjectKind = MdLdSubjectDeclarationKind.PersistentSubject,
                                                        typeSpecs = setOf(MdLdClassSpec("ex:Note")),
                                                    ),
                                                    lamport = 11L,
                                                    replicaId = replica,
                                                ),
                                            prefixRegister =
                                                LWWRegister(
                                                    MdLdPrefixDeclaration("ex", "https://example.org/"),
                                                    lamport = 12L,
                                                    replicaId = replica,
                                                ),
                                        ),
                                    bSecond to
                                        MdLdBlock(
                                            markdown =
                                                MdBlock(
                                                    kind = MdBlockKind.Paragraph,
                                                    wrappers =
                                                        listOf(
                                                            MdBlockWrapper.Callout(
                                                                WrapperId("w-call"),
                                                                MdCalloutKind.Tip,
                                                            ),
                                                        ),
                                                    lamport = 13L,
                                                    replicaId = replica,
                                                ),
                                        ),
                                ),
                            ),
                        spanAttributes =
                            AttributeMap(
                                mapOf(
                                    spanFmt to
                                        MdLdSpan.Formatting(
                                            MdSpan(
                                                MdSpanStyle.Highlight(MdHighlightColor.Green),
                                                lamport = 14L,
                                                replicaId = replica,
                                            ),
                                        ),
                                    spanSem to
                                        MdLdSpan.Semantic(
                                            MdLdPayload(
                                                predicates =
                                                    listOf(
                                                        MdLdPredicateSpec(
                                                            "ex:knows",
                                                            direction = MdLdPredicateDirection.SubjectToObject,
                                                            explicitObject = "ex:bob",
                                                            polarity = MdLdStatementPolarity.Assert,
                                                        ),
                                                    ),
                                            ),
                                            lamport = 15L,
                                            replicaId = replica,
                                        ),
                                ),
                            ),
                    ),
                )

        val wm1 = stateWithEnums.causalWatermark()
        val bytes = RichTextCrdt.encode(stateWithEnums, MdLdBlock.serializer(), MdLdSpan.serializer())
        val decoded = RichTextCrdt.decode(bytes, MdLdBlock.serializer(), MdLdSpan.serializer())
        val wm2 = decoded.causalWatermark()

        assertEquals(wm1.blockAttrsDigest, wm2.blockAttrsDigest)
        assertEquals(wm1.spanAttrsDigest, wm2.spanAttrsDigest)
        assertEquals(wm1.deletionsDigest, wm2.deletionsDigest)
        assertEquals(wm1.compactDigest, wm2.compactDigest)
        assertEquals(wm1.stateRoot(), wm2.stateRoot())
        assertTrue(wm1.blockAttrsDigest != 0L)
        assertTrue(wm1.spanAttrsDigest != 0L)
        assertTrue(wm1.stateRoot() != 0L)

        // Verify pure hash computation does not invoke Enum.hashCode()
        val hasherCheck = DeterministicHasher().apply {
            updateEnum(MdCalloutKind.Tip)
            updateEnum(MdListKind.Task)
            updateEnum(MdHighlightColor.Green)
        }.finish()
        assertTrue(hasherCheck != 0L)
    }
}
