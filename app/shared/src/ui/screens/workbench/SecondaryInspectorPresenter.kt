package io.github.ptitjes.lava.ui.screens.workbench

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.retained.collectAsRetainedState
import com.slack.circuit.runtime.CircuitUiEvent
import com.slack.circuit.runtime.CircuitUiState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.presence.CollaboratorRosterItem
import io.github.ptitjes.lava.core.presence.PresenceService
import io.github.ptitjes.lava.core.tree.BacklinkGroupState
import io.github.ptitjes.lava.core.tree.OutgoingReferenceState
import io.github.ptitjes.lava.core.tree.SemanticAssertionGroupState
import io.github.ptitjes.lava.core.tree.UnlinkedMentionItemState
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.editor.RealCollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.utils.retain
import kotlinx.coroutines.flow.flowOf

/**
 * Composite presenter and state producer managing secondary inspector panel state.
 *
 * Owns active tab selection, collapsible section expansion, lazy knowledge-graph flows (incoming
 * backlinks, outgoing references, semantic assertions, unlinked mentions) that subscribe to SQLite
 * queries only when the Secondary Inspector or Backlinks panel is open, and populates the
 * [InspectorTab.ROSTER] tab with live collaborators from [CollaboratorPresenceStateProducer].
 */
@Inject
public class SecondaryInspectorPresenter(
    private val searchQueryService: SearchQueryService,
    private val collaboratorPresenceProducer: CollaboratorPresenceStateProducer,
) {
    public constructor(
        searchQueryService: SearchQueryService,
        presenceService: PresenceService,
    ) : this(
        searchQueryService = searchQueryService,
        collaboratorPresenceProducer = RealCollaboratorPresenceStateProducer(presenceService),
    )

    public sealed interface Event : CircuitUiEvent {
        public data class SelectTab(val tab: InspectorTab) : Event

        public data class ToggleSection(val section: InspectorSection) : Event
    }

    public data class State(
        val activeTab: InspectorTab = InspectorTab.METADATA,
        val expandedSections: Set<InspectorSection> =
            setOf(
                InspectorSection.INCOMING_BACKLINKS,
                InspectorSection.OUTGOING_REFERENCES,
                InspectorSection.SEMANTIC_ASSERTIONS,
            ),
        val incomingBacklinks: List<BacklinkGroupState> = emptyList(),
        val outgoingReferences: List<OutgoingReferenceState> = emptyList(),
        val semanticAssertions: List<SemanticAssertionGroupState> = emptyList(),
        val unlinkedMentions: List<UnlinkedMentionItemState> = emptyList(),
        val collaborators: List<CollaboratorRosterItem> = emptyList(),
        val eventSink: (Event) -> Unit = {},
    ) : CircuitUiState

    @Composable
    public fun produce(
        currentDocId: String?,
        currentDocTitle: String?,
        currentDocText: String?,
        isInspectorVisible: Boolean,
        isBacklinksActive: Boolean = false,
    ): State {
        var activeTab by retain { mutableStateOf(InspectorTab.METADATA) }
        var expandedSections by retain {
            mutableStateOf(
                setOf(
                    InspectorSection.INCOMING_BACKLINKS,
                    InspectorSection.OUTGOING_REFERENCES,
                    InspectorSection.SEMANTIC_ASSERTIONS,
                ),
            )
        }

        val isKnowledgeGraphActive = isInspectorVisible || isBacklinksActive

        val incomingBacklinks by
            remember(isKnowledgeGraphActive, currentDocId) {
                    if (isKnowledgeGraphActive && currentDocId != null) {
                        searchQueryService.observeIncomingBacklinkGroups(
                            currentDocId.toDocId(),
                            emptyList(),
                        )
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val outgoingReferences by
            remember(isKnowledgeGraphActive, currentDocId, currentDocText) {
                    if (isKnowledgeGraphActive && currentDocId != null && currentDocText != null) {
                        searchQueryService.observeOutgoingReferences(
                            currentDocId.toDocId(),
                            currentDocText,
                        )
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val semanticAssertions by
            remember(isKnowledgeGraphActive, currentDocId) {
                    if (isKnowledgeGraphActive && currentDocId != null) {
                        searchQueryService.observeSemanticAssertionGroups(
                            currentDocId.toDocId(),
                            emptyList(),
                        )
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val unlinkedMentions by
            remember(isKnowledgeGraphActive, currentDocId, currentDocTitle) {
                    if (
                        isKnowledgeGraphActive &&
                            currentDocId != null &&
                            !currentDocTitle.isNullOrBlank()
                    ) {
                        searchQueryService.observeUnlinkedMentions(
                            currentDocId.toDocId(),
                            currentDocTitle,
                            emptyList(),
                        )
                    } else {
                        flowOf(emptyList())
                    }
                }
                .collectAsRetainedState(initial = emptyList())

        val presenceState =
            if (isInspectorVisible && currentDocId != null) {
                collaboratorPresenceProducer.produce(docId = currentDocId.toDocId())
            } else {
                null
            }
        val collaborators = presenceState?.collaborators ?: emptyList()

        return State(
            activeTab = activeTab,
            expandedSections = expandedSections,
            incomingBacklinks = incomingBacklinks,
            outgoingReferences = outgoingReferences,
            semanticAssertions = semanticAssertions,
            unlinkedMentions = unlinkedMentions,
            collaborators = collaborators,
            eventSink = { event ->
                when (event) {
                    is Event.SelectTab -> activeTab = event.tab
                    is Event.ToggleSection -> {
                        expandedSections =
                            if (expandedSections.contains(event.section)) {
                                expandedSections - event.section
                            } else {
                                expandedSections + event.section
                            }
                    }
                }
            },
        )
    }

    @Composable
    public operator fun invoke(
        currentDocId: String?,
        currentDocTitle: String?,
        currentDocText: String?,
        isInspectorVisible: Boolean,
        isBacklinksActive: Boolean = false,
    ): State =
        produce(
            currentDocId = currentDocId,
            currentDocTitle = currentDocTitle,
            currentDocText = currentDocText,
            isInspectorVisible = isInspectorVisible,
            isBacklinksActive = isBacklinksActive,
        )
}
