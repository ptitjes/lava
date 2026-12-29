package io.github.ptitjes.lava

import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.document.DocumentMetadata
import io.github.ptitjes.lava.core.document.docMeta
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.DocTypeId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.foundation.storage.DurableStoreKeys
import io.github.ptitjes.lava.core.foundation.storage.write
import io.github.ptitjes.lava.core.runtime.CoreGraph
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Temporary desktop CLI helper for exporting and importing the initial personal root
 * ([RootId.DEFAULT_PERSONAL]) to and from a plain filesystem directory.
 */
internal object DesktopPersonalRootTransfer {
    private const val PERSONAL_ROOT_NAME = "Personal"
    private const val FALLBACK_NAME = "Untitled"
    private const val EXT_MARKDOWN_LD = ".mdld"
    private const val EXT_MARKDOWN = ".md"
    private const val EXT_MARKDOWN_LONG = ".markdown"
    private const val EXT_TEXT = ".txt"

    data class TransferSummary(
        val folders: Int,
        val documents: Int,
        val skippedAliases: Int = 0,
        val skippedFiles: Int = 0,
    )

    suspend fun exportPersonalRoot(
        coreGraph: CoreGraph,
        targetDir: Path,
    ): TransferSummary {
        val rootId = RootId.DEFAULT_PERSONAL
        coreGraph.treeStore.refreshRoots()
        check(coreGraph.treeStore.roots.value.any { it.rootId == rootId }) {
            "Initial personal root (${rootId.value}) was not found."
        }

        withContext(Dispatchers.IO) {
            require(!Files.exists(targetDir) || Files.isDirectory(targetDir)) {
                "Export target is not a directory: $targetDir"
            }
            Files.createDirectories(targetDir)
        }

        coreGraph.treeStore.docIdsForRoot(rootId)
        val nodes = coreGraph.treeStore.observeTree(rootId).value
        val childrenByParent =
            nodes
                .groupBy { it.parentId }
                .mapValues { (_, items) ->
                    items.sortedWith(
                        compareBy<TreeNodeItemState> { it.sortOrder }.thenBy { it.name },
                    )
                }

        var folders = 0
        var documents = 0
        var skippedAliases = 0

        suspend fun exportChildren(parentId: String?, currentDir: Path) {
            val usedNames = mutableSetOf<String>()
            for (node in childrenByParent[parentId].orEmpty()) {
                when (node) {
                    is TreeNodeItemState.Folder -> {
                        val dirName = allocateUniqueName(sanitizeName(node.name), "", usedNames)
                        val folderPath = currentDir.resolve(dirName)
                        withContext(Dispatchers.IO) { Files.createDirectories(folderPath) }
                        folders += 1
                        exportChildren(node.nodeId, folderPath)
                    }
                    is TreeNodeItemState.DocRef -> {
                        val extension = extensionForDocType(node.docTypeId)
                        val baseName = sanitizeBaseName(node.name, extension)
                        val fileName = allocateUniqueName(baseName, extension, usedNames)
                        val filePath = currentDir.resolve(fileName)
                        val content = coreGraph.documentStore.readDocumentText(node.docId)
                        withContext(Dispatchers.IO) {
                            Files.writeString(filePath, content, StandardCharsets.UTF_8)
                        }
                        documents += 1
                    }
                    is TreeNodeItemState.DocAlias -> {
                        skippedAliases += 1
                    }
                }
            }
        }

        exportChildren(parentId = null, currentDir = targetDir)
        return TransferSummary(
            folders = folders,
            documents = documents,
            skippedAliases = skippedAliases,
        )
    }

    suspend fun importPersonalRoot(
        coreGraph: CoreGraph,
        sourceDir: Path,
    ): TransferSummary {
        withContext(Dispatchers.IO) {
            require(Files.exists(sourceDir)) {
                "Import source directory does not exist: $sourceDir"
            }
            require(Files.isDirectory(sourceDir)) { "Import source is not a directory: $sourceDir" }
        }

        val rootId = RootId.DEFAULT_PERSONAL
        coreGraph.treeStore.refreshRoots()
        if (coreGraph.treeStore.roots.value.none { it.rootId == rootId }) {
            coreGraph.treeStore.createRoot(PERSONAL_ROOT_NAME, rootId = rootId)
        }

        var folders = 0
        var documents = 0
        var skippedFiles = 0

        suspend fun importDirectory(currentDir: Path, parentFolderId: String?) {
            val entries =
                withContext(Dispatchers.IO) {
                    Files.list(currentDir).use { stream ->
                        stream.toList().sortedBy { it.fileName.toString() }
                    }
                }
            var sortOrder = 1.0
            for (entry in entries) {
                val entryName = entry.fileName.toString()
                if (entryName.startsWith(".") || Files.isSymbolicLink(entry)) {
                    skippedFiles += 1
                    continue
                }
                if (Files.isDirectory(entry)) {
                    val createdFolder =
                        coreGraph.treeStore.createFolder(
                            rootId = rootId,
                            name = entryName,
                            parentFolderId = parentFolderId,
                            sortOrder = sortOrder,
                        )
                    sortOrder += 1.0
                    folders += 1
                    importDirectory(entry, createdFolder.nodeId)
                } else if (Files.isRegularFile(entry)) {
                    val parsed = docTypeAndTitleForFileName(entryName)
                    if (parsed == null) {
                        skippedFiles += 1
                        continue
                    }
                    val (docTypeId, title) = parsed
                    val content =
                        withContext(Dispatchers.IO) {
                            Files.readString(entry, StandardCharsets.UTF_8)
                        }
                    importDocument(
                        coreGraph = coreGraph,
                        rootId = rootId,
                        parentFolderId = parentFolderId,
                        title = title,
                        docTypeId = docTypeId,
                        content = content,
                        sortOrder = sortOrder,
                    )
                    sortOrder += 1.0
                    documents += 1
                } else {
                    skippedFiles += 1
                }
            }
        }

        importDirectory(currentDir = sourceDir, parentFolderId = null)
        coreGraph.documentStore.flush()
        coreGraph.projectionPipeline.rebuildAll()

        return TransferSummary(
            folders = folders,
            documents = documents,
            skippedFiles = skippedFiles,
        )
    }

    private suspend fun importDocument(
        coreGraph: CoreGraph,
        rootId: RootId,
        parentFolderId: String?,
        title: String,
        docTypeId: DocTypeId,
        content: String,
        sortOrder: Double,
    ) {
        val docId = DocId.random()
        if (docTypeId == DocTypeIds.Text) {
            coreGraph.treeStore.createDocRef(
                rootId = rootId,
                docId = docId,
                name = title,
                docTypeId = docTypeId,
                parentFolderId = parentFolderId,
                sortOrder = sortOrder,
            )
            if (content.isNotEmpty()) {
                coreGraph.documentStore.replaceText(docId, content, rootId)
            }
        } else {
            coreGraph.store.write(
                DurableStoreKeys.docMeta(docId),
                DocumentMetadata(docTypeId.value),
            )
            if (content.isNotEmpty()) {
                coreGraph.store.write(DurableStoreKeys.docText(docId), content)
            }
            coreGraph.treeStore.createDocRef(
                rootId = rootId,
                docId = docId,
                name = title,
                docTypeId = docTypeId,
                parentFolderId = parentFolderId,
                sortOrder = sortOrder,
            )
            if (content.isNotEmpty()) {
                // Loading through the document store triggers codec parsing (Markdown / MD-LD)
                // into full rich-text CRDT state and persists content.crdt + sync-summary.cbor.
                coreGraph.documentStore.withDocument(docId, docTypeId) {
                    coreGraph.documentStore.flush(docId)
                }
            }
        }
    }

    private fun extensionForDocType(docTypeId: DocTypeId): String =
        when (docTypeId) {
            DocTypeIds.Text -> EXT_TEXT
            DocTypeIds.Markdown -> EXT_MARKDOWN
            DocTypeIds.MarkdownLd -> EXT_MARKDOWN_LD
            else -> EXT_MARKDOWN_LD
        }

    private fun docTypeAndTitleForFileName(fileName: String): Pair<DocTypeId, String>? {
        val lower = fileName.lowercase()
        val (docTypeId, extension) =
            when {
                lower.endsWith(EXT_MARKDOWN_LD) -> DocTypeIds.MarkdownLd to EXT_MARKDOWN_LD
                lower.endsWith(EXT_MARKDOWN) -> DocTypeIds.Markdown to EXT_MARKDOWN
                lower.endsWith(EXT_MARKDOWN_LONG) -> DocTypeIds.Markdown to EXT_MARKDOWN_LONG
                lower.endsWith(EXT_TEXT) -> DocTypeIds.Text to EXT_TEXT
                else -> return null
            }
        val title = fileName.dropLast(extension.length).ifBlank { fileName }
        return docTypeId to title
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace('/', '_').replace('\\', '_').replace('\u0000', '_').trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") FALLBACK_NAME
        else cleaned
    }

    private fun sanitizeBaseName(raw: String, extension: String): String {
        val cleaned = sanitizeName(raw)
        return if (cleaned.lowercase().endsWith(extension)) {
            cleaned.dropLast(extension.length).ifBlank { FALLBACK_NAME }
        } else {
            cleaned
        }
    }

    private fun allocateUniqueName(
        baseName: String,
        extension: String,
        usedNames: MutableSet<String>,
    ): String {
        var candidate = "$baseName$extension"
        var suffix = 2
        while (!usedNames.add(candidate.lowercase())) {
            candidate = "$baseName ($suffix)$extension"
            suffix += 1
        }
        return candidate
    }
}
