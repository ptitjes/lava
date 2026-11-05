package io.github.ptitjes.lava.core.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.ptitjes.lava.core.access.AccessPolicyStore
import io.github.ptitjes.lava.core.access.AccessRole
import io.github.ptitjes.lava.core.access.InviteService
import io.github.ptitjes.lava.core.access.KeyManagementService
import io.github.ptitjes.lava.core.access.LavaAccessPolicyStore
import io.github.ptitjes.lava.core.access.LavaInviteService
import io.github.ptitjes.lava.core.access.LavaKeyManagementService
import io.github.ptitjes.lava.core.access.RootAccessPolicy
import io.github.ptitjes.lava.core.identity.LavaIdentityStore
import io.github.ptitjes.lava.core.net.LavaRendezvous
import io.github.ptitjes.lava.core.storage.DurableStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

public interface AccessRepository : AutoCloseable {
    override fun close() {}
    public fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState>
    public fun observeAccessPolicy(rootId: String): StateFlow<RootAccessPolicyState> = observePolicy(rootId)
    public suspend fun grantAccess(rootId: String, userId: String, role: AccessRole)
    public suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState?
    public suspend fun mergeRemotePolicy(rootId: String, remoteBytes: ByteArray): Boolean = false
    public suspend fun checkWriteAccess(rootId: String, userId: String): Boolean
    public suspend fun getRootInviteUri(rootId: String, wsEndpoint: String = "ws://127.0.0.1:8080"): String?
    public suspend fun getOrCreateRootContentKey(rootId: String): ByteArray
    public suspend fun getRootContentKey(rootId: String): ByteArray?
    public suspend fun setRootContentKey(rootId: String, key: ByteArray)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class LavaAccessRepository(
    public val store: DurableStore,
    public val treeRepository: TreeRepository,
    public val identityRepository: IdentityRepository,
    public val accessPolicyStore: AccessPolicyStore,
    public val keyManagementService: KeyManagementService,
    public val inviteService: InviteService,
    public val peerId: String = "peer-default",
    public val userId: String = peerId,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AccessRepository {

    @Inject
    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        identityRepository: IdentityRepository,
        accessPolicyStore: AccessPolicyStore,
        keyManagementService: KeyManagementService,
        inviteService: InviteService,
        peerId: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        identityRepository = identityRepository,
        accessPolicyStore = accessPolicyStore,
        keyManagementService = keyManagementService,
        inviteService = inviteService,
        peerId = peerId,
        userId = peerId,
        dispatcher = dispatcher,
    )

    public constructor(
        store: DurableStore,
        treeRepository: TreeRepository,
        identityRepository: IdentityRepository,
        peerId: String = "peer-default",
        userId: String = peerId,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : this(
        store = store,
        treeRepository = treeRepository,
        identityRepository = identityRepository,
        accessPolicyStore = run {
            val identityStore = (identityRepository as? LavaIdentityRepository)?.identityStore
                ?: LavaIdentityStore(store, dispatcher)
            val kms = LavaKeyManagementService(store, identityStore, dispatcher)
            val inv = LavaInviteService()
            LavaAccessPolicyStore(store, kms, inv, identityStore, peerId, userId, dispatcher)
        },
        keyManagementService = run {
            val identityStore = (identityRepository as? LavaIdentityRepository)?.identityStore
                ?: LavaIdentityStore(store, dispatcher)
            LavaKeyManagementService(store, identityStore, dispatcher)
        },
        inviteService = LavaInviteService(),
        peerId = peerId,
        userId = userId,
        dispatcher = dispatcher,
    )

    public var syncRepository: SyncRepository? = null

    override fun close() {
        accessPolicyStore.close()
    }

    public suspend fun getAccessPolicy(rootId: String): RootAccessPolicy? =
        accessPolicyStore.getAccessPolicy(rootId)

    public suspend fun setAccessPolicy(rootId: String, policy: RootAccessPolicy): Unit =
        accessPolicyStore.setAccessPolicy(rootId, policy)

    override suspend fun mergeRemotePolicy(rootId: String, remoteBytes: ByteArray): Boolean =
        accessPolicyStore.mergeRemotePolicy(rootId, remoteBytes)

    public suspend fun compactPolicy(rootId: String, maxLamport: Long): Boolean =
        accessPolicyStore.compactPolicy(rootId, maxLamport)

    override fun observePolicy(rootId: String): StateFlow<RootAccessPolicyState> =
        accessPolicyStore.observePolicy(rootId)

    override suspend fun getOrCreateRootContentKey(rootId: String): ByteArray =
        keyManagementService.getOrCreateRootContentKey(rootId)

    override suspend fun getRootContentKey(rootId: String): ByteArray? =
        keyManagementService.getRootContentKey(rootId)

    override suspend fun setRootContentKey(rootId: String, key: ByteArray): Unit =
        keyManagementService.storeRootContentKey(rootId, 1L, key)

    override suspend fun grantAccess(rootId: String, userId: String, role: AccessRole): Unit =
        accessPolicyStore.grantAccess(rootId, userId, role)

    override suspend fun revokeAccess(rootId: String, userId: String): KeyRatchetState? {
        val ratchetState = accessPolicyStore.revokeAccess(rootId, userId) ?: return null

        val newContentKey = keyManagementService.getRootContentKey(rootId, ratchetState.newEpoch)
        if (newContentKey != null) {
            val newRoomKey = LavaRendezvous.deriveSharedRootRoomKey(rootId, newContentKey, ratchetState.newEpoch)
            syncRepository?.rotateSharedRootEpoch(rootId, newRoomKey)
        }

        return ratchetState
    }

    override suspend fun checkWriteAccess(rootId: String, userId: String): Boolean =
        accessPolicyStore.canWrite(rootId, userId)

    override suspend fun getRootInviteUri(rootId: String, wsEndpoint: String): String? =
        accessPolicyStore.getRootInviteUri(rootId, wsEndpoint)
}
