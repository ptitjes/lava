package io.github.ptitjes.lava.net

import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.websocket.HubDialContext
import us.tractat.kuilt.websocket.KtorHubLinkLoom
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import us.tractat.kuilt.websocket.WebSocketDialContext

public class LavaHubLinkLoom(
    public val hubUrl: String,
    private val httpClient: HttpClient,
    private val selfPeerId: PeerId,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : Loom, AutoCloseable {

    private val delegate =
        KtorHubLinkLoom(
            httpClient = httpClient,
            dispatcher = dispatcher,
            weft = {
                HubDialContext(
                    dialContext = WebSocketDialContext(),
                    peerId = selfPeerId,
                )
            },
            policy = DeliveryPolicy.Reliable,
        )

    override fun capability(): TransportCapability = delegate.capability()

    override suspend fun weave(rendezvous: Rendezvous): Seam {
        val adaptedRendezvous =
            when (rendezvous) {
                is Rendezvous.New -> {
                    val pattern = rendezvous.pattern
                    val advertisement =
                        WebSocketAdvertisement(
                            url = hubUrl,
                            serverPeerId = PeerId("hub"),
                            sessionName = pattern.sessionName,
                            roomKey = pattern.roomKey,
                        )
                    Rendezvous.Existing(tag = advertisement, selfId = rendezvous.selfId)
                }
                is Rendezvous.Existing -> {
                    if (rendezvous.tag is WebSocketAdvertisement) {
                        rendezvous
                    } else {
                        val tag = rendezvous.tag
                        val advertisement =
                            WebSocketAdvertisement(
                                url = hubUrl,
                                serverPeerId = PeerId("hub"),
                                sessionName = tag.sessionName,
                                roomKey = tag.roomKey,
                            )
                        Rendezvous.Existing(tag = advertisement, selfId = rendezvous.selfId)
                    }
                }
            }
        return delegate.weave(adaptedRendezvous)
    }

    override fun close() {
        val _ = runCatching { httpClient.close() }
    }
}
