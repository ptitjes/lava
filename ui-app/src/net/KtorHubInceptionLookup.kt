package io.github.ptitjes.lava.net

import io.github.ptitjes.lava.core.identity.HubInceptionLookup
import io.github.ptitjes.lava.core.identity.HubInceptionLookupException
import io.github.ptitjes.lava.core.identity.HubInceptionUrl
import io.github.ptitjes.lava.core.identity.HubInceptionVerifier
import io.github.ptitjes.lava.core.identity.HubPersonaRecord
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Ktor-backed [HubInceptionLookup] using [createHubHttpClient] so platform TLS / CA certificate
 * pinning and fail-closed WasmJS/iOS pinning policy (ADR-0031) are strictly enforced.
 */
internal class KtorHubInceptionLookup(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val httpClientFactory: (String?) -> HttpClient = ::createHubHttpClient,
) : HubInceptionLookup {

    @Suppress("TooGenericExceptionCaught")
    override suspend fun fetchInceptions(
        hubUrl: String,
        pinnedCaCertificate: String?,
        personaId: String?,
    ): List<HubPersonaRecord> =
        withContext(dispatcher) {
            val normalizedPin = pinnedCaCertificate?.trim()?.ifEmpty { null }
            val endpointUrl = HubInceptionUrl.deriveInceptionsUrl(hubUrl, personaId)
            val client =
                try {
                    httpClientFactory(normalizedPin)
                } catch (c: CancellationException) {
                    throw c
                } catch (e: Exception) {
                    throw classifyClientCreationFailure(e, normalizedPin != null)
                }

            try {
                val response =
                    try {
                        client.get(endpointUrl)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        throw classifyNetworkFailure(e)
                    }

                if (response.status == HttpStatusCode.NotFound) {
                    return@withContext emptyList()
                }
                if (response.status.value !in SUCCESS_STATUS_RANGE) {
                    throw HubInceptionLookupException.HubUnreachable(
                        "Hub returned HTTP ${response.status.value} (${response.status.description})",
                    )
                }

                val bodyText =
                    try {
                        response.bodyAsText()
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        throw HubInceptionLookupException.InvalidResponse(
                            "Failed to read Hub response: ${e.message ?: e::class.simpleName}",
                            e,
                        )
                    }

                HubInceptionVerifier.decodeRecordsJson(bodyText)
            } finally {
                withContext(NonCancellable) {
                    val _ = runCatching { client.close() }
                }
            }
        }

    private fun classifyClientCreationFailure(
        error: Throwable,
        hasPinnedCa: Boolean,
    ): HubInceptionLookupException {
        val causeChain = collectCauseChain(error)
        val isUnsupported = causeChain.any {
            it.message.orEmpty().contains("not supported", ignoreCase = true)
        }
        if (isUnsupported) {
            return HubInceptionLookupException.UnsupportedPinning(
                error.message ?: "Custom CA certificate pinning is not supported on this platform",
                error,
            )
        }
        return if (hasPinnedCa) {
            HubInceptionLookupException.TlsPinMismatch(
                "Invalid pinned CA certificate: ${error.message ?: error::class.simpleName}",
                error,
            )
        } else {
            HubInceptionLookupException.HubUnreachable(
                "Failed to initialize Hub HTTP client: ${error.message ?: error::class.simpleName}",
                error,
            )
        }
    }

    private fun classifyNetworkFailure(error: Throwable): HubInceptionLookupException {
        val tlsMatch = collectCauseChain(error).firstOrNull(::isTlsThrowable)
        return if (tlsMatch != null) {
            val detail = tlsMatch.message ?: tlsMatch::class.simpleName ?: "certificate rejected"
            HubInceptionLookupException.TlsPinMismatch(
                "Hub TLS certificate verification failed: $detail",
                error,
            )
        } else {
            val detail = error.message ?: error::class.simpleName ?: "network error"
            HubInceptionLookupException.HubUnreachable(
                "Unable to reach Hub: $detail",
                error,
            )
        }
    }

    private fun collectCauseChain(root: Throwable): List<Throwable> {
        val chain = ArrayList<Throwable>(MAX_CAUSE_DEPTH)
        var current: Throwable? = root
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            chain.add(current)
            current = current.cause
            depth++
        }
        return chain
    }

    private fun isTlsThrowable(throwable: Throwable): Boolean {
        val name = throwable::class.simpleName.orEmpty()
        val msg = throwable.message.orEmpty()
        return name.contains("SSL", ignoreCase = true) ||
            name.contains("TLS", ignoreCase = true) ||
            name.contains("Certificate", ignoreCase = true) ||
            name.contains("CertPath", ignoreCase = true) ||
            msg.contains("pin", ignoreCase = true) ||
            msg.contains("certificate", ignoreCase = true) ||
            msg.contains("CertPath", ignoreCase = true) ||
            msg.contains("trust", ignoreCase = true) ||
            msg.contains("TLS", ignoreCase = true) ||
            msg.contains("SSL", ignoreCase = true) ||
            msg.contains("handshake", ignoreCase = true)
    }

    private companion object {
        private const val MAX_CAUSE_DEPTH = 8
        private val SUCCESS_STATUS_RANGE = 200..299
    }
}
