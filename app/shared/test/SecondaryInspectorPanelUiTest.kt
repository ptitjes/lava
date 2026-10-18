package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.circuit.InspectorSection
import io.github.ptitjes.lava.core.circuit.InspectorTab
import io.github.ptitjes.lava.core.circuit.WorkbenchScreen
import io.github.ptitjes.lava.core.circuit.WorkbenchUiEvent
import io.github.ptitjes.lava.core.circuit.WorkbenchUiState
import io.github.ptitjes.lava.core.repository.BacklinkGroupState
import io.github.ptitjes.lava.core.repository.BacklinkItemState
import io.github.ptitjes.lava.core.repository.OutgoingReferenceKind
import io.github.ptitjes.lava.core.repository.OutgoingReferenceState
import io.github.ptitjes.lava.core.repository.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.repository.SemanticAssertionItemState
import io.github.ptitjes.lava.core.repository.UnlinkedMentionItemState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val SecondaryInspectorPanelUiTest by testSuite {

    testSuite("Secondary Inspector Panel State Structure") {
        test("constructs analytical data state for all four sections.") {
            val events = mutableListOf<WorkbenchUiEvent>()

            val backlinkGroups = listOf(
                BacklinkGroupState(
                    sourceDocId = "doc-1",
                    sourceTitle = "Research Paper",
                    items = listOf(
                        BacklinkItemState(
                            sourceDocId = "doc-1",
                            sourceTitle = "Research Paper",
                            predicate = "lava:linksTo",
                            snippet = "See [Active Doc](lava:doc:doc-active) for details.",
                            line = 12,
                        )
                    )
                )
            )

            val outgoingRefs = listOf(
                OutgoingReferenceState(
                    target = "lava:doc:doc-target",
                    kind = OutgoingReferenceKind.DOCUMENT,
                    label = "Target Document",
                    line = 5,
                ),
                OutgoingReferenceState(
                    target = "https://kotlinlang.org",
                    kind = OutgoingReferenceKind.WEB_LINK,
                    label = "Kotlin Lang",
                    line = 8,
                )
            )

            val semanticAssertions = listOf(
                SemanticAssertionGroupState(
                    predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                    predicateLabel = "rdf:type",
                    assertions = listOf(
                        SemanticAssertionItemState(
                            subject = "lava:doc:doc-active",
                            predicate = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type",
                            obj = "Concept",
                            isSubject = true,
                        )
                    )
                )
            )

            val unlinkedMentions = listOf(
                UnlinkedMentionItemState(
                    sourceDocId = "doc-2",
                    sourceTitle = "Meeting Notes",
                    snippet = "We talked about Active Doc in the morning.",
                    matchedText = "Active Doc",
                    line = 3,
                    charOffset = 18,
                )
            )

            val state = WorkbenchUiState(
                activeScreen = WorkbenchScreen(),
                activeRootId = "root-1",
                activeDocId = "doc-active",
                isInspectorVisible = true,
                activeInspectorTab = InspectorTab.BACKLINKS,
                backlinkGroups = backlinkGroups,
                outgoingReferences = outgoingRefs,
                semanticAssertions = semanticAssertions,
                unlinkedMentions = unlinkedMentions,
                collapsedInspectorSections = emptySet(),
                collapsedBacklinkDocIds = emptySet(),
                eventSink = { events.add(it) },
            )

            assertEquals(1, state.backlinkGroups.size)
            assertEquals("Research Paper", state.backlinkGroups[0].sourceTitle)
            assertEquals(2, state.outgoingReferences.size)
            assertEquals(1, state.semanticAssertions.size)
            assertEquals("rdf:type", state.semanticAssertions[0].predicateLabel)
            assertEquals(1, state.unlinkedMentions.size)
            assertEquals("Active Doc", state.unlinkedMentions[0].matchedText)

            // Test toggling inspector section
            state.eventSink(WorkbenchUiEvent.ToggleInspectorSection(InspectorSection.INCOMING_BACKLINKS))
            assertEquals(1, events.size)
            assertTrue(events[0] is WorkbenchUiEvent.ToggleInspectorSection)

            // Test converting unlinked mention
            state.eventSink(
                WorkbenchUiEvent.ConvertUnlinkedMentionToLink(
                    mention = unlinkedMentions[0],
                    targetDocId = "doc-active"
                )
            )
            assertEquals(2, events.size)
            assertTrue(events[1] is WorkbenchUiEvent.ConvertUnlinkedMentionToLink)
        }
    }
}
