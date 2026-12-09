/*
 * Copyright 2026 DevOps Solutions Kamil Kiewisz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package pl.devopssolutions.aicommitall.workflow

import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.FileStatus
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ContentRevision
import com.intellij.openapi.vcs.changes.LocalChangeList
import com.intellij.openapi.vcs.history.VcsRevisionNumber
import com.intellij.openapi.vfs.VirtualFile
import pl.devopssolutions.aicommitall.vcs.GitChangeSelection
import java.io.File
import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals

internal class CommitWorkflowSelectionItemsTest {
    @Test
    fun `keeps all changelists that contain selected tracked changes`() {
        val firstChange = modification("/repo/first.txt")
        val secondChange = modification("/repo/second.txt")
        val firstList = TestChangeList("first", listOf(firstChange))
        val secondList = TestChangeList("second", listOf(secondChange))
        val unrelatedList = TestChangeList("third", emptyList())

        val result = CommitWorkflowSelectionItems.changeListsContaining(
            trackedChanges = listOf(firstChange, secondChange),
            changeLists = listOf(firstList, unrelatedList, secondList),
        )

        assertEquals(listOf(firstList, secondList), result)
    }

    @Test
    fun `combines tracked unversioned and resolved-conflict items for inclusion`() {
        val trackedChange = modification("/repo/tracked.txt")
        val unversioned = TestFilePath("/repo/new.txt")
        val resolvedConflict = TestFilePath("/repo/conflict.txt")

        val result = CommitWorkflowSelectionItems.inclusionItems(
            GitChangeSelection(
                trackedChanges = listOf(trackedChange),
                unversionedFiles = listOf(unversioned),
                resolvedConflictPaths = listOf(resolvedConflict),
            ),
        )

        assertEquals(listOf(trackedChange, unversioned, resolvedConflict), result)
    }

    @Test
    fun `keeps staging-area paths in fallback inclusion items`() {
        val stagedPath = TestFilePath("/repo/staged-only.txt")

        val result = CommitWorkflowSelectionItems.inclusionItems(
            GitChangeSelection(
                trackedChanges = emptyList(),
                stagingAreaPaths = listOf(stagedPath),
            ),
        )

        assertEquals(listOf(stagedPath), result)
    }

    @Test
    fun `keeps already staged paths in fallback inclusion when unstaged paths are also selected`() {
        val unstaged = TestFilePath("/repo/unstaged.txt")
        val alreadyStaged = TestFilePath("/repo/already-staged.txt")

        val result = CommitWorkflowSelectionItems.inclusionItems(
            GitChangeSelection(
                trackedChanges = emptyList(),
                unversionedFiles = listOf(unstaged),
                stagingAreaPaths = listOf(alreadyStaged),
            ),
        )

        assertEquals(listOf(unstaged, alreadyStaged), result)
    }

    @Test
    fun `keeps all already staged paths in fallback inclusion`() {
        val modified = TestFilePath("/repo/modified.txt")
        val deleted = TestFilePath("/repo/delete-me.txt")
        val renamed = TestFilePath("/repo/rename-target.txt")

        val result = CommitWorkflowSelectionItems.inclusionItems(
            GitChangeSelection(
                trackedChanges = emptyList(),
                stagingAreaPaths = listOf(modified, deleted, renamed),
            ),
        )

        assertEquals(listOf(modified, deleted, renamed), result)
    }

    @Test
    fun `keeps staging-area paths from multiple roots in fallback inclusion`() {
        val firstRootPath = TestFilePath("/repo-a/products/idea/plugin/src/Main.kt")
        val secondRootPath = TestFilePath("/repo-b/modules/core/src/Main.kt")

        val result = CommitWorkflowSelectionItems.inclusionItems(
            GitChangeSelection(
                trackedChanges = emptyList(),
                stagingAreaPaths = listOf(firstRootPath, secondRootPath),
            ),
        )

        assertEquals(listOf(firstRootPath, secondRootPath), result)
    }

    @Test
    fun `selected paths keep both sides of a rename and deduplicate modified paths`() {
        val modified = modification("/repo/modified.txt")
        val renameSource = TestFilePath("/repo/old-name.txt")
        val renameTarget = TestFilePath("/repo/new-name.txt")
        val renamed = Change(
            TestContentRevision(renameSource),
            TestContentRevision(renameTarget),
            FileStatus.MODIFIED,
        )

        val result = CommitWorkflowSelectionItems.selectedPaths(
            GitChangeSelection(trackedChanges = listOf(modified, renamed)),
        )

        assertEquals(
            listOf(modified.afterRevision!!.file, renameSource, renameTarget),
            result,
        )
    }

    @Test
    fun `selected paths retain the original path of a tracked deletion and the new path of an addition`() {
        val removed = TestFilePath("/repo/removed.txt")
        val added = TestFilePath("/repo/added.txt")
        val selection = GitChangeSelection(
            trackedChanges = listOf(
                Change(TestContentRevision(removed), null, FileStatus.DELETED),
                Change(null, TestContentRevision(added), FileStatus.ADDED),
            ),
        )

        assertEquals(listOf(removed, added), CommitWorkflowSelectionItems.selectedPaths(selection))
    }

    private fun modification(path: String): Change {
        val filePath = TestFilePath(path)
        return Change(TestContentRevision(filePath), TestContentRevision(filePath), FileStatus.MODIFIED)
    }

    private class TestContentRevision(private val filePath: FilePath) : ContentRevision {
        override fun getContent(): String? = null

        override fun getFile(): FilePath = filePath

        override fun getRevisionNumber(): VcsRevisionNumber = VcsRevisionNumber.NULL
    }

    private class TestChangeList(
        private val listName: String,
        private val listChanges: Collection<Change>,
    ) : LocalChangeList() {
        override fun getChanges(): Collection<Change> = listChanges

        override fun getName(): String = listName

        override fun getComment(): String? = null

        override fun isDefault(): Boolean = false

        override fun isReadOnly(): Boolean = false

        override fun getData(): Any? = null

        override fun copy(): LocalChangeList = TestChangeList(listName, listChanges)
    }

    private class TestFilePath(private val rawPath: String) : FilePath {
        override fun getVirtualFile(): VirtualFile? = null

        override fun getVirtualFileParent(): VirtualFile? = null

        override fun getIOFile(): File = File(rawPath)

        override fun getName(): String = ioFile.name

        override fun getPresentableUrl(): String = rawPath

        override fun getCharset(): Charset = Charsets.UTF_8

        override fun getCharset(project: Project?): Charset = Charsets.UTF_8

        override fun getFileType(): FileType = PlainTextFileType.INSTANCE

        override fun getPath(): String = rawPath

        override fun isDirectory(): Boolean = false

        override fun isUnder(parent: FilePath, strict: Boolean): Boolean = false

        override fun getParentPath(): FilePath? = null

        override fun isNonLocal(): Boolean = false
    }
}
