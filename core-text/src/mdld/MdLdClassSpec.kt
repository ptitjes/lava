package io.github.ptitjes.lava.core.text.mdld

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlinx.serialization.Serializable

/** Ontology class specification in an MD-LD annotation (`.Class` or `-.Class`). */
@Serializable
public data class MdLdClassSpec(
    public val classIri: String,
    public val polarity: MdLdStatementPolarity = MdLdStatementPolarity.Assert,
) : Comparable<MdLdClassSpec>, DeterministicHashable {
    override fun compareTo(other: MdLdClassSpec): Int =
        compareValuesBy(this, other, { it.classIri }, { it.polarity })

    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(classIri)
        hasher.updateEnum(polarity)
    }
}
