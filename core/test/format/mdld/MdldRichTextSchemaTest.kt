package io.github.ptitjes.lava.core.format.mdld

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.MdLdRichText
import io.github.ptitjes.lava.core.document.text.base.ExpandBehavior
import io.github.ptitjes.lava.core.document.text.base.SpanId
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.md.MdSpan
import io.github.ptitjes.lava.core.document.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.document.text.mdld.MdLdClassSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPayload
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateDirection
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateSpec
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSemanticRole
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.document.text.mdld.MdLdStatementPolarity
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSubjectDeclarationKind
import io.github.ptitjes.lava.core.document.text.setBlockLd
import io.github.ptitjes.lava.core.document.text.setBlockPrefix
import io.github.ptitjes.lava.core.document.text.setSemanticSpan
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val MdLdRichTextSchemaTest by testSuite {

    testSuite("MDLDPayload, MdLdBlock, and MdLdSpan CRDT join-semilattice laws") {
        test("MDLDPayload piece satisfies commutativity, associativity, idempotence, and Retract polarity resolution.") {
            val p1 = MdLdPayload(
                iri = "ex:alpha",
                subjectKind = MdLdSubjectDeclarationKind.PersistentSubject,
                predicates = listOf(
                    MdLdPredicateSpec("schema:name", MdLdPredicateDirection.SubjectToLiteral),
                ),
                typeSpecs = setOf(MdLdClassSpec("schema:Project")),
                datatype = "xsd:string",
                lang = "en",
                label = "Alpha",
            )
            val p2 = MdLdPayload(
                iri = "ex:beta",
                subjectKind = MdLdSubjectDeclarationKind.SoftObject,
                predicates = listOf(
                    MdLdPredicateSpec("schema:lead", MdLdPredicateDirection.SubjectToObject, explicitObject = "ex:alice"),
                ),
                typeSpecs = setOf(MdLdClassSpec("schema:Thing")),
                comment = "Project note",
            )
            val p3 = MdLdPayload(
                typeSpecs = setOf(
                    MdLdClassSpec("schema:Project", polarity = MdLdStatementPolarity.Retract),
                    MdLdClassSpec("prov:Entity", polarity = MdLdStatementPolarity.Assert),
                ),
            )

            // Idempotence
            assertEquals(p1, p1.piece(p1))
            assertEquals(p2, p2.piece(p2))
            assertEquals(p3, p3.piece(p3))

            // Commutativity
            assertEquals(p1.piece(p2), p2.piece(p1))
            assertEquals(p1.piece(p3), p3.piece(p1))
            assertEquals(p2.piece(p3), p3.piece(p2))

            // Associativity
            assertEquals((p1.piece(p2)).piece(p3), p1.piece(p2.piece(p3)))

            // Polarity invariant: asserts ∩ retracts = ∅ (Retract wins over Assert for schema:Project)
            val merged13 = p1.piece(p3)
            assertTrue(merged13.typeSpecs.none { it.classIri == "schema:Project" && it.polarity == MdLdStatementPolarity.Assert })
            assertTrue(merged13.typeSpecs.any { it.classIri == "schema:Project" && it.polarity == MdLdStatementPolarity.Retract })

            // Derived SemanticRole
            assertEquals(MdLdSemanticRole.Subject, p1.semanticRole)
            assertEquals(MdLdSemanticRole.Predicate, p2.semanticRole)
            assertEquals(MdLdSemanticRole.ClassAnnotation, p3.semanticRole)
        }

        test("MdLdBlock and MdLdSpan compose Stage 2 Markdown and Stage 3 Linked Data independently.") {
            val docA = MdLdRichText("peer-a")
            val docB = MdLdRichText("peer-b")
            val docC = MdLdRichText("peer-c")

            docA.edit(coalesce = false) {
                insert(0, "Project Alpha lead is Alice")
            }
            docB.piece(docA.currentState)
            docC.piece(docA.currentState)

            val firstBlockId = docA.currentRope.blocks.first().id

            // Peer A sets block Heading(1) and bolds "Project Alpha" (0..<13)
            docA.edit(coalesce = false) {
                val cur = blockById(firstBlockId)!!.attributes
                updateBlock(firstBlockId, cur.withKind(MdBlockKind.Heading(1)))
                addSpan(0..<13, MdLdSpan.Formatting(MdSpan(MdSpanStyle.Bold)), ExpandBehavior.Both)
            }
            // Peer B sets block LD {=ex:alpha .schema:Project} and semantic span on "Alice" (22..<27)
            val aliceSpanId = docB.edit(coalesce = false) {
                setBlockLd(
                    firstBlockId,
                    MdLdPayload(
                        iri = "ex:alpha",
                        subjectKind = MdLdSubjectDeclarationKind.PersistentSubject,
                        typeSpecs = setOf(MdLdClassSpec("schema:Project")),
                    ),
                )
                setSemanticSpan(
                    22..<27,
                    MdLdPayload(
                        iri = "ex:alice",
                        subjectKind = MdLdSubjectDeclarationKind.SoftObject,
                        predicates = listOf(MdLdPredicateSpec("schema:lead", MdLdPredicateDirection.SubjectToObject)),
                    ),
                )
            }
            // Peer C sets block prefix declaration [ex] <http://example.org/>
            docC.edit(coalesce = false) {
                setBlockPrefix(firstBlockId, MdLdPrefixDeclaration("ex", "http://example.org/"))
            }

            // 3-peer mesh sync
            docA.piece(docB.currentState)
            docA.piece(docC.currentState)
            docB.piece(docC.currentState)
            docB.piece(docA.currentState)
            docC.piece(docA.currentState)
            docC.piece(docB.currentState)

            assertEquals(docA.currentRope.blocks, docB.currentRope.blocks)
            assertEquals(docB.currentRope.blocks, docC.currentRope.blocks)
            assertEquals(docA.currentRope.spans, docB.currentRope.spans)
            assertEquals(docB.currentRope.spans, docC.currentRope.spans)

            val headAttrs = docA.currentRope.blockById(firstBlockId)!!.attributes
            assertEquals(MdBlockKind.Heading(1), headAttrs.kind)
            assertEquals("ex:alpha", headAttrs.ld?.iri)
            assertEquals(MdLdPrefixDeclaration("ex", "http://example.org/"), headAttrs.prefixDeclaration)
            assertNotNull(docA.currentRope.spanById(aliceSpanId))
        }

        test("deleting or replacing all carrier text of an MdLdSpan.Semantic span automatically removes the span in the same UndoGroup.") {
            val doc = MdLdRichText("peer-a")
            val pillSpanId = doc.edit(coalesce = false) {
                insert(0, "Hello Alice World")
                setSemanticSpan(
                    6..<11, // "Alice"
                    MdLdPayload(iri = "ex:alice", subjectKind = MdLdSubjectDeclarationKind.PersistentSubject),
                )
            }
            assertNotNull(doc.currentRope.spanById(pillSpanId))
            assertEquals(1, doc.currentRope.spans.size)

            // Delete "Alice" (6..<11) in a single transaction -> semantic span becomes empty and is auto-removed!
            doc.edit(coalesce = false) {
                delete(6..<11)
            }
            assertEquals("Hello  World", doc.currentRope.text())
            assertNull(doc.currentRope.spanById(pillSpanId))
            assertTrue(doc.currentRope.spans.isEmpty())

            // Single undo restores BOTH "Alice" carrier text AND the MdLdSpan.Semantic span!
            assertTrue(doc.undo())
            assertEquals("Hello Alice World", doc.currentRope.text())
            val restoredSpan = doc.currentRope.spanById(pillSpanId)
            assertNotNull(restoredSpan)
            assertEquals(6, restoredSpan.start)
            assertEquals(11, restoredSpan.end)

            // Redo re-deletes both
            assertTrue(doc.redo())
            assertEquals("Hello  World", doc.currentRope.text())
            assertNull(doc.currentRope.spanById(pillSpanId))
        }

        test("deleting text in localized region prunes only overlapping empty semantic spans while distant spans remain intact.") {
            val doc = MdLdRichText("peer-a")
            var spanParis: SpanId = SpanId.random()
            var spanTower: SpanId = SpanId.random()

            doc.edit(coalesce = false) {
                insert(0, "Alice visited Paris and saw the Eiffel Tower.")
                spanParis =
                    setSemanticSpan(
                        14..<19, // "Paris"
                        MdLdPayload(
                            iri = "wd:Q90",
                            subjectKind = MdLdSubjectDeclarationKind.SoftObject,
                        ),
                    )
                spanTower =
                    setSemanticSpan(
                        32..<44, // "Eiffel Tower"
                        MdLdPayload(
                            iri = "wd:Q243",
                            subjectKind = MdLdSubjectDeclarationKind.SoftObject,
                        ),
                    )
            }

            assertEquals(2, doc.currentRope.spans.size)

            // Delete "Paris" (14..<19)
            doc.edit(coalesce = false) {
                delete(14..<19)
            }

            assertEquals("Alice visited  and saw the Eiffel Tower.", doc.currentRope.text())
            assertEquals(1, doc.currentRope.spans.size)
            assertNull(doc.currentRope.spanById(spanParis))
            val towerSpan = doc.currentRope.spanById(spanTower)
            assertNotNull(towerSpan)
            assertEquals(27, towerSpan.start)
            assertEquals(39, towerSpan.end)

            // Undo restores Paris text and its semantic span
            assertTrue(doc.undo())
            assertEquals("Alice visited Paris and saw the Eiffel Tower.", doc.currentRope.text())
            assertEquals(2, doc.currentRope.spans.size)
            val restoredParis = doc.currentRope.spanById(spanParis)
            assertNotNull(restoredParis)
            assertEquals(14, restoredParis.start)
            assertEquals(19, restoredParis.end)
        }
    }
}
