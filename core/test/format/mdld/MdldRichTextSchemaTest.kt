package io.github.ptitjes.lava.core.format.mdld

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.MdSpan
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.mdld.MdldBlock
import io.github.ptitjes.lava.core.crdt.mdld.MdldPrefixDeclaration
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.crdt.mdld.removeSemanticSpan
import io.github.ptitjes.lava.core.crdt.mdld.setBlockLd
import io.github.ptitjes.lava.core.crdt.mdld.setBlockPrefix
import io.github.ptitjes.lava.core.crdt.mdld.setSemanticSpan
import io.github.ptitjes.lava.core.crdt.mdld.updateSemanticSpan
import io.github.ptitjes.lava.core.crdt.span.ExpandBehavior
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import us.tractat.kuilt.crdt.ReplicaId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val MdldRichTextSchemaTest by testSuite {

    testSuite("MDLDPayload, MdldBlock, and MdldSpan CRDT join-semilattice laws") {
        test("MDLDPayload piece satisfies commutativity, associativity, idempotence, and Retract polarity resolution.") {
            val p1 = MDLDPayload(
                iri = "ex:alpha",
                subjectKind = SubjectDeclarationKind.PersistentSubject,
                predicates = listOf(
                    MDLDPredicateSpec("schema:name", PredicateDirection.SubjectToLiteral),
                ),
                typeSpecs = setOf(MDLDClassSpec("schema:Project")),
                datatype = "xsd:string",
                lang = "en",
                label = "Alpha",
            )
            val p2 = MDLDPayload(
                iri = "ex:beta",
                subjectKind = SubjectDeclarationKind.SoftObject,
                predicates = listOf(
                    MDLDPredicateSpec("schema:lead", PredicateDirection.SubjectToObject, explicitObject = "ex:alice"),
                ),
                typeSpecs = setOf(MDLDClassSpec("schema:Thing")),
                comment = "Project note",
            )
            val p3 = MDLDPayload(
                typeSpecs = setOf(
                    MDLDClassSpec("schema:Project", polarity = StatementPolarity.Retract),
                    MDLDClassSpec("prov:Entity", polarity = StatementPolarity.Assert),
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
            assertTrue(merged13.typeSpecs.none { it.classIri == "schema:Project" && it.polarity == StatementPolarity.Assert })
            assertTrue(merged13.typeSpecs.any { it.classIri == "schema:Project" && it.polarity == StatementPolarity.Retract })

            // Derived SemanticRole
            assertEquals(SemanticRole.Subject, p1.semanticRole)
            assertEquals(SemanticRole.Predicate, p2.semanticRole)
            assertEquals(SemanticRole.ClassAnnotation, p3.semanticRole)
        }

        test("MdldBlock and MdldSpan compose Stage 2 Markdown and Stage 3 Linked Data independently.") {
            val docA = mdldRichText("peer-a")
            val docB = mdldRichText("peer-b")
            val docC = mdldRichText("peer-c")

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
                addSpan(0..<13, MdldSpan.Formatting(MdSpan(MdSpanStyle.Bold)), ExpandBehavior.Both)
            }
            // Peer B sets block LD {=ex:alpha .schema:Project} and semantic span on "Alice" (22..<27)
            val aliceSpanId = docB.edit(coalesce = false) {
                setBlockLd(
                    firstBlockId,
                    MDLDPayload(
                        iri = "ex:alpha",
                        subjectKind = SubjectDeclarationKind.PersistentSubject,
                        typeSpecs = setOf(MDLDClassSpec("schema:Project")),
                    ),
                )
                setSemanticSpan(
                    22..<27,
                    MDLDPayload(
                        iri = "ex:alice",
                        subjectKind = SubjectDeclarationKind.SoftObject,
                        predicates = listOf(MDLDPredicateSpec("schema:lead", PredicateDirection.SubjectToObject)),
                    ),
                )
            }
            // Peer C sets block prefix declaration [ex] <http://example.org/>
            docC.edit(coalesce = false) {
                setBlockPrefix(firstBlockId, MdldPrefixDeclaration("ex", "http://example.org/"))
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
            assertEquals(MdldPrefixDeclaration("ex", "http://example.org/"), headAttrs.prefixDeclaration)
            assertNotNull(docA.currentRope.spanById(aliceSpanId))
        }

        test("deleting or replacing all carrier text of an MdldSpan.Semantic span automatically removes the span in the same UndoGroup.") {
            val doc = mdldRichText("peer-a")
            val pillSpanId = doc.edit(coalesce = false) {
                insert(0, "Hello Alice World")
                setSemanticSpan(
                    6..<11, // "Alice"
                    MDLDPayload(iri = "ex:alice", subjectKind = SubjectDeclarationKind.PersistentSubject),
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

            // Single undo restores BOTH "Alice" carrier text AND the MdldSpan.Semantic span!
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
            val doc = mdldRichText("peer-a")
            var spanParis: io.github.ptitjes.lava.core.crdt.span.SpanId = io.github.ptitjes.lava.core.crdt.span.SpanId.random()
            var spanTower: io.github.ptitjes.lava.core.crdt.span.SpanId = io.github.ptitjes.lava.core.crdt.span.SpanId.random()

            doc.edit(coalesce = false) {
                insert(0, "Alice visited Paris and saw the Eiffel Tower.")
                spanParis =
                    setSemanticSpan(
                        14..<19, // "Paris"
                        MDLDPayload(
                            iri = "wd:Q90",
                            subjectKind = SubjectDeclarationKind.SoftObject,
                        ),
                    )
                spanTower =
                    setSemanticSpan(
                        32..<44, // "Eiffel Tower"
                        MDLDPayload(
                            iri = "wd:Q243",
                            subjectKind = SubjectDeclarationKind.SoftObject,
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
