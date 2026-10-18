package io.github.ptitjes.lava.core.circuit

import io.github.ptitjes.lava.core.repository.ContactCardState
import io.github.ptitjes.lava.core.repository.IdentityRepository
import io.github.ptitjes.lava.core.repository.PairingPayloadState
import io.github.ptitjes.lava.core.repository.UserIdentityState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
public data object PeerKeyringScreen : CircuitScreen

public sealed interface PeerKeyringUiEvent : CircuitUiEvent {
    public data object StartPairing : PeerKeyringUiEvent
    public data object CancelPairing : PeerKeyringUiEvent
    public data class AddContact(val contact: ContactCardState) : PeerKeyringUiEvent
    public data class RemoveContact(val userId: String) : PeerKeyringUiEvent
}

public data class PeerKeyringUiState(
    val localUser: UserIdentityState? = null,
    val contacts: List<ContactCardState> = emptyList(),
    val isPairingActive: Boolean = false,
    val pairingPayload: PairingPayloadState? = null,
    val eventSink: (PeerKeyringUiEvent) -> Unit,
) : CircuitUiState

public class PeerKeyringPresenter(
    private val repository: IdentityRepository,
    private val screen: PeerKeyringScreen = PeerKeyringScreen,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Presenter<PeerKeyringUiState> {

    override fun present(scope: CoroutineScope): StateFlow<PeerKeyringUiState> {
        val pairingActiveFlow = MutableStateFlow(false)
        val pairingPayloadFlow = MutableStateFlow<PairingPayloadState?>(null)

        val eventSink: (PeerKeyringUiEvent) -> Unit = { event ->
            scope.launch(dispatcher) {
                when (event) {
                    is PeerKeyringUiEvent.StartPairing -> {
                        val payload = repository.generatePairingPayload()
                        pairingPayloadFlow.value = payload
                        pairingActiveFlow.value = true
                    }
                    is PeerKeyringUiEvent.CancelPairing -> {
                        pairingActiveFlow.value = false
                        pairingPayloadFlow.value = null
                    }
                    is PeerKeyringUiEvent.AddContact -> {
                        repository.addTrustedContact(event.contact)
                    }
                    is PeerKeyringUiEvent.RemoveContact -> {
                        repository.removeTrustedContact(event.userId)
                    }
                }
            }
        }

        val stateFlow = MutableStateFlow(
            PeerKeyringUiState(
                eventSink = eventSink,
            )
        )

        scope.launch(dispatcher) {
            combine(
                repository.identityState,
                repository.trustedContacts,
                pairingActiveFlow,
                pairingPayloadFlow,
            ) { identity, contacts, isPairing, payload ->
                PeerKeyringUiState(
                    localUser = identity,
                    contacts = contacts,
                    isPairingActive = isPairing,
                    pairingPayload = payload,
                    eventSink = eventSink,
                )
            }.collect { state ->
                stateFlow.value = state
            }
        }

        return stateFlow.asStateFlow()
    }
}
