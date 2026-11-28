package io.github.ptitjes.lava.core.tree.navigation

import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.toDocId

/** Parsed representation of a Lava URI. */
public sealed interface ParsedLavaUrl {
    public val fragment: String?

    public data class Canonical(
        val docId: DocId,
        override val fragment: String? = null,
    ) : ParsedLavaUrl

    public data class PathAlias(
        val userId: String?,
        val rootName: String,
        val pathSegments: List<String>,
        override val fragment: String? = null,
    ) : ParsedLavaUrl
}

/**
 * Utility functions for building and parsing permanent Canonical URLs and human-readable Path
 * Aliases.
 */
public object DocumentUrlHelper {

    /**
     * Builds an immutable Canonical URL of the form `lava:doc:<docId>` or
     * `lava:doc:<docId>#<fragment>`.
     */
    public fun buildCanonicalUrl(docId: DocId, fragment: String? = null): String =
        buildCanonicalUrl(docId.value, fragment)

    public fun buildCanonicalUrl(docId: String, fragment: String? = null): String {
        val cleanDocId = docId.removePrefix("lava:doc:").removePrefix("lava:")
        val cleanFragment = fragment?.removePrefix("#")
        return if (cleanFragment.isNullOrEmpty()) {
            "lava:doc:$cleanDocId"
        } else {
            "lava:doc:$cleanDocId#$cleanFragment"
        }
    }

    /**
     * Builds a human-readable Path Alias of the form `lava:<userId>/<rootName>/<path>` or
     * `lava:<rootName>/<path>`.
     */
    public fun buildPathAlias(
        rootName: String,
        pathSegments: List<String>,
        fragment: String? = null,
        userId: String? = null,
    ): String {
        val path = pathSegments.joinToString("/")
        val base =
            if (userId != null) {
                "lava:$userId/$rootName/$path"
            } else {
                "lava:$rootName/$path"
            }
        val cleanFragment = fragment?.removePrefix("#")
        return if (cleanFragment.isNullOrEmpty()) {
            base
        } else {
            "$base#$cleanFragment"
        }
    }

    /** Parses a raw Lava URI into either a Canonical URL or Path Alias. */
    public fun parseUrl(url: String): ParsedLavaUrl? {
        val raw = url.trim()
        val stripped = raw.removePrefix("lava:")
        val parts = stripped.split('#', limit = 2)
        val pathPart = parts[0]
        val fragment = parts.getOrNull(1)

        if (pathPart.startsWith("doc:")) {
            val docId = pathPart.removePrefix("doc:")
            if (docId.isEmpty()) return null
            return ParsedLavaUrl.Canonical(docId = docId.toDocId(), fragment = fragment)
        }

        val segments = pathPart.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        // Format could be <userId>/<rootName>/<path...> (>= 3 parts) or <rootName>/<path...> (>= 2
        // parts)
        val isFirstSegmentUser =
            segments.size >= 3 &&
                (segments[0].startsWith("@") ||
                    segments[0].startsWith("user") ||
                    segments[0].contains("-") ||
                    segments[0].length >= 32)
        return if (isFirstSegmentUser) {
            val userId = segments[0]
            val rootName = segments[1]
            val path = segments.drop(2)
            ParsedLavaUrl.PathAlias(
                userId = userId,
                rootName = rootName,
                pathSegments = path,
                fragment = fragment,
            )
        } else if (segments.size >= 2) {
            val rootName = segments[0]
            val path = segments.drop(1)
            ParsedLavaUrl.PathAlias(
                userId = null,
                rootName = rootName,
                pathSegments = path,
                fragment = fragment,
            )
        } else {
            ParsedLavaUrl.PathAlias(
                userId = null,
                rootName = segments[0],
                pathSegments = emptyList(),
                fragment = fragment,
            )
        }
    }
}
