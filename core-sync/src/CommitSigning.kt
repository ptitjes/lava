package io.github.ptitjes.lava.core.sync

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.util.runSuspendCatching
import io.github.ptitjes.lava.core.identity.DeviceIdentity
import io.github.ptitjes.lava.core.identity.IdentityStore
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import us.tractat.kuilt.identity.DidKey
import us.tractat.kuilt.identity.PersonaId
import us.tractat.kuilt.identity.signApp
import us.tractat.kuilt.identity.verifyApp
import us.tractat.kuilt.session.Member

@Serializable
private data class CommitSigningEnvelope(
    val rootId: String,
    val key: RootSyncKey,
    val payloadSha256: ByteArray,
)

@OptIn(ExperimentalSerializationApi::class)
public object CommitSigning {
    private val hasher = CryptographyProvider.Default.get(SHA256).hasher()

    public suspend fun signableBytes(
        rootId: RootId,
        key: RootSyncKey,
        payload: ByteArray,
    ): ByteArray {
        val digest = hasher.hash(payload)
        return Cbor.encodeToByteArray(
            CommitSigningEnvelope.serializer(),
            CommitSigningEnvelope(
                rootId = rootId.value,
                key = key,
                payloadSha256 = digest,
            ),
        )
    }

    public suspend fun signCommit(
        identityStore: IdentityStore,
        rootId: RootId,
        key: RootSyncKey,
        payload: ByteArray,
    ): CommitSignature? {
        val persona =
            runSuspendCatching { identityStore.getActivePersona() }.getOrNull() ?: return null
        val signable = signableBytes(rootId, key, payload)
        val signatureBytes = persona.key.signApp(DeviceIdentity.CONTEXT_COMMIT_V1, signable)
        return CommitSignature(
            authorPersonaId = persona.id.value,
            signerDeviceDidKey = persona.key.id.value,
            signatureBytes = signatureBytes,
        )
    }

    public suspend fun verifyCommitSignature(
        signature: CommitSignature,
        rootId: RootId,
        key: RootSyncKey,
        payload: ByteArray,
        senderMember: Member?,
        identityStore: IdentityStore,
    ): Boolean {
        val expectedPersona = senderMember?.persona?.value
        if (expectedPersona != null && signature.authorPersonaId != expectedPersona) {
            return false
        }
        val signerKey =
            runCatching { DidKey.parse(signature.signerDeviceDidKey) }.getOrNull() ?: return false
        val keyBelongsToSender =
            when {
                senderMember != null && senderMember.key == signerKey -> true
                else -> {
                    val authorPId = PersonaId.parse(signature.authorPersonaId) ?: return false
                    val graph =
                        runSuspendCatching { identityStore.getPersonaCache().graph(authorPId) }
                            .getOrNull()
                            ?: runSuspendCatching {
                                identityStore.getPersonaStore().graph(authorPId)
                            }
                                .getOrNull()
                    graph?.isValid(signerKey) == true && !graph.isRetired
                }
            }
        if (!keyBelongsToSender) return false
        val signable = signableBytes(rootId, key, payload)
        return runSuspendCatching {
                signerKey.verifyApp(
                    DeviceIdentity.CONTEXT_COMMIT_V1,
                    signable,
                    signature.signatureBytes,
                )
            }
            .getOrDefault(false)
    }
}
