package io.github.ptitjes.lava.ui.tree

import de.infix.testBalloon.framework.core.testSuite
import io.github.ptitjes.lava.core.foundation.AccessRole
import io.github.ptitjes.lava.core.document.DocTypeIds
import io.github.ptitjes.lava.core.foundation.DocId
import io.github.ptitjes.lava.core.foundation.RootId
import io.github.ptitjes.lava.core.tree.RootItemState
import io.github.ptitjes.lava.core.tree.TreeNodeItemState
import io.github.ptitjes.lava.ui.contracts.TreeDropPosition
import io.github.ptitjes.lava.ui.contracts.TreeDropTarget
import io.github.ptitjes.lava.ui.contracts.TreeItemRow
import io.github.ptitjes.lava.ui.contracts.name
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

val TreeProjectionAndOperationsTest by testSuite {
    testSuite("Tree projection and pure algorithms") {
        test("calculateDropPosition resolves drop zone from pointer position") {
            assertEquals(TreeDropPosition.Above, calculateDropPosition(yRatio = 0.1f, isFolderOrRoot = true))
            assertEquals(TreeDropPosition.Into, calculateDropPosition(yRatio = 0.5f, isFolderOrRoot = true))
            assertEquals(TreeDropPosition.Below, calculateDropPosition(yRatio = 0.9f, isFolderOrRoot = true))
        }

        test("isAncestorOf accurately traces parent hierarchy") {
            val nodes =
                listOf(
                    TreeNodeItemState.Folder(
                        nodeId = "f1",
                        rootId = RootId("root-1"),
                        parentId = null,
                        name = "F1",
                        sortOrder = 0.0,
                    ),
                    TreeNodeItemState.Folder(
                        nodeId = "f2",
                        rootId = RootId("root-1"),
                        parentId = "f1",
                        name = "F2",
                        sortOrder = 0.0,
                    ),
                    TreeNodeItemState.Folder(
                        nodeId = "f3",
                        rootId = RootId("root-1"),
                        parentId = "f2",
                        name = "F3",
                        sortOrder = 0.0,
                    ),
                    TreeNodeItemState.DocRef(
                        nodeId = "doc",
                        rootId = RootId("root-1"),
                        parentId = "f3",
                        name = "Doc.md",
                        docId = DocId("doc-1"),
                        docTypeId = DocTypeIds.MarkdownLd,
                        sortOrder = 0.0,
                    ),
                )
            assertTrue(isAncestorOf(nodes, ancestorId = "f1", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "f2", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "f3", candidateDescendantId = "doc"))
            assertTrue(isAncestorOf(nodes, ancestorId = "doc", candidateDescendantId = "doc"))
            assertFalse(isAncestorOf(nodes, ancestorId = "doc", candidateDescendantId = "f1"))
            assertFalse(isAncestorOf(nodes, ancestorId = "f3", candidateDescendantId = "f1"))
        }

        test("validateTreeDrop rejects cyclic parent drops within same root") {
            val nodes =
                mapOf(
                    "root-1" to
                        listOf(
                            TreeNodeItemState.Folder(
                                nodeId = "f1",
                                rootId = RootId("root-1"),
                                parentId = null,
                                name = "F1",
                                sortOrder = 0.0,
                            ),
                            TreeNodeItemState.Folder(
                                nodeId = "f2",
                                rootId = RootId("root-1"),
                                parentId = "f1",
                                name = "F2",
                                sortOrder = 0.0,
                            ),
                        )
                )

            val cycleTarget =
                validateTreeDrop(
                    sourceRootId = "root-1",
                    draggedNodeId = "f1",
                    targetRootId = "root-1",
                    targetNodeId = "f2",
                    position = TreeDropPosition.Into,
                    isAltPressed = false,
                    nodesByRoot = nodes,
                )
            assertFalse(cycleTarget.isValid)
            assertEquals("Cannot move folder into its own subfolder", cycleTarget.errorMessage)

            val validTarget =
                validateTreeDrop(
                    sourceRootId = "root-1",
                    draggedNodeId = "f2",
                    targetRootId = "root-1",
                    targetNodeId = "f1",
                    position = TreeDropPosition.Into,
                    isAltPressed = false,
                    nodesByRoot = nodes,
                )
            assertTrue(validTarget.isValid)
            assertNull(validTarget.errorMessage)
            assertFalse(validTarget.isAliasCreation)

            val aliasTarget =
                validateTreeDrop(
                    sourceRootId = "root-1",
                    draggedNodeId = "doc1",
                    targetRootId = "root-2",
                    targetNodeId = "f2",
                    position = TreeDropPosition.Into,
                    isAltPressed = true,
                    nodesByRoot = nodes,
                )
            assertTrue(aliasTarget.isValid)
            assertTrue(aliasTarget.isCrossRoot)
            assertTrue(aliasTarget.isAliasCreation)
        }

        test("projectLinearizedTree projects roots, folders, documents, aliases, and inherited pins") {
            val roots =
                listOf(
                    RootItemState(
                        rootId = RootId("root-1"),
                        name = "My Workspace",
                        isShared = true,
                        role = AccessRole.Editor,
                    ),
                    RootItemState(
                        rootId = RootId("root-2"),
                        name = "Second Workspace",
                        isShared = false,
                        role = AccessRole.Owner,
                    ),
                )
            val nodes =
                mapOf(
                    "root-1" to
                        listOf(
                            TreeNodeItemState.Folder(
                                nodeId = "f-docs",
                                rootId = RootId("root-1"),
                                parentId = null,
                                name = "Docs",
                                sortOrder = 0.0,
                                isPinned = false,
                                childCount = 2,
                            ),
                            TreeNodeItemState.DocRef(
                                nodeId = "ref-readme",
                                rootId = RootId("root-1"),
                                parentId = null,
                                name = "README.md",
                                docId = DocId("doc-readme"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 1.0,
                                isPinned = true,
                            ),
                            TreeNodeItemState.DocRef(
                                nodeId = "ref-guide",
                                rootId = RootId("root-1"),
                                parentId = "f-docs",
                                name = "Guide.md",
                                docId = DocId("doc-guide"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 0.0,
                                isPinned = false,
                            ),
                            TreeNodeItemState.DocAlias(
                                nodeId = "alias-spec",
                                rootId = RootId("root-1"),
                                parentId = "f-docs",
                                name = "Spec.md",
                                docId = DocId("doc-spec"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 1.0,
                                isPinned = false,
                                isBroken = true,
                            ),
                        ),
                    "root-2" to emptyList(),
                )

            // Roots expanded, folder collapsed
            val rows1 =
                projectLinearizedTree(
                    roots = roots,
                    nodesByRoot = nodes,
                    expandedNodeIds = setOf("root-1", "root-2"),
                )

            assertEquals(4, rows1.size)
            assertIs<TreeItemRow.RootRow>(rows1[0])
            assertEquals("My Workspace", rows1[0].name)
            assertTrue((rows1[0] as TreeItemRow.RootRow).isShared)
            assertEquals(AccessRole.Editor, (rows1[0] as TreeItemRow.RootRow).role)

            assertIs<TreeItemRow.FolderRow>(rows1[1])
            assertEquals("Docs", rows1[1].name)
            assertEquals(1, rows1[1].depth)
            assertEquals(2, (rows1[1] as TreeItemRow.FolderRow).childCount)

            assertIs<TreeItemRow.DocRefRow>(rows1[2])
            assertEquals("README.md", rows1[2].name)
            assertTrue(rows1[2].isPinned)
            assertFalse(rows1[2].isInheritedPin)

            assertIs<TreeItemRow.RootRow>(rows1[3])
            assertEquals("Second Workspace", rows1[3].name)

            // Expand folder f-docs
            val rows2 =
                projectLinearizedTree(
                    roots = roots,
                    nodesByRoot = nodes,
                    expandedNodeIds = setOf("root-1", "f-docs", "root-2"),
                )

            assertEquals(6, rows2.size)
            assertIs<TreeItemRow.DocRefRow>(rows2[2])
            assertEquals("Guide.md", rows2[2].name)
            assertEquals(2, rows2[2].depth)

            assertIs<TreeItemRow.DocAliasRow>(rows2[3])
            assertEquals("Spec.md", rows2[3].name)
            assertTrue((rows2[3] as TreeItemRow.DocAliasRow).isBroken)
        }
    }

    testSuite("TreeSelectionStateHolder") {
        test("Manages selection, multi-select, and renaming state.") {
            val holder = TreeSelectionStateHolder(initialSelectedNodeId = "init-1")
            assertEquals("init-1", holder.selectedNodeId)
            assertEquals(setOf("init-1"), holder.selectedNodeIds)
            assertNull(holder.renaming)

            holder.selectNode("node-2")
            assertEquals("node-2", holder.selectedNodeId)
            assertEquals(setOf("node-2"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-3")
            assertEquals("node-3", holder.selectedNodeId)
            assertEquals(setOf("node-2", "node-3"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-3")
            assertEquals("node-2", holder.selectedNodeId)
            assertEquals(setOf("node-2"), holder.selectedNodeIds)

            holder.toggleSelectNode("node-2")
            assertNull(holder.selectedNodeId)
            assertEquals(emptySet(), holder.selectedNodeIds)

            holder.clearSelection()
            assertNull(holder.selectedNodeId)
            assertTrue(holder.selectedNodeIds.isEmpty())

            val items =
                listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "MyRoot",
                        isExpanded = true,
                    ),
                    TreeItemRow.DocRefRow(
                        id = "doc-1",
                        rootId = "root-1",
                        parentId = null,
                        name = "Readme.txt",
                        docId = "d1",
                        docTypeId = "lava:type:markdown-ld",
                        depth = 1,
                    ),
                )
            holder.startRenaming(items, "doc-1")
            val ren = holder.renaming
            assertTrue(ren != null)
            assertEquals("doc-1", ren.nodeId)
            assertEquals("Readme.txt", ren.initialText)
            assertEquals(0, ren.selectionStart)
            assertEquals(10, ren.selectionEnd) // full name length

            holder.cancelRenaming()
            assertNull(holder.renaming)
        }
    }

    testSuite("TreeDropOperations") {
        test("Executes drop above, below, and into folders.") {
            val fakeRepo =
                mockTreeStore(
                    initialRoots =
                        listOf(
                            RootItemState(rootId = RootId("root-1"), name = "Primary Root"),
                        ),
                    initialNodes =
                        mapOf(
                            "root-1" to
                                listOf(
                                    TreeNodeItemState.Folder(
                                        nodeId = "f1",
                                        rootId = RootId("root-1"),
                                        parentId = null,
                                        name = "Folder1",
                                        sortOrder = 0.0,
                                    ),
                                    TreeNodeItemState.DocRef(
                                        nodeId = "d1",
                                        rootId = RootId("root-1"),
                                        parentId = null,
                                        name = "Doc1.md",
                                        docId = DocId("doc-1"),
                                        docTypeId = DocTypeIds.MarkdownLd,
                                        sortOrder = 1.0,
                                    ),
                                    TreeNodeItemState.DocRef(
                                        nodeId = "d2",
                                        rootId = RootId("root-1"),
                                        parentId = "f1",
                                        name = "Doc2.md",
                                        docId = DocId("doc-2"),
                                        docTypeId = DocTypeIds.MarkdownLd,
                                        sortOrder = 0.0,
                                    ),
                                )
                        ),
                )

            val rows =
                listOf(
                    TreeItemRow.RootRow(
                        id = "root-1",
                        rootId = "root-1",
                        name = "Primary Root",
                        isExpanded = true,
                    ),
                    TreeItemRow.FolderRow(
                        id = "f1",
                        rootId = "root-1",
                        parentId = null,
                        name = "Folder1",
                        isExpanded = true,
                        childCount = 1,
                        depth = 1,
                    ),
                    TreeItemRow.DocRefRow(
                        id = "d2",
                        rootId = "root-1",
                        parentId = "f1",
                        name = "Doc2.md",
                        docId = "doc-2",
                        docTypeId = "lava:type:markdown-ld",
                        depth = 2,
                    ),
                    TreeItemRow.DocRefRow(
                        id = "d1",
                        rootId = "root-1",
                        parentId = null,
                        name = "Doc1.md",
                        docId = "doc-1",
                        docTypeId = "lava:type:markdown-ld",
                        depth = 1,
                    ),
                )

            // Drop d1 Above d2 (targetParentId is f1)
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target =
                    TreeDropTarget(
                        targetRootId = "root-1",
                        targetNodeId = "d2",
                        position = TreeDropPosition.Above,
                        isValid = true,
                    ),
            )
            val d1AfterAbove = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterAbove)
            assertEquals("f1", d1AfterAbove.parentId)

            // Move d1 back to root
            fakeRepo.moveNode(rootId = RootId("root-1"), nodeId = "d1", newParentId = "root-1")

            // Drop d1 Below d2 (targetParentId is f1)
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target =
                    TreeDropTarget(
                        targetRootId = "root-1",
                        targetNodeId = "d2",
                        position = TreeDropPosition.Below,
                        isValid = true,
                    ),
            )
            val d1AfterBelow = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterBelow)
            assertEquals("f1", d1AfterBelow.parentId)

            // Move d1 back to root
            fakeRepo.moveNode(rootId = RootId("root-1"), nodeId = "d1", newParentId = "root-1")

            // Drop d1 Into f1
            executeTreeDrop(
                treeStore = fakeRepo,
                linearizedItems = rows,
                draggedNodeId = "d1",
                target =
                    TreeDropTarget(
                        targetRootId = "root-1",
                        targetNodeId = "f1",
                        position = TreeDropPosition.Into,
                        isValid = true,
                    ),
            )
            val d1AfterInto = fakeRepo.observeTree(RootId("root-1")).value.find { it.nodeId == "d1" }
            assertIs<TreeNodeItemState.DocRef>(d1AfterInto)
            assertEquals("f1", d1AfterInto.parentId)
        }
    }

    testSuite("findTopMostDocumentNode") {
        test("returns top-most matching node in DFS tree order with all ancestor ids to expand.") {
            val roots =
                listOf(
                    RootItemState(rootId = RootId("root-1"), name = "Primary"),
                    RootItemState(rootId = RootId("root-2"), name = "Secondary"),
                )
            val nodes =
                mapOf(
                    "root-1" to
                        listOf(
                            TreeNodeItemState.Folder(
                                nodeId = "f-outer",
                                rootId = RootId("root-1"),
                                parentId = null,
                                name = "Outer",
                                sortOrder = 0.0,
                            ),
                            TreeNodeItemState.Folder(
                                nodeId = "f-inner",
                                rootId = RootId("root-1"),
                                parentId = "f-outer",
                                name = "Inner",
                                sortOrder = 0.0,
                            ),
                            TreeNodeItemState.DocAlias(
                                nodeId = "alias-top",
                                rootId = RootId("root-1"),
                                parentId = "f-inner",
                                name = "Alpha Alias",
                                docId = DocId("doc-target"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 0.0,
                            ),
                            TreeNodeItemState.DocRef(
                                nodeId = "ref-later",
                                rootId = RootId("root-1"),
                                parentId = null,
                                name = "Zeta Ref",
                                docId = DocId("doc-target"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 1.0,
                            ),
                        ),
                    "root-2" to
                        listOf(
                            TreeNodeItemState.DocRef(
                                nodeId = "ref-root2",
                                rootId = RootId("root-2"),
                                parentId = null,
                                name = "Other Root Ref",
                                docId = DocId("doc-target"),
                                docTypeId = DocTypeIds.MarkdownLd,
                                sortOrder = 0.0,
                            ),
                        ),
                )

            val match =
                findTopMostDocumentNode(
                    roots = roots,
                    nodesByRoot = nodes,
                    docId = "doc-target",
                )
            assertEquals(
                RevealedTreeNode(
                    rootId = "root-1",
                    nodeId = "alias-top",
                    ancestorIdsToExpand = setOf("root-1", "f-outer", "f-inner"),
                ),
                match,
            )

            val preferredMatch =
                findTopMostDocumentNode(
                    roots = roots,
                    nodesByRoot = nodes,
                    docId = "doc-target",
                    preferredRootId = "root-2",
                )
            assertEquals(
                RevealedTreeNode(
                    rootId = "root-2",
                    nodeId = "ref-root2",
                    ancestorIdsToExpand = setOf("root-2"),
                ),
                preferredMatch,
            )

            val missingMatch =
                findTopMostDocumentNode(
                    roots = roots,
                    nodesByRoot = nodes,
                    docId = "doc-missing",
                )
            assertNull(missingMatch)
        }
    }
}
