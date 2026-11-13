package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable

/** Block-level MD-LD prefix declaration (`[prefix] <namespaceIri>`). */
@Serializable
public data class MdLdPrefixDeclaration(
    public val prefix: String,
    public val namespaceIri: String,
)
