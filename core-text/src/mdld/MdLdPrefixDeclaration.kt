package io.github.ptitjes.lava.core.text.mdld

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlinx.serialization.Serializable

/** Block-level MD-LD prefix declaration (`[prefix] <namespaceIri>`). */
@Serializable
public data class MdLdPrefixDeclaration(
    public val prefix: String,
    public val namespaceIri: String,
) : DeterministicHashable {
    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(prefix)
        hasher.updateString(namespaceIri)
    }
}
