package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.AccessRepository
import io.github.ptitjes.lava.core.repository.RootAccessPolicyState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import us.tractat.kuilt.ext.access.AccessRole

@Serializable
public data class RootAccessPolicyScreen(
    val rootId: String,
) : CircuitScreen

public sealed interface RootAccessPolicyUiEvent : CircuitUiEvent {
    public data class GrantRole(val userId: String, val role: AccessRole) : RootAccessPolicyUiEvent
    public data class RevokeRole(val userId: String) : RootAccessPolicyUiEvent
}

public data class RootAccessPolicyUiState(
    val rootId: String,
    val policy: RootAccessPolicyState = RootAccessPolicyState(rootId = ""),
    val isOwner: Boolean = true,
    val eventSink: (RootAccessPolicyUiEvent) -> Unit,
) : CircuitUiState

public class RootAccessPolicyPresenter(
    private val repository: AccessRepository,
    private val screen: RootAccessPolicyScreen,
    private val currentUserId: String,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<RootAccessPolicyUiState> {

    override fun present(scope: CoroutineScope): StateFlow<RootAccessPolicyUiState> {
        val eventSink: (RootAccessPolicyUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is RootAccessPolicyUiEvent.GrantRole -> {
                        repository.grantAccess(screen.rootId, event.userId, event.role)
                    }
                    is RootAccessPolicyUiEvent.RevokeRole -> {
                        repository.revokeAccess(screen.rootId, event.userId)
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            RootAccessPolicyUiState(
                rootId = screen.rootId,
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            repository.observePolicy(screen.rootId).collect { policy ->
                val userMember = policy.members.firstOrNull { it.userId == currentUserId }
                val isOwner = userMember?.role == AccessRole.Owner || policy.members.isEmpty()
                stateFlow.value = RootAccessPolicyUiState(
                    rootId = screen.rootId,
                    policy = policy,
                    isOwner = isOwner,
                    eventSink = eventSink,
                )
            }
        }

        return stateFlow.asStateFlow()
    }
}
