package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.settings.HubEndpoint
import io.github.ptitjes.lava.core.sync.HubConnectionStatus
import io.ktor.client.HttpClient
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import us.tractat.kuilt.core.DeliveryPolicy
import us.tractat.kuilt.core.Loom
import us.tractat.kuilt.core.PeerId
import us.tractat.kuilt.core.Rendezvous
import us.tractat.kuilt.core.Seam
import us.tractat.kuilt.core.TransportCapability
import us.tractat.kuilt.websocket.HubDialContext
import us.tractat.kuilt.websocket.HubLinkRefusedException
import us.tractat.kuilt.websocket.KtorHubLinkLoom
import us.tractat.kuilt.websocket.WebSocketAdvertisement
import us.tractat.kuilt.websocket.WebSocketDialContext

public class LavaHubLinkLoom(
    public val endpoint: HubEndpoint,
    private val httpClient: HttpClient,
    private val selfPeerId: PeerId,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val onStatusChange: (HubConnectionStatus) -> Unit = {},
) : Loom, AutoCloseable {

    public val hubUrl: String
        get() = endpoint.url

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

    @Suppress("TooGenericExceptionCaught")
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
        onStatusChange(HubConnectionStatus.Connecting)
        return try {
            val seam = delegate.weave(adaptedRendezvous)
            onStatusChange(HubConnectionStatus.Connected)
            seam
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onStatusChange(classifyHubError(e))
            throw e
        }
    }

    override fun close() {
        val _ = runCatching { httpClient.close() }
        onStatusChange(HubConnectionStatus.Idle)
    }

    private fun classifyHubError(error: Throwable): HubConnectionStatus.Error {
        if (error is HubLinkRefusedException) {
            return HubConnectionStatus.Error(
                reason = "Hub refused connection: ${error.message ?: "refused"}",
            )
        }
        val name = error::class.simpleName.orEmpty()
        val msg = error.message.orEmpty()
        val isTlsError =
            name.contains("SSL", ignoreCase = true) ||
                name.contains("TLS", ignoreCase = true) ||
                name.contains("Certificate", ignoreCase = true) ||
                msg.contains("pin", ignoreCase = true) ||
                msg.contains("certificate", ignoreCase = true) ||
                msg.contains("TLS", ignoreCase = true) ||
                msg.contains("SSL", ignoreCase = true)
        return if (isTlsError) {
            HubConnectionStatus.Error(
                reason = "TLS verification failed: ${error.message ?: name}",
            )
        } else {
            HubConnectionStatus.Error(
                reason = "Connection failed: ${error.message ?: name}",
            )
        }
    }
}
