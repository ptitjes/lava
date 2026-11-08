package io.github.ptitjes.lava.core.access

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.ChaCha20Poly1305
import dev.whyoleg.cryptography.algorithms.XDH
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.ptitjes.lava.core.identity.IdentityStore
import io.github.ptitjes.lava.core.identity.KuiltCryptoProviderInitializer
import io.github.ptitjes.lava.core.storage.DurableStore
import io.github.ptitjes.lava.core.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.storage.StoreKey
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

public interface KeyManagementService {
    public suspend fun generateAndStoreRootContentKey(rootId: String, epoch: Long = 1L): ByteArray

    public suspend fun getOrCreateRootContentKey(rootId: String, epoch: Long = 1L): ByteArray

    public suspend fun getRootContentKey(rootId: String, epoch: Long? = null): ByteArray?

    public suspend fun storeRootContentKey(rootId: String, epoch: Long, key: ByteArray)

    public suspend fun sealKeyBox(
        rootContentKey: ByteArray,
        epoch: Long,
        recipientEncryptionPublicKey: ByteArray,
    ): EncryptedKeyBox

    public suspend fun unsealKeyBox(
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: ByteArray? = null,
    ): ByteArray?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<KeyManagementService>())
@Inject
public class LavaKeyManagementService(
    private val store: DurableStore,
    private val identityStore: IdentityStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : KeyManagementService {

    private val mutex = Mutex()

    private val xdh = run {
        KuiltCryptoProviderInitializer.init()
        CryptographyProvider.Default.get(XDH)
    }

    private val chacha = run {
        KuiltCryptoProviderInitializer.init()
        CryptographyProvider.Default.get(ChaCha20Poly1305)
    }

    private fun contentKeyStoreKey(rootId: String): StoreKey =
        DurableStoreKeys.rootContentKey(rootId)

    private fun epochKeyStoreKey(rootId: String, epoch: Long): StoreKey =
        StoreKey("keys/roots/$rootId/epoch-$epoch.key")

    override suspend fun generateAndStoreRootContentKey(rootId: String, epoch: Long): ByteArray =
        withContext(dispatcher) {
            mutex.withLock {
                val key = RootAccessPolicy.generateRootContentKey()
                store.writeAtomically(contentKeyStoreKey(rootId), key)
                store.writeAtomically(epochKeyStoreKey(rootId, epoch), key)
                key
            }
        }

    override suspend fun getOrCreateRootContentKey(rootId: String, epoch: Long): ByteArray =
        withContext(dispatcher) {
            mutex.withLock {
                val existing = store.read(contentKeyStoreKey(rootId))
                if (existing != null && existing.size == 32 && existing.any { it != 0.toByte() }) {
                    return@withLock existing
                }
                val key = RootAccessPolicy.generateRootContentKey()
                store.writeAtomically(contentKeyStoreKey(rootId), key)
                store.writeAtomically(epochKeyStoreKey(rootId, epoch), key)
                key
            }
        }

    override suspend fun getRootContentKey(rootId: String, epoch: Long?): ByteArray? =
        withContext(dispatcher) {
            mutex.withLock {
                if (epoch != null) {
                    store.read(epochKeyStoreKey(rootId, epoch))
                        ?: store.read(contentKeyStoreKey(rootId))
                } else {
                    store.read(contentKeyStoreKey(rootId))
                }
            }
        }

    override suspend fun storeRootContentKey(rootId: String, epoch: Long, key: ByteArray): Unit =
        withContext(dispatcher) {
            mutex.withLock {
                store.writeAtomically(contentKeyStoreKey(rootId), key)
                store.writeAtomically(epochKeyStoreKey(rootId, epoch), key)
            }
        }

    @OptIn(DelicateCryptographyApi::class)
    override suspend fun sealKeyBox(
        rootContentKey: ByteArray,
        epoch: Long,
        recipientEncryptionPublicKey: ByteArray,
    ): EncryptedKeyBox =
        withContext(dispatcher) {
            val ephemeralKeyPair = xdh.keyPairGenerator(XDH.Curve.X25519).generateKeyBlocking()

            val recipientPublicKey =
                xdh.publicKeyDecoder(XDH.Curve.X25519)
                    .decodeFromByteArrayBlocking(
                        XDH.PublicKey.Format.RAW,
                        recipientEncryptionPublicKey,
                    )

            val sharedSecret =
                ephemeralKeyPair.privateKey
                    .sharedSecretGenerator()
                    .generateSharedSecretBlocking(recipientPublicKey)

            val cipher =
                chacha
                    .keyDecoder()
                    .decodeFromByteArrayBlocking(
                        ChaCha20Poly1305.Key.Format.RAW,
                        sharedSecret.toByteArray(),
                    )

            val nonceBytes = ByteArray(12).also { Random.nextBytes(it) }
            val ciphertext = cipher.cipher().encryptWithIvBlocking(nonceBytes, rootContentKey)

            EncryptedKeyBox(
                epoch = epoch,
                ephemeralSenderPubKey =
                    ephemeralKeyPair.publicKey.encodeToByteArrayBlocking(
                        XDH.PublicKey.Format.RAW,
                    ),
                ciphertext = ciphertext,
                nonce = nonceBytes,
            )
        }

    @OptIn(DelicateCryptographyApi::class)
    override suspend fun unsealKeyBox(
        keyBox: EncryptedKeyBox,
        recipientPrivateKey: ByteArray?,
    ): ByteArray? =
        withContext(dispatcher) {
            runCatching {
                val privateKeyBytes =
                    recipientPrivateKey
                        ?: identityStore.getLocalDeviceKeyPair().encryptionPrivateKeyBytes

                val privateKey =
                    xdh.privateKeyDecoder(XDH.Curve.X25519)
                        .decodeFromByteArrayBlocking(XDH.PrivateKey.Format.RAW, privateKeyBytes)

                val senderPublicKey =
                    xdh.publicKeyDecoder(XDH.Curve.X25519)
                        .decodeFromByteArrayBlocking(
                            XDH.PublicKey.Format.RAW,
                            keyBox.ephemeralSenderPubKey,
                        )

                val sharedSecret =
                    privateKey.sharedSecretGenerator().generateSharedSecretBlocking(senderPublicKey)

                val cipher =
                    chacha
                        .keyDecoder()
                        .decodeFromByteArrayBlocking(
                            ChaCha20Poly1305.Key.Format.RAW,
                            sharedSecret.toByteArray(),
                        )

                cipher.cipher().decryptWithIvBlocking(keyBox.nonce, keyBox.ciphertext)
            }
                .getOrNull()
        }
}
