package io.github.ptitjes.lava.core.navigation
import io.github.ptitjes.lava.core.text.Document

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.repository.DocId
import io.github.ptitjes.lava.core.repository.toDocId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val DocumentUrlHelperTest by testSuite {

    testSuite("buildCanonicalUrl") {
        test("builds canonical URL with DocId") {
            assertEquals("lava:doc:doc-123", DocumentUrlHelper.buildCanonicalUrl(DocId("doc-123")))
            assertEquals("lava:doc:doc-123#heading-1", DocumentUrlHelper.buildCanonicalUrl(DocId("doc-123"), "heading-1"))
        }

        test("builds canonical URL with String") {
            assertEquals("lava:doc:doc-456", DocumentUrlHelper.buildCanonicalUrl("doc-456"))
            assertEquals("lava:doc:doc-456#sub", DocumentUrlHelper.buildCanonicalUrl("doc-456", "#sub"))
        }
    }

    testSuite("buildPathAlias") {
        test("builds root path alias") {
            assertEquals(
                "lava:personal/notes/meeting",
                DocumentUrlHelper.buildPathAlias("personal", listOf("notes", "meeting")),
            )
            assertEquals(
                "lava:personal/notes/meeting#action-items",
                DocumentUrlHelper.buildPathAlias("personal", listOf("notes", "meeting"), "action-items"),
            )
        }

        test("builds user-scoped path alias") {
            assertEquals(
                "lava:@alice/personal/notes/meeting",
                DocumentUrlHelper.buildPathAlias("personal", listOf("notes", "meeting"), userId = "@alice"),
            )
        }
    }

    testSuite("parseUrl") {
        test("parses canonical doc URL to ParsedLavaUrl.Canonical with DocId") {
            val parsed = DocumentUrlHelper.parseUrl("lava:doc:doc-789#section-1")
            assertNotNull(parsed)
            assertIs<ParsedLavaUrl.Canonical>(parsed)
            assertEquals(DocId("doc-789"), parsed.docId)
            assertEquals("section-1", parsed.fragment)
        }

        test("parses path alias to ParsedLavaUrl.PathAlias") {
            val parsed = DocumentUrlHelper.parseUrl("lava:personal/projects/spec#summary")
            assertNotNull(parsed)
            assertIs<ParsedLavaUrl.PathAlias>(parsed)
            assertNull(parsed.userId)
            assertEquals("personal", parsed.rootName)
            assertEquals(listOf("projects", "spec"), parsed.pathSegments)
            assertEquals("summary", parsed.fragment)
        }
    }
}
