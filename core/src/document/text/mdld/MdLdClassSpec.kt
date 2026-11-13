package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable

/** Ontology class specification in an MD-LD annotation (`.Class` or `-.Class`). */
@Serializable
public data class MdLdClassSpec(
    public val classIri: String,
    public val polarity: MdLdStatementPolarity = MdLdStatementPolarity.Assert,
) : Comparable<MdLdClassSpec> {
    override fun compareTo(other: MdLdClassSpec): Int =
        compareValuesBy(this, other, { it.classIri }, { it.polarity })
}
