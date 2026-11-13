package io.github.ptitjes.lava.core.document.text.mdld

import kotlinx.serialization.Serializable

/** Statement polarity (`+` assert vs `-` retract). */
@Serializable
public enum class MdLdStatementPolarity {
    /** `+` (default): Asserts the quad into the knowledge graph. */
    Assert,

    /** `-`: Retracts the quad (`-p`, `-?p`, `-!p`, `-.Class`). */
    Retract,
}
