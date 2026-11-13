package io.github.ptitjes.lava.core.format.mdld

import kotlinx.serialization.Serializable

/**
 * An RDF quad tuple for the Quad Store projection.
 *
 * @param subject the subject IRI
 * @param predicate the predicate IRI
 * @param obj the object value (IRI or literal)
 * @param graph the graph context (document identifier)
 */
@Serializable
public data class Quad(
    public val subject: String,
    public val predicate: String,
    public val obj: String,
    public val graph: String,
)
