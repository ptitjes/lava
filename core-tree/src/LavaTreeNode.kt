package io.github.ptitjes.lava.core.tree

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import kotlinx.serialization.Serializable

@Serializable
public sealed interface LavaNodeKind {
    @Serializable public data object Folder : LavaNodeKind

    @Serializable
    public data class DocRef(
        public val docId: DocId,
        public val docTypeId: DocTypeId,
    ) : LavaNodeKind

    @Serializable
    public data class DocAlias(
        public val docId: DocId,
        public val docTypeId: DocTypeId,
    ) : LavaNodeKind
}

@Serializable
public data class LavaNodeMetadata(
    public val name: String,
    public val sortOrder: Double = 0.0,
    public val updatedAt: Long = 0L,
)

public sealed interface LavaTreeNode {
    public val nodeId: String
    public val name: String
    public val sortOrder: Double
    public val parentId: String?

    public data class Folder(
        override val nodeId: String,
        override val name: String,
        override val sortOrder: Double = 0.0,
        override val parentId: String? = null,
    ) : LavaTreeNode

    public data class DocRefNode(
        override val nodeId: String,
        override val name: String,
        public val docId: DocId,
        public val docTypeId: DocTypeId,
        override val sortOrder: Double = 0.0,
        override val parentId: String? = null,
    ) : LavaTreeNode

    public data class DocAliasNode(
        override val nodeId: String,
        override val name: String,
        public val docId: DocId,
        public val docTypeId: DocTypeId,
        override val sortOrder: Double = 0.0,
        override val parentId: String? = null,
    ) : LavaTreeNode
}
