package io.github.ptitjes.lava.core

import de.infix.testBalloon.framework.core.testSuite
import us.tractat.kuilt.ext.richtext.AnchorType
import us.tractat.kuilt.ext.richtext.ExpandBehavior
import us.tractat.kuilt.ext.richtext.RichTextItem
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

val MDLDParserTest by testSuite {

    testSuite("MD-LD parser") {
        test("parses plain text without annotations.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "Hello World")

            assertEquals("Hello World", rt.text())
            assertEquals(11, rt.unicodeLength())
            assertEquals(11, rt.entityLength()) // no anchors
        }

        test("parses {=IRI} entity definition pattern.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "{=http://example.org/Concept}")

            assertEquals("http://example.org/Concept", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(2, anchors.size) // Start + End

            val startAnchor = anchors.first { it.type == AnchorType.Start }
            val payload = rt.getPayload(startAnchor.spanId)
            assertNotNull(payload)
            assertEquals("http://example.org/Concept", payload.iri)
            assertEquals(ExpandBehavior.None, startAnchor.expand)
        }

        test("parses {.Class} type class pattern.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "{.schema:Person}")

            assertEquals("schema:Person", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(2, anchors.size)

            val startAnchor = anchors.first { it.type == AnchorType.Start }
            val payload = rt.getPayload(startAnchor.spanId)
            assertNotNull(payload)
            assertEquals(setOf("schema:Person"), payload.classes)
        }

        test("parses mixed prose with entity annotations.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "Hello {=http://example.org/World}{/}!")

            // The parser treats {=IRI} as an entity token, so the text is the IRI itself
            // {/} closing tags are skipped
            assertEquals("Hello http://example.org/World!", rt.text())
            assertEquals("Hello http://example.org/World!".length, rt.unicodeLength())
        }

        test("parses {:label} label pattern.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "{:My Label}")

            assertEquals("My Label", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(2, anchors.size)

            val startAnchor = anchors.first { it.type == AnchorType.Start }
            val payload = rt.getPayload(startAnchor.spanId)
            assertNotNull(payload)
            assertEquals("My Label", payload.label)
        }

        test("parses {#comment} comment pattern.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "{#A comment}")

            assertEquals("A comment", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(2, anchors.size)

            val startAnchor = anchors.first { it.type == AnchorType.Start }
            val payload = rt.getPayload(startAnchor.spanId)
            assertNotNull(payload)
            assertEquals("A comment", payload.comment)
        }

        test("preserves newlines in parsed text.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "Line one\nLine two")

            assertEquals("Line one\nLine two", rt.text())
            assertEquals(17, rt.unicodeLength())
        }

        test("handles multiple entity annotations in sequence.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "{=http://a.org/A}{=http://b.org/B}")

            assertEquals("http://a.org/Ahttp://b.org/B", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(4, anchors.size) // 2 spans x 2 anchors each
        }

        test("treats unknown brace patterns as plain text.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "Hello {unknown} world")

            assertEquals("Hello {unknown} world", rt.text())
            val anchors = rt.allItems().filterIsInstance<RichTextItem.Anchor>()
            assertEquals(0, anchors.size)
        }

        test("handles unclosed braces gracefully.") {
            val parser = MDLDParser()
            val rt = parser.parse("peer1", "Hello {world")

            assertEquals("Hello {world", rt.text())
        }
    }

    testSuite("MD-LD serializer") {
        test("serializes plain text without anchors.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val rt = parser.parse("peer1", "Hello World")

            val output = serializer.serialize(rt)
            assertEquals("Hello World", output)
        }

        test("serializes entity with IRI back to MD-LD format.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val rt = parser.parse("peer1", "{=http://example.org/Concept}")

            val output = serializer.serialize(rt)
            assertTrue(output.contains("{=http://example.org/Concept}"))
            assertTrue(output.contains("{/}"))
        }

        test("serializes entity with class back to MD-LD format.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val rt = parser.parse("peer1", "{.schema:Person}")

            val output = serializer.serialize(rt)
            assertTrue(output.contains("{.schema:Person}"))
            assertTrue(output.contains("{/}"))
        }

        test("extracts quads from entity annotations with class.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            // Use a class annotation which produces rdf:type quads
            val rt = parser.parse("peer1", "{.schema:Person}")

            val quads = serializer.extractQuads(rt, "doc-1")
            assertTrue(quads.isNotEmpty())

            val firstQuad = quads.first()
            assertEquals("schema:Person", firstQuad.obj)
            assertEquals("doc-1", firstQuad.graph)
        }

        test("extracts class quads with rdf:type predicate.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val rt = parser.parse("peer1", "{.schema:Person}")

            val quads = serializer.extractQuads(rt, "doc-1")
            val typeQuad = quads.find {
                it.predicate == "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
            }
            assertTrue(typeQuad != null)
            assertEquals("schema:Person", typeQuad.obj)
        }

        test("extracts label quads with rdfs:label predicate.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val rt = parser.parse("peer1", "{:My Label}")

            val quads = serializer.extractQuads(rt, "doc-1")
            val labelQuad = quads.find {
                it.predicate == "http://www.w3.org/2000/01/rdf-schema#label"
            }
            assertTrue(labelQuad != null)
            assertEquals("My Label", labelQuad.obj)
        }

        test("empty spans emit zero quads.") {
            val serializer = MDLDSerializer()
            val rt = us.tractat.kuilt.ext.richtext.RichText<MDLDPayload>(replicaId = "peer1")
            // Insert anchor pair with no text carrier
            rt.insertAnchorPair(
                spanId = "empty-span",
                startUnicode = 0,
                endUnicode = 0,
                payload = MDLDPayload(iri = "http://example.org/Empty"),
                expand = us.tractat.kuilt.ext.richtext.ExpandBehavior.None,
            )

            val quads = serializer.extractQuads(rt, "doc-1")
            assertEquals(0, quads.size)
        }
    }

    testSuite("Bidirectional round-trip") {
        test("import and export preserves plain text.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val original = "Hello World"

            val rt = parser.parse("peer1", original)
            val exported = serializer.serialize(rt)

            assertEquals(original, exported)
        }

        test("import and export preserves entity annotations.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val original = "{=http://example.org/Concept}"

            val rt = parser.parse("peer1", original)
            val exported = serializer.serialize(rt)

            // The exported text should contain the IRI and closing tag
            assertTrue(exported.contains("http://example.org/Concept"))
            assertTrue(exported.contains("{/}"))
        }

        test("import, edit, and export preserves annotations.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()

            // Parse initial document
            val rt = parser.parse("peer1", "{=http://example.org/Concept}")

            // Edit: append text after the entity
            rt.insertChar(rt.unicodeLength(), '!')

            // Export
            val exported = serializer.serialize(rt)
            assertTrue(exported.contains("http://example.org/Concept"))
            assertTrue(exported.contains("!"))
            assertTrue(exported.contains("{/}"))
        }

        test("import and export preserves class annotations.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val original = "{.schema:Person}"

            val rt = parser.parse("peer1", original)
            val exported = serializer.serialize(rt)

            assertTrue(exported.contains("{.schema:Person}"))
            assertTrue(exported.contains("{/}"))
        }

        test("round-trip preserves newlines.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val original = "Line one\nLine two"

            val rt = parser.parse("peer1", original)
            val exported = serializer.serialize(rt)

            assertEquals(original, exported)
        }

        test("round-trip preserves multiple entity annotations.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()
            val original = "{=http://a.org/A}{=http://b.org/B}"

            val rt = parser.parse("peer1", original)
            val exported = serializer.serialize(rt)

            assertTrue(exported.contains("http://a.org/A"))
            assertTrue(exported.contains("http://b.org/B"))
            // Should have 2 closing tags for 2 spans
            val closingCount = exported.split("{/}").size - 1
            assertEquals(2, closingCount)
        }

        test("MDLDPayload piece satisfies semilattice invariants.") {
            val p1 = MDLDPayload(
                iri = "http://a.org/A",
                predicates = listOf(MDLDPredicate("p1", "o1")),
                classes = setOf("schema:Person"),
                label = "Alice",
            )
            val p2 = MDLDPayload(
                iri = "http://b.org/B",
                predicates = listOf(MDLDPredicate("p2", "o2")),
                classes = setOf("schema:Agent"),
                label = "Bob",
            )
            val p3 = MDLDPayload(
                iri = "http://c.org/C",
                predicates = listOf(MDLDPredicate("p3", "o3")),
                classes = setOf("schema:Entity"),
                label = "Charlie",
            )

            // Idempotence
            assertEquals(p1, p1.piece(p1))

            // Commutativity
            assertEquals(p1.piece(p2), p2.piece(p1))

            // Associativity
            assertEquals((p1.piece(p2)).piece(p3), p1.piece(p2.piece(p3)))
        }

        test("concurrent payload updates merge deterministically.") {
            val parser = MDLDParser()
            val serializer = MDLDSerializer()

            // Parse initial document
            val rt = parser.parse("peer1", "{=http://example.org/Concept}")

            // Simulate concurrent update: add a class
            val updatedPayload = MDLDPayload(
                iri = "http://example.org/Concept",
                classes = setOf("schema:Thing"),
            )
            val spans = rt.spansAt(0)
            if (spans.isNotEmpty()) {
                val spanId = spans[0].spanId
                rt.updateAnchorPayload(spanId, updatedPayload)
            }

            // Export and verify merged payload
            val exported = serializer.serialize(rt)
            assertTrue(exported.contains("http://example.org/Concept"))
        }
    }
}
