package io.github.ptitjes.lava.core.text.mdld

import io.github.ptitjes.lava.core.foundation.util.DeterministicHashable
import io.github.ptitjes.lava.core.foundation.util.DeterministicHasher
import kotlinx.serialization.Serializable

/** Directional predicate specification in an MD-LD annotation. */
@Serializable
public data class MdLdPredicateSpec(
    public val predicate: String,
    public val direction: MdLdPredicateDirection = MdLdPredicateDirection.SubjectToLiteral,
    public val explicitObject: String = "",
    public val datatype: String = "",
    public val lang: String = "",
    public val polarity: MdLdStatementPolarity = MdLdStatementPolarity.Assert,
) : Comparable<MdLdPredicateSpec>, DeterministicHashable {
    public val `object`: String
        get() = explicitObject

    override fun compareTo(other: MdLdPredicateSpec): Int =
        compareValuesBy(
            this,
            other,
            { it.predicate },
            { it.direction },
            { it.explicitObject },
            { it.datatype },
            { it.lang },
            { it.polarity },
        )

    override fun hashInto(hasher: DeterministicHasher) {
        hasher.updateString(predicate)
        hasher.updateEnum(direction)
        hasher.updateString(explicitObject)
        hasher.updateString(datatype)
        hasher.updateString(lang)
        hasher.updateEnum(polarity)
    }
}
