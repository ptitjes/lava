package io.github.ptitjes.lava

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.net.InMemoryMeshLoom
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.ui.di.JvmAppGraphs
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first

val DesktopPersonalRootTransferTest by testSuite {
    test("exports and imports nested folders and all prose document types.") {
        val sourceDataDir = Files.createTempDirectory("lava-transfer-src-db")
        val exportDir = Files.createTempDirectory("lava-transfer-dir")
        val targetDataDir = Files.createTempDirectory("lava-transfer-dst-db")
        try {
            val rootId = RootId.DEFAULT_PERSONAL
            val mdldContent =
                "# Project\n\nSome **bold** text about [Concept] {?schema:about <http://example.org/Concept>}."
            val mdContent = "# Notes\n\nPlain *italic* note."
            val txtContent = "Line 1\nLine 2"

            val (srcCore, srcApp) =
                JvmAppGraphs.create(
                    dataDir = sourceDataDir.toString(),
                    loom = InMemoryMeshLoom(),
                )
            val exportSummary =
                try {
                    srcCore.treeStore.createRoot("Personal", rootId = rootId)
                    val projects = srcCore.treeStore.createFolder(rootId, "Projects")
                    val emptyFolder =
                        srcCore.treeStore.createFolder(rootId, "Archive", parentFolderId = projects.nodeId)
                    val docA = DocId.random()
                    val docB = DocId.random()
                    val docC = DocId.random()
                    srcCore.treeStore.createDocRef(
                        rootId = rootId,
                        docId = docA,
                        name = "Alpha",
                        docTypeId = DocTypeIds.MarkdownLd,
                        parentFolderId = projects.nodeId,
                    )
                    srcCore.treeStore.createDocRef(
                        rootId = rootId,
                        docId = docB,
                        name = "Beta",
                        docTypeId = DocTypeIds.Markdown,
                        parentFolderId = null,
                    )
                    srcCore.treeStore.createDocRef(
                        rootId = rootId,
                        docId = docC,
                        name = "Scratch",
                        docTypeId = DocTypeIds.Text,
                        parentFolderId = null,
                    )
                    srcCore.treeStore.createDocAlias(
                        rootId = rootId,
                        docId = docA,
                        name = "Alpha Alias",
                        docTypeId = DocTypeIds.MarkdownLd,
                        parentFolderId = emptyFolder.nodeId,
                    )
                    srcCore.documentStore.replaceText(docA, mdldContent, rootId)
                    srcCore.documentStore.replaceText(docB, mdContent, rootId)
                    srcCore.documentStore.replaceText(docC, txtContent, rootId)
                    srcCore.documentStore.flush()

                    DesktopPersonalRootTransfer.exportPersonalRoot(srcCore, exportDir)
                } finally {
                    srcApp.close()
                    srcCore.close()
                }

            assertEquals(2, exportSummary.folders)
            assertEquals(3, exportSummary.documents)
            assertEquals(1, exportSummary.skippedAliases)
            assertTrue(Files.isDirectory(exportDir.resolve("Projects/Archive")))
            assertTrue(Files.isRegularFile(exportDir.resolve("Projects/Alpha.mdld")))
            assertTrue(Files.isRegularFile(exportDir.resolve("Beta.md")))
            assertTrue(Files.isRegularFile(exportDir.resolve("Scratch.txt")))

            // Add ignored entries before import.
            Files.writeString(exportDir.resolve(".hidden.md"), "ignored")
            Files.writeString(exportDir.resolve("image.png"), "binary")

            val (dstCore, dstApp) =
                JvmAppGraphs.create(
                    dataDir = targetDataDir.toString(),
                    loom = InMemoryMeshLoom(),
                )
            try {
                val importSummary =
                    DesktopPersonalRootTransfer.importPersonalRoot(dstCore, exportDir)

                assertEquals(2, importSummary.folders)
                assertEquals(3, importSummary.documents)
                assertEquals(2, importSummary.skippedFiles)
                assertTrue(
                    dstApp.bootstrap.isFirstLaunch(),
                    "Importing documents should not create a persisted identity.",
                )

                dstCore.treeStore.docIdsForRoot(rootId)
                val nodes = dstCore.treeStore.observeTree(rootId).value
                val folders = nodes.filterIsInstance<TreeNodeItemState.Folder>()
                val docs = nodes.filterIsInstance<TreeNodeItemState.DocRef>()
                assertEquals(setOf("Projects", "Archive"), folders.map { it.name }.toSet())
                assertEquals(setOf("Alpha", "Beta", "Scratch"), docs.map { it.name }.toSet())

                val alpha = docs.first { it.name == "Alpha" }
                val beta = docs.first { it.name == "Beta" }
                val scratch = docs.first { it.name == "Scratch" }
                val projectsFolder = folders.first { it.name == "Projects" }
                val archiveFolder = folders.first { it.name == "Archive" }

                assertEquals(projectsFolder.nodeId, alpha.parentId)
                assertEquals(projectsFolder.nodeId, archiveFolder.parentId)
                assertEquals(null, beta.parentId)
                assertEquals(null, scratch.parentId)

                assertEquals(DocTypeIds.MarkdownLd, alpha.docTypeId)
                assertEquals(DocTypeIds.Markdown, beta.docTypeId)
                assertEquals(DocTypeIds.Text, scratch.docTypeId)

                assertEquals(mdldContent, dstCore.documentStore.readDocumentText(alpha.docId))
                assertEquals(mdContent, dstCore.documentStore.readDocumentText(beta.docId))
                assertEquals(txtContent, dstCore.documentStore.readDocumentText(scratch.docId))

                // Verify CRDT persistence, rich-text codec parsing, and projections ran during import.
                assertNotNull(
                    dstCore.store.read(DurableStoreKeys.docContent(alpha.docId)),
                    "Expected imported MD-LD document to persist content.crdt.",
                )
                assertNotNull(
                    dstCore.store.read(DurableStoreKeys.docContent(beta.docId)),
                    "Expected imported Markdown document to persist content.crdt.",
                )
                assertTrue(
                    dstCore.searchQueryService
                        .observeBacklinks("http://example.org/Concept", debounceMs = 0L)
                        .first()
                        .any { it.sourceDocId == alpha.docId },
                    "Expected imported MD-LD document to yield semantic backlinks after catch-up.",
                )
                assertTrue(
                    dstCore.projectionPipeline.search("italic").any { it.docId == beta.docId },
                    "Expected imported Markdown document to be indexed in FTS5 after catch-up.",
                )
                assertTrue(
                    dstCore.projectionPipeline.search("Scratch").any { it.docId == scratch.docId },
                    "Expected imported text document to be indexed in FTS5 after catch-up.",
                )
            } finally {
                dstApp.close()
                dstCore.close()
            }
        } finally {
            sourceDataDir.toFile().deleteRecursively()
            exportDir.toFile().deleteRecursively()
            targetDataDir.toFile().deleteRecursively()
        }
    }

    test("sanitizes path separators and deduplicates colliding sibling names on export.") {
        val dataDir = Files.createTempDirectory("lava-transfer-names-db")
        val exportDir = Files.createTempDirectory("lava-transfer-names-dir")
        try {
            val rootId = RootId.DEFAULT_PERSONAL
            val (coreGraph, appGraph) =
                JvmAppGraphs.create(
                    dataDir = dataDir.toString(),
                    loom = InMemoryMeshLoom(),
                )
            try {
                coreGraph.treeStore.createRoot("Personal", rootId = rootId)
                val d1 = DocId.random()
                val d2 = DocId.random()
                coreGraph.treeStore.createDocRef(rootId, d1, "A/B", DocTypeIds.Text)
                coreGraph.treeStore.createDocRef(rootId, d2, "A_B", DocTypeIds.Text)
                coreGraph.documentStore.replaceText(d1, "first", rootId)
                coreGraph.documentStore.replaceText(d2, "second", rootId)
                coreGraph.documentStore.flush()

                val summary = DesktopPersonalRootTransfer.exportPersonalRoot(coreGraph, exportDir)
                assertEquals(2, summary.documents)
                assertTrue(Files.isRegularFile(exportDir.resolve("A_B.txt")))
                assertTrue(Files.isRegularFile(exportDir.resolve("A_B (2).txt")))
            } finally {
                appGraph.close()
                coreGraph.close()
            }
        } finally {
            dataDir.toFile().deleteRecursively()
            exportDir.toFile().deleteRecursively()
        }
    }

    test("fails clearly when personal root or transfer directories are invalid.") {
        val dataDir = Files.createTempDirectory("lava-transfer-err-db")
        val tempFile = Files.createTempFile("lava-transfer-file", ".txt")
        val missingDir = dataDir.resolve("does-not-exist")
        try {
            val (coreGraph, appGraph) =
                JvmAppGraphs.create(
                    dataDir = dataDir.toString(),
                    loom = InMemoryMeshLoom(),
                )
            try {
                assertFailsWith<IllegalStateException> {
                    DesktopPersonalRootTransfer.exportPersonalRoot(coreGraph, missingDir)
                }
                coreGraph.treeStore.createRoot("Personal", rootId = RootId.DEFAULT_PERSONAL)
                assertFailsWith<IllegalArgumentException> {
                    DesktopPersonalRootTransfer.exportPersonalRoot(coreGraph, tempFile)
                }
                assertFailsWith<IllegalArgumentException> {
                    DesktopPersonalRootTransfer.importPersonalRoot(coreGraph, missingDir)
                }
                assertFailsWith<IllegalArgumentException> {
                    DesktopPersonalRootTransfer.importPersonalRoot(coreGraph, tempFile)
                }
            } finally {
                appGraph.close()
                coreGraph.close()
            }
        } finally {
            dataDir.toFile().deleteRecursively()
            Files.deleteIfExists(tempFile)
        }
    }
}
