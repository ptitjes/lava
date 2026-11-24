package io.github.ptitjes.lava.core.format.mdld

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.text.md.MdBlockKind
import io.github.ptitjes.lava.core.document.text.md.MdSpanStyle
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPredicateDirection
import io.github.ptitjes.lava.core.document.text.mdld.MdLdPrefixDeclaration
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSpan
import io.github.ptitjes.lava.core.document.text.mdld.MdLdSubjectDeclarationKind
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val MDLDCodecAndQuadExtractorTest by testSuite {

    testSuite("MDLDCodec layered over MarkdownCodec") {
        test("round-trips prefix declarations, block-trailing {...}, inline [carrier] {...}, and styled **carrier** {...}.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Project Lava {=ex:lava .schema:SoftwareSourceCode schema:name}

                Lead developer is [Alice] {+ex:alice ?schema:author .schema:Person} working on **CRDT Engine** {schema:about}.
            """.trimIndent()

            val doc = MDLDCodec.parse("peer-a", mdld)
            val rope = doc.currentView

            // Block 0: [ex] <http://example.org/>
            // Block 1: [schema] <http://schema.org/>
            // Block 2: # Project Lava {=ex:lava .schema:SoftwareSourceCode schema:name}
            // Block 3: Paragraph "Lead developer is Alice working on CRDT Engine."
            assertEquals(4, rope.blockCount)
            assertEquals(MdLdPrefixDeclaration("ex", "http://example.org/"), rope.blockByIndex(0).attributes.prefixDeclaration)
            assertEquals(MdLdPrefixDeclaration("schema", "http://schema.org/"), rope.blockByIndex(1).attributes.prefixDeclaration)

            val h1 = rope.blockByIndex(2)
            assertEquals(MdBlockKind.Heading(1), h1.attributes.kind)
            assertEquals("Project Lava", rope.text(h1.charRange))
            val h1Ld = h1.attributes.ld
            assertNotNull(h1Ld)
            assertEquals("ex:lava", h1Ld.iri)
            assertEquals(MdLdSubjectDeclarationKind.PersistentSubject, h1Ld.subjectKind)
            assertTrue(h1Ld.typeSpecs.any { it.classIri == "schema:SoftwareSourceCode" })
            assertTrue(h1Ld.predicates.any { it.predicate == "schema:name" && it.direction == MdLdPredicateDirection.SubjectToLiteral })

            val pBlock = rope.blockByIndex(3)
            assertEquals("Lead developer is Alice working on CRDT Engine.", rope.text(pBlock.charRange))
            val pSpans = rope.spansIn(pBlock.charRange)
            // Should have semantic span on "Alice", Bold formatting span on "CRDT Engine", and semantic span on "CRDT Engine"
            val semanticSpans = pSpans.filter { it.payload is MdLdSpan.Semantic }
            val formattingSpans = pSpans.filter { it.payload is MdLdSpan.Formatting }
            assertEquals(2, semanticSpans.size)
            assertEquals(1, formattingSpans.size)
            assertEquals("Alice", rope.text(semanticSpans[0].start..<semanticSpans[0].end))
            assertEquals("CRDT Engine", rope.text(semanticSpans[1].start..<semanticSpans[1].end))
            assertEquals("CRDT Engine", rope.text(formattingSpans[0].start..<formattingSpans[0].end))
            assertEquals(MdSpanStyle.Bold, (formattingSpans[0].payload as MdLdSpan.Formatting).style)

            // Round-trip serialize and re-parse
            val serialized = MDLDCodec.serialize(rope)
            assertTrue(serialized.contains("[ex] <http://example.org/>"))
            assertTrue(serialized.contains("# Project Lava {=ex:lava"))
            assertTrue(serialized.contains("[Alice] {+ex:alice"))
            assertTrue(serialized.contains("**CRDT Engine** {schema:about}"))

            val reparsed = MDLDCodec.parse("peer-b", serialized)
            assertEquals(rope.text(), reparsed.currentView.text())
            val quads1 = QuadExtractor.extractQuads(rope, "doc-1")
            val quads2 = QuadExtractor.extractQuads(reparsed.currentView, "doc-1")
            assertEquals(quads1, quads2)
        }

        test("parses code fence info-string LD, block-leading {...}, nested formatting in [carrier] {...}, and underscore IRIs without emphasis leakage.") {
            val mdld = """
                # {=ex:guide} Developer Guide {.ex:Document}

                See [**Alice_Smith**] {+ex:alice_smith ?ex:author_of} and [Lava](https://lava.dev) {ex:homepage}.

                ```kotlin {=ex:snippet .ex:CodeSnippet}
                val x = 42
                ```
            """.trimIndent()

            val doc = MDLDCodec.parse("peer-a", mdld)
            val rope = doc.currentView

            assertEquals(3, rope.blockCount)

            val h1 = rope.blockByIndex(0)
            assertEquals(MdBlockKind.Heading(1), h1.attributes.kind)
            assertEquals("Developer Guide", rope.text(h1.charRange))
            val h1Ld = h1.attributes.ld
            assertNotNull(h1Ld)
            assertEquals("ex:guide", h1Ld.iri)
            assertTrue("ex:Document" in h1Ld.classes)

            val p = rope.blockByIndex(1)
            assertEquals("See Alice_Smith and Lava.", rope.text(p.charRange))
            val pSpans = rope.spansIn(p.charRange)
            val semSpans = pSpans.filter { it.payload is MdLdSpan.Semantic }
            val fmtSpans = pSpans.filter { it.payload is MdLdSpan.Formatting }
            assertEquals(2, semSpans.size)
            assertEquals(2, fmtSpans.size)
            assertEquals("Alice_Smith", rope.text(semSpans[0].start..<semSpans[0].end))
            assertEquals("ex:alice_smith", (semSpans[0].payload as MdLdSpan.Semantic).payload.iri)
            assertEquals(MdSpanStyle.Bold, (fmtSpans[0].payload as MdLdSpan.Formatting).style)
            assertEquals("Lava", rope.text(semSpans[1].start..<semSpans[1].end))
            assertTrue((fmtSpans[1].payload as MdLdSpan.Formatting).style is MdSpanStyle.Link)

            val code = rope.blockByIndex(2)
            assertEquals(MdBlockKind.CodeBlock("kotlin"), code.attributes.kind)
            assertEquals("val x = 42", rope.text(code.charRange))
            val codeLd = code.attributes.ld
            assertNotNull(codeLd)
            assertEquals("ex:snippet", codeLd.iri)
            assertTrue("ex:CodeSnippet" in codeLd.classes)
        }

        test("round-trips inline predicates with explicit object IRIs and preserves extracted quads.") {
            val mdld =
                "# Introduction\n\nConflict-free replicated data types provide strong eventual consistency [Concept]{?schema:about <http://example.org/Concept>} for distributed systems."

            val doc = MDLDCodec.parse("peer-a", mdld)
            val quadsBefore = QuadExtractor.extractQuads(doc.currentView, "doc-crdt")
            assertEquals(1, quadsBefore.size)
            assertEquals("http://example.org/Concept", quadsBefore[0].obj)

            val serialized = MDLDCodec.serialize(doc.currentView)
            assertTrue(serialized.contains("{?schema:about <http://example.org/Concept>}"))

            val reparsed = MDLDCodec.parse("peer-b", serialized)
            val quadsAfter = QuadExtractor.extractQuads(reparsed.currentView, "doc-crdt")
            assertEquals(quadsBefore, quadsAfter)
        }
    }

    testSuite("QuadExtractor document-order CURIE expansion, subject scoping, and polarity retraction") {
        test("extracts quads in document order with CURIE expansion, fragment resolution, directional predicates, and retraction.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Project Lava {=ex:lava .schema:SoftwareApplication .schema:CreativeWork schema:name}

                 Maintained by [Alice] {+ex:alice ?schema:maintainer !schema:memberOf .schema:Person} in [#core] {=#core .ex:Module}.

                Deprecated tag [OldType] {=ex:lava -.schema:CreativeWork}.
            """.trimIndent()

            val doc = MDLDCodec.parse("peer-a", mdld)
            val quads = QuadExtractor.extractQuads(doc.currentView, "doc-lava")

            // 1. ex:lava rdf:type schema:SoftwareApplication (CreativeWork was retracted!)
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/lava" &&
                        it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" &&
                        it.obj == "http://schema.org/SoftwareApplication"
                },
            )
            assertFalse(
                quads.any {
                    it.subject == "http://example.org/lava" &&
                        it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" &&
                        it.obj == "http://schema.org/CreativeWork"
                },
            )

            // 2. ex:lava schema:name "Project Lava" (S -> L from heading carrier)
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/lava" &&
                        it.predicate == "http://schema.org/name" &&
                        it.obj == "Project Lava"
                },
            )

            // 3. SoftObject +ex:alice with ?schema:maintainer (S -> O: ex:lava -> ex:alice)
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/lava" &&
                        it.predicate == "http://schema.org/maintainer" &&
                        it.obj == "http://example.org/alice"
                },
            )

            // 4. Reverse !schema:memberOf (O -> S: ex:alice -> ex:lava)
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/alice" &&
                        it.predicate == "http://schema.org/memberOf" &&
                        it.obj == "http://example.org/lava"
                },
            )

            // 5. SoftObject .schema:Person attaches rdf:type to ex:alice without changing currentSubject
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/alice" &&
                        it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" &&
                        it.obj == "http://schema.org/Person"
                },
            )

            // 6. Fragment subject {=#core} resolves against currentSubjectBase ("http://example.org/lava#core")
            assertTrue(
                quads.any {
                    it.subject == "http://example.org/lava#core" &&
                        it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type" &&
                        it.obj == "http://example.org/Module"
                },
            )
        }
    }
}
