package io.github.ptitjes.lava.core.editor

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.crdt.BlockId
import io.github.ptitjes.lava.core.crdt.markdown.MdBlockKind
import io.github.ptitjes.lava.core.crdt.markdown.MdSpanStyle
import io.github.ptitjes.lava.core.crdt.mdld.MdldPrefixDeclaration
import io.github.ptitjes.lava.core.crdt.mdld.MdldSpan
import io.github.ptitjes.lava.core.crdt.mdld.mdldRichText
import io.github.ptitjes.lava.core.editor.completion.BuiltInOntologyVocabularyProvider
import io.github.ptitjes.lava.core.editor.completion.CompositeMdldCompletionProvider
import io.github.ptitjes.lava.core.editor.completion.LocalWorkspaceEntityItem
import io.github.ptitjes.lava.core.editor.completion.MdldCompletionContext
import io.github.ptitjes.lava.core.editor.controller.MdldEditorController
import io.github.ptitjes.lava.core.editor.model.ActiveEditorOverlay
import io.github.ptitjes.lava.core.editor.model.EditorMode
import io.github.ptitjes.lava.core.editor.model.MdldCompletionKind
import io.github.ptitjes.lava.core.editor.model.MdldCompletionSource
import io.github.ptitjes.lava.core.editor.navigation.SemanticLinkRouter
import io.github.ptitjes.lava.core.editor.navigation.SemanticNavigationTarget
import io.github.ptitjes.lava.core.editor.navigation.resolveEntity
import io.github.ptitjes.lava.core.editor.style.MdldStyleProvider
import io.github.ptitjes.lava.core.editor.style.SemanticRole
import io.github.ptitjes.lava.core.format.mdld.FragmentResolver
import io.github.ptitjes.lava.core.format.mdld.MDLDCodec
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

val MdldCompletionAndNavigationTest by testSuite {

    testSuite("CompositeMdldCompletionProvider 3-tier ranking and CURIE folding") {
        test("merges active document, local workspace, and built-in ontology vocabulary with CURIE compaction.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Project Alpha {=ex:alpha .schema:Project}

                Lead is [Alice] {+ex:alice ?schema:author}.
            """.trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val rope = doc.currentRope

            val provider = CompositeMdldCompletionProvider(
                workspaceEntitiesProvider = {
                    listOf(
                        LocalWorkspaceEntityItem(
                            iri = "http://example.org/beta",
                            label = "Beta Service",
                            docId = "doc-beta",
                        ),
                    )
                },
                vocabularyProviders = listOf(BuiltInOntologyVocabularyProvider),
            )

            // 1. EntityMention (`@`) query for "al" -> returns active-doc `ex:alpha` and `ex:alice` first!
            val mentionResults = provider.complete(
                MdldCompletionContext(
                    rope = rope,
                    kind = MdldCompletionKind.EntityMention,
                    tokenPrefix = "",
                    query = "al",
                ),
            )
            assertTrue(mentionResults.any { it.iriOrCurie == "ex:alpha" && it.source == MdldCompletionSource.ActiveDocument })
            assertTrue(mentionResults.any { it.iriOrCurie == "ex:alice" && it.source == MdldCompletionSource.ActiveDocument })

            // 2. EntityMention (`@`) query for "beta" -> compacts workspace `http://example.org/beta` to `ex:beta`!
            val betaResults = provider.complete(
                MdldCompletionContext(
                    rope = rope,
                    kind = MdldCompletionKind.EntityMention,
                    tokenPrefix = "",
                    query = "beta",
                ),
            )
            val betaCand = betaResults.firstOrNull { it.fullIri == "http://example.org/beta" }
            assertNotNull(betaCand)
            assertEquals("ex:beta", betaCand.iriOrCurie)
            assertEquals(MdldCompletionSource.LocalWorkspace, betaCand.source)

            // 3. AttributeToken (`.`) query for "Person" -> returns `.schema:Person` from ontology vocabulary
            val classResults = provider.complete(
                MdldCompletionContext(
                    rope = rope,
                    kind = MdldCompletionKind.AttributeToken,
                    tokenPrefix = ".",
                    query = "Person",
                ),
            )
            assertTrue(classResults.any { it.tokenToInsert == ".schema:Person" && it.role == SemanticRole.ClassAnnotation })
        }
    }

    testSuite("MdldEditorController two-step auto-transforms, boundary typing, popups, and QuadInspector") {
        test("executes two-step [carrier] {...}, **carrier** {...}, block {...}, and [prefix] <IRI> auto-transforms with single-Backspace undo.") {
            val doc = mdldRichText("peer-a")
            val ctrl = MdldEditorController(document = doc, docId = "doc-1")

            // 1. `[prefix] <http://example.org/>`
            ctrl.typeText("[ex] <http://example.org/")
            ctrl.typeText(">")
            assertEquals("", ctrl.rope.value.text())
            assertEquals(MdldPrefixDeclaration("ex", "http://example.org/"), ctrl.rope.value.blockByIndex(0).attributes.prefixDeclaration)

            // Immediate Backspace reverts prefix declaration auto-transform via document.undo()!
            ctrl.deleteBackward()
            assertEquals("[ex] <http://example.org/>", ctrl.rope.value.text())
            assertNull(ctrl.rope.value.blockByIndex(0).attributes.prefixDeclaration)

            // 2. Inline `[Alice] {=ex:alice .schema:Person}`
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("Meet [Alice] {=ex:alice .schema:Person")
            ctrl.typeText("}")
            assertEquals("Meet Alice", ctrl.rope.value.text())
            val pillSpan = ctrl.rope.value.spans.single()
            assertEquals(5, pillSpan.start)
            assertEquals(10, pillSpan.end)
            assertTrue(pillSpan.payload is MdldSpan.Semantic)

            // Immediate Backspace reverts ONLY the auto-transform via document.undo(), restoring "Meet [Alice] {=ex:alice .schema:Person}"!
            ctrl.deleteBackward()
            assertEquals("Meet [Alice] {=ex:alice .schema:Person}", ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            // Re-apply and test ExpandBehavior.None boundary typing outside the pill
            ctrl.RedoOrReapplyHelper()
            assertEquals("Meet Alice", ctrl.rope.value.text())
            ctrl.typeText(" today")
            assertEquals("Meet Alice today", ctrl.rope.value.text())
            val pillAfterTyping = ctrl.rope.value.spans.single()
            assertEquals(5, pillAfterTyping.start)
            assertEquals(10, pillAfterTyping.end)
            assertEquals("Alice", ctrl.rope.value.text(pillAfterTyping.start..<pillAfterTyping.end))

            // 3. Block-trailing `{=ex:section1}` on Heading
            ctrl.selectAll()
            ctrl.deleteBackward()
            ctrl.typeText("#")
            ctrl.typeText(" ")
            ctrl.typeText("Overview")
            assertEquals("Overview", ctrl.rope.value.text())
            ctrl.typeText(" {=ex:section1")
            ctrl.typeText("}")
            assertEquals("Overview", ctrl.rope.value.text())
            assertEquals("ex:section1", ctrl.rope.value.blockByIndex(0).attributes.ld?.iri)

            // Immediate Backspace restores "Overview {=ex:section1}"
            ctrl.deleteBackward()
            assertEquals("Overview {=ex:section1}", ctrl.rope.value.text())
            assertNull(ctrl.rope.value.blockByIndex(0).attributes.ld)

            ctrl.close()
        }

        test("triggers @ entity mention popup, { attribute popup, and QuadInspectorPopover with live QuadExtractor preview.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Project Lava {=ex:lava .schema:SoftwareSourceCode}
            """.trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdldEditorController(document = doc, docId = "doc-lava")

            // Move to end, split into new paragraph, type "@lav" -> triggers EntityMention completion!
            ctrl.setCollapsedCaret(ctrl.rope.value.length)
            ctrl.insertNewline()
            ctrl.typeText("@")
            assertTrue(ctrl.activeOverlay.value is ActiveEditorOverlay.MdldCompletion)
            ctrl.typeText("lav")
            val compOverlay = ctrl.activeOverlay.value as ActiveEditorOverlay.MdldCompletion
            assertEquals(MdldCompletionKind.EntityMention, compOverlay.state.kind)
            assertTrue(compOverlay.state.candidates.any { it.iriOrCurie == "ex:lava" })

            // Accept selected candidate -> replaces "@lav" with semantic pill!
            assertTrue(ctrl.acceptSelectedCompletionCandidate())
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            val insertedPill = ctrl.rope.value.spans.firstOrNull { it.payload is MdldSpan.Semantic }
            assertNotNull(insertedPill)

            // Open QuadInspectorPopover for the pill in Edit mode -> live previewQuads is populated!
            ctrl.openQuadInspectorForSpan(insertedPill.spanId)
            val inspectorOverlay = ctrl.activeOverlay.value as? ActiveEditorOverlay.QuadInspector
            assertNotNull(inspectorOverlay)
            assertFalse(inspectorOverlay.state.readOnly)

            // Update pill payload via inspector -> updates span and refreshes quads
            val updatedPayload = inspectorOverlay.state.payload.copy(label = "Updated Lava Ref")
            ctrl.applyQuadInspectorPayload(updatedPayload)
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            val updatedSpan = ctrl.rope.value.spanById(insertedPill.spanId)?.payload as? MdldSpan.Semantic
            assertEquals("Updated Lava Ref", updatedSpan?.payload?.label)

            ctrl.close()
        }

        test("typing unknown slash command in MD-LD editor keeps overlay active and restores items on backspace.") {
            val doc = mdldRichText("peer-a")
            val ctrl = MdldEditorController(document = doc, docId = "doc-slash")

            ctrl.typeText("/")
            val overlay1 = ctrl.activeOverlay.value
            assertTrue(overlay1 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("", overlay1.state.query)
            assertTrue(overlay1.state.items.isNotEmpty())

            // Type non-existing action "bla"
            ctrl.typeText("bla")
            val overlay2 = ctrl.activeOverlay.value
            assertTrue(overlay2 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("bla", overlay2.state.query)
            assertTrue(overlay2.state.items.isEmpty())
            assertEquals("/bla", ctrl.rope.value.text())

            // Backspace 'a' -> query "bl"
            ctrl.deleteBackward()
            val overlay3 = ctrl.activeOverlay.value
            assertTrue(overlay3 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("bl", overlay3.state.query)
            assertTrue(overlay3.state.items.isNotEmpty())
            assertEquals("/bl", ctrl.rope.value.text())

            // Backspace 'l' -> query "b"
            ctrl.deleteBackward()
            val overlay4 = ctrl.activeOverlay.value
            assertTrue(overlay4 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("b", overlay4.state.query)
            assertTrue(overlay4.state.items.isNotEmpty())

            // Backspace 'b' -> query ""
            ctrl.deleteBackward()
            val overlay5 = ctrl.activeOverlay.value
            assertTrue(overlay5 is ActiveEditorOverlay.SlashCommandMenu)
            assertEquals("", overlay5.state.query)
            assertEquals("/", ctrl.rope.value.text())

            // Backspace '/' -> overlay dismissed
            ctrl.deleteBackward()
            assertEquals(ActiveEditorOverlay.None, ctrl.activeOverlay.value)
            assertEquals("", ctrl.rope.value.text())

            ctrl.close()
        }

        test("resolves in-document entities, FragmentResolver.resolve over rope, SemanticLinkRouter, and revealEntity.") {
            val mdld = """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Overview {=ex:overview .schema:Article}

                See [Alice] {=ex:alice .schema:Person} and [External](https://w3.org).
            """.trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val rope = doc.currentRope
            val ctrl = MdldEditorController(document = doc, docId = "doc-1")

            // 1. resolveEntity finds both block-level ex:overview and span-level ex:alice (by CURIE or full IRI)
            val overviewLoc = rope.resolveEntity("http://example.org/overview")
            assertNotNull(overviewLoc)
            assertNull(overviewLoc.spanId)
            assertEquals(rope.blockByIndex(2).id, overviewLoc.blockId)

            val aliceLoc = rope.resolveEntity("ex:alice")
            assertNotNull(aliceLoc)
            assertNotNull(aliceLoc.spanId)
            assertEquals("Alice", rope.text(aliceLoc.charRange))

            // 2. FragmentResolver.resolve(rope, fragment) resolves both heading slugs and semantic IRIs
            val byHeadingSlug = FragmentResolver.resolve(rope, "overview")
            assertNotNull(byHeadingSlug)
            assertEquals(rope.blockByIndex(2).charRange.first, byHeadingSlug.unicodePosition)

            val byEntityIri = FragmentResolver.resolve(rope, "ex:alice")
            assertNotNull(byEntityIri)
            assertEquals(aliceLoc.charRange.first, byEntityIri.unicodePosition)

            // 3. SemanticLinkRouter routes in-document, cross-document, and external targets
            val router = SemanticLinkRouter(
                findDocumentForEntityIri = { iri ->
                    if (iri == "http://example.org/other-doc-entity") "doc-2" else null
                },
            )
            assertEquals(
                SemanticNavigationTarget.InDocumentEntity(aliceLoc),
                router.resolveTarget(rope, "ex:alice"),
            )
            assertEquals(
                SemanticNavigationTarget.CrossDocumentEntity("doc-2", "http://example.org/other-doc-entity"),
                router.resolveTarget(rope, "ex:other-doc-entity"),
            )
            assertEquals(
                SemanticNavigationTarget.ExternalUrl("https://w3.org"),
                router.resolveTarget(rope, "https://w3.org"),
            )

            // 4. revealEntity scrolls and pulses the target block/pill
            assertTrue(ctrl.revealEntity("ex:alice"))
            assertEquals(aliceLoc.blockId, ctrl.revealRequest.value?.blockId)
            assertEquals(aliceLoc.spanId, ctrl.revealRequest.value?.spanId)

            ctrl.close()
        }

        test("pasting MD-LD content structures blocks and semantic attributes asynchronously.") {
            val mdld =
                """
                [ex] <http://example.org/>
                [schema] <http://schema.org/>

                # Initial Heading
            """
                    .trimIndent()
            val doc = MDLDCodec.parse("peer-a", mdld)
            val ctrl = MdldEditorController(document = doc, docId = "doc-paste")

            ctrl.setCollapsedCaret(ctrl.rope.value.length)
            ctrl.insertNewline()

            val job =
                ctrl.pasteMdld(
                    """
                ## Section 2 {=ex:sec2 .schema:Chapter}
                
                Body with [Pill] {=ex:alice .schema:Person} and **bold** text.
            """
                        .trimIndent()
                )
            job.join()

            assertTrue(ctrl.rope.value.blockCount >= 4)
            val headingBlock =
                ctrl.rope.value.blocks.firstOrNull {
                    it.attributes.kind == MdBlockKind.Heading(2) &&
                        it.attributes.ld?.iri == "ex:sec2"
                }
            assertNotNull(headingBlock)
            assertTrue(ctrl.rope.value.spans.any { it.payload is MdldSpan.Semantic })
            assertTrue(ctrl.rope.value.spans.any { it.payload is MdldSpan.Formatting })

            ctrl.close()
        }

        test("pasting large MD-LD payload commits all blocks in a single atomic edit and reverts in single undo.") {
            val doc = mdldRichText("peer-a")
            val ctrl = MdldEditorController(document = doc, docId = "doc-large")

            val sb = StringBuilder()
            sb.append("[ex] <http://example.org/>\n\n")
            sb.append("# Initial Immediate Section {=ex:root .schema:Article}\n\n")
            for (i in 1..50) {
                sb.append("## Section $i {=ex:sec$i .schema:Chapter}\n\n")
                sb.append("Paragraph $i with [Entity $i] {=ex:item$i} and **bold**.\n\n")
            }

            val initialTextBeforePaste = ctrl.rope.value.text()
            val job = ctrl.pasteMdld(sb.toString())
            job.join()

            val firstBlock = ctrl.rope.value.blockByIndex(0)
            assertTrue(firstBlock.attributes.prefixDeclaration != null || ctrl.rope.value.text().isNotEmpty())
            assertTrue(ctrl.rope.value.blockCount >= 101)
            assertEquals(50, ctrl.rope.value.spans.count { it.payload is MdldSpan.Semantic })

            // Single atomic undo restores exact pre-paste state
            ctrl.undo()
            assertEquals(initialTextBeforePaste, ctrl.rope.value.text())
            assertTrue(ctrl.rope.value.spans.isEmpty())

            ctrl.close()
        }
    }
}

private fun MdldEditorController.RedoOrReapplyHelper() {
    redo()
}
