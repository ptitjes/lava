package io.github.ptitjes.lava.core.sync

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface UserSyncKey {
    @Serializable public data object Catalog : UserSyncKey

    @Serializable public data object Devices : UserSyncKey

    @Serializable public data object Contacts : UserSyncKey

    @Serializable public data object Settings : UserSyncKey

    @Serializable
    public sealed interface Root : UserSyncKey {
        public val rootId: RootId

        @Serializable public data class Tree(override val rootId: RootId) : Root

        @Serializable
        public data class Doc(
            override val rootId: RootId,
            val docId: DocId,
            val docTypeId: DocTypeId,
        ) : Root
    }
}

@Serializable
public sealed interface RootSyncKey {
    @Serializable public data object Policy : RootSyncKey

    @Serializable public data object Tree : RootSyncKey

    @Serializable
    public data class Doc(
        val docId: DocId,
        val docTypeId: DocTypeId,
    ) : RootSyncKey
}
