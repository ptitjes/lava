package io.github.ptitjes.lava.ui.workbench

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.slack.circuit.retained.collectAsRetainedState
import dev.zacsweers.metro.Inject
import io.github.ptitjes.lava.core.foundation.toDocId
import io.github.ptitjes.lava.core.presence.PresenceDensity
import io.github.ptitjes.lava.core.sync.SyncCoordinator
import io.github.ptitjes.lava.core.tree.projection.SearchQueryService
import io.github.ptitjes.lava.ui.contracts.CollaboratorPresenceStateProducer
import io.github.ptitjes.lava.ui.contracts.DocumentOutlineRegistry
import io.github.ptitjes.lava.ui.contracts.InspectorSection
import io.github.ptitjes.lava.ui.contracts.InspectorTab
import io.github.ptitjes.lava.ui.contracts.SecondaryInspectorEvent
import io.github.ptitjes.lava.ui.contracts.SecondaryInspectorState
import io.github.ptitjes.lava.ui.contracts.TocSnapshot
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
internal class SecondaryInspectorPresenter(
    private val searchQueryService: SearchQueryService,
    private val collaboratorPresenceProducer: CollaboratorPresenceStateProducer,
    private val syncCoordinator: SyncCoordinator? = null,
    private val outlineRegistry: DocumentOutlineRegistry = DocumentOutlineRegistry(),
) {

    @Composable
    public fun produce(
        currentDocId: String?,
        currentDocTitle: String?,
        currentDocText: String?,
        isInspectorVisible: Boolean,
        isBacklinksActive: Boolean = false,
        isPresenceActive: Boolean = isInspectorVisible,
    ): SecondaryInspectorState {
        var activeTab by retain { mutableStateOf(InspectorTab.METADATA) }
        var expandedSections by retain { mutableStateOf(DEFAULT_EXPANDED_SECTIONS) }

        val isKnowledgeGraphActive = isInspectorVisible || isBacklinksActive
        val incomingBacklinks = observeIncomingBacklinks(isKnowledgeGraphActive, currentDocId)
        val outgoingReferences =
            observeOutgoingReferences(isKnowledgeGraphActive, currentDocId, currentDocText)
        val semanticAssertions = observeSemanticAssertions(isKnowledgeGraphActive, currentDocId)
        val unlinkedMentions =
            observeUnlinkedMentions(isKnowledgeGraphActive, currentDocId, currentDocTitle)

        val presenceState = observePresenceState(isPresenceActive, currentDocId)
        val collaborators = presenceState?.collaborators ?: emptyList()
        val presenceDensity = presenceState?.presenceDensity ?: PresenceDensity.FullAwareness
        val isIncognito = presenceState?.isIncognito ?: false
        val latestCommitAttribution =
            observeLatestCommitAttribution(isInspectorVisible, currentDocId)
        val tocSnapshot = observeTocSnapshot(currentDocId)

        return SecondaryInspectorState(
            activeTab = activeTab,
            expandedSections = expandedSections,
            incomingBacklinks = incomingBacklinks,
            outgoingReferences = outgoingReferences,
            semanticAssertions = semanticAssertions,
            unlinkedMentions = unlinkedMentions,
            collaborators = collaborators,
            presenceDensity = presenceDensity,
            isIncognito = isIncognito,
            latestCommitAttribution = latestCommitAttribution,
            toc = tocSnapshot.toc,
            tocTree = tocSnapshot.tocTree,
            activeTocEntry = tocSnapshot.activeTocEntry,
            eventSink = { event ->
                handleEvent(
                    event = event,
                    currentDocId = currentDocId,
                    onSetPresenceDensity = { presenceState?.onSetPresenceDensity?.invoke(it) },
                    onToggleIncognito = { presenceState?.onToggleIncognito?.invoke(it) },
                    onSelectTab = { activeTab = it },
                    onToggleSection = { section ->
                        expandedSections = expandedSections.toggle(section)
                    },
                )
            },
        )
    }

    private fun handleEvent(
        event: SecondaryInspectorEvent,
        currentDocId: String?,
        onSetPresenceDensity: (PresenceDensity) -> Unit,
        onToggleIncognito: (Boolean) -> Unit,
        onSelectTab: (InspectorTab) -> Unit,
        onToggleSection: (InspectorSection) -> Unit,
    ) {
        when (event) {
            is SecondaryInspectorEvent.SelectTab -> onSelectTab(event.tab)
            is SecondaryInspectorEvent.ToggleSection -> onToggleSection(event.section)
            is SecondaryInspectorEvent.SetPresenceDensity -> onSetPresenceDensity(event.density)
            is SecondaryInspectorEvent.ToggleIncognito -> onToggleIncognito(event.enabled)
            is SecondaryInspectorEvent.RevealHeading -> {
                if (currentDocId != null) {
                    outlineRegistry.revealHeading(currentDocId.toDocId(), event.blockId)
                }
            }
        }
    }

    private fun Set<InspectorSection>.toggle(section: InspectorSection): Set<InspectorSection> =
        if (contains(section)) this - section else this + section

    @Composable
    private fun observePresenceState(isActive: Boolean, currentDocId: String?) =
        if (isActive && currentDocId != null) {
            collaboratorPresenceProducer.produce(docId = currentDocId.toDocId())
        } else {
            null
        }

    @Composable
    private fun observeTocSnapshot(currentDocId: String?): TocSnapshot =
        remember(currentDocId, outlineRegistry) {
                if (currentDocId != null) {
                    outlineRegistry.observeTocSnapshot(currentDocId.toDocId())
                } else {
                    flowOf(TocSnapshot())
                }
            }
            .collectAsRetainedState(initial = TocSnapshot())
            .value

    @Composable
    private fun observeLatestCommitAttribution(isActive: Boolean, currentDocId: String?) =
        remember(isActive, currentDocId, syncCoordinator) {
                if (isActive && currentDocId != null && syncCoordinator != null) {
                    syncCoordinator.observeLatestCommitAttribution(currentDocId.toDocId())
                } else {
                    flowOf(null)
                }
            }
            .collectAsRetainedState(initial = null)
            .value

    @Composable
    private fun observeIncomingBacklinks(isActive: Boolean, currentDocId: String?) =
        remember(isActive, currentDocId) {
                if (isActive && currentDocId != null) {
                    searchQueryService.observeIncomingBacklinkGroups(
                        currentDocId.toDocId(),
                        emptyList(),
                    )
                } else {
                    flowOf(emptyList())
                }
            }
            .collectAsRetainedState(initial = emptyList())
            .value

    @Composable
    private fun observeOutgoingReferences(
        isActive: Boolean,
        currentDocId: String?,
        currentDocText: String?,
    ) =
        remember(isActive, currentDocId, currentDocText) {
                if (isActive && currentDocId != null && currentDocText != null) {
                    searchQueryService.observeOutgoingReferences(
                        currentDocId.toDocId(),
                        currentDocText,
                    )
                } else {
                    flowOf(emptyList())
                }
            }
            .collectAsRetainedState(initial = emptyList())
            .value

    @Composable
    private fun observeSemanticAssertions(isActive: Boolean, currentDocId: String?) =
        remember(isActive, currentDocId) {
                if (isActive && currentDocId != null) {
                    searchQueryService.observeSemanticAssertionGroups(
                        currentDocId.toDocId(),
                        emptyList(),
                    )
                } else {
                    flowOf(emptyList())
                }
            }
            .collectAsRetainedState(initial = emptyList())
            .value

    @Composable
    private fun observeUnlinkedMentions(
        isActive: Boolean,
        currentDocId: String?,
        currentDocTitle: String?,
    ) =
        remember(isActive, currentDocId, currentDocTitle) {
                if (isActive && currentDocId != null && !currentDocTitle.isNullOrBlank()) {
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
            .value

    @Composable
    public operator fun invoke(
        currentDocId: String?,
        currentDocTitle: String?,
        currentDocText: String?,
        isInspectorVisible: Boolean,
        isBacklinksActive: Boolean = false,
        isPresenceActive: Boolean = isInspectorVisible,
    ): SecondaryInspectorState =
        produce(
            currentDocId = currentDocId,
            currentDocTitle = currentDocTitle,
            currentDocText = currentDocText,
            isInspectorVisible = isInspectorVisible,
            isBacklinksActive = isBacklinksActive,
            isPresenceActive = isPresenceActive,
        )

    private companion object {
        val DEFAULT_EXPANDED_SECTIONS =
            setOf(
                InspectorSection.INCOMING_BACKLINKS,
                InspectorSection.OUTGOING_REFERENCES,
                InspectorSection.SEMANTIC_ASSERTIONS,
            )
    }
}
