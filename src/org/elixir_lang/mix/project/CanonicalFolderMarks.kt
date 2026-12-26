package org.elixir_lang.mix.project

import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectBundle
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.psi.ElixirFile

/**
 * The mark that a canonical Mix project folder should have, matching the specification enforced by
 * [org.elixir_lang.mix.Project.addFolders].
 *
 * The [displayName] is resolved from [ProjectBundle] to match IntelliJ's Project Structure UI
 * terminology exactly (e.g. the "Mark Directory as" context menu labels).  This avoids hardcoded
 * strings that could drift if the platform renames these labels.
 *
 * Verified present in platform tags `idea/253.28294.334` (2025.3.2) and `idea/261.24374.151`
 * (2026.1.1) on 2026-05-03.
 */
enum class FolderMark(private val bundleKey: String) {
    SOURCES("module.toggle.sources.action"),
    TEST_SOURCES("module.toggle.test.sources.action"),
    EXCLUDED("module.toggle.excluded.action");

    val displayName: String get() = ProjectBundle.message(bundleKey)
}

/**
 * A folder in a standard Elixir Mix project and the IntelliJ mark that
 * [org.elixir_lang.mix.Project.addFolders] applies to it.
 *
 * @param relativePath  Path relative to the content root (e.g. `"lib"`, `"assets/node_modules/phoenix"`), empty for the
 *   content root itself.
 * @param folderMark  The mark that `addFolders()` would apply.
 */
data class CanonicalFolder(
    val relativePath: String,
    val folderMark: FolderMark,
)

/**
 * The folders the Mix project in [folder] marks, as its `mix.exs` says Mix reads them: Sources where a clause of
 * `elixirc_paths:` for an env other than `:test` names the folder, Test Sources where `test_paths:` names it or only
 * `:test` clauses compile it, and the Excluded rows of [CANONICAL_FOLDER_MARKS]. A path outside [folder] marks nothing.
 * An umbrella compiles and tests nothing of its own, so it marks the Excluded rows only.
 * Where the paths can't be read, or the `mix.exs` isn't in the VFS yet, the whole [CANONICAL_FOLDER_MARKS].
 */
@RequiresReadLock
fun canonicalFolderMarks(project: Project, folder: VirtualFile): List<CanonicalFolder> {
    val mixExs = folder.findChild(MIX_EXS)?.let(PsiManager.getInstance(project)::findFile) as? ElixirFile
        ?: return CANONICAL_FOLDER_MARKS
    return canonicalFolderMarks(mixExs, mixExs.virtualFile)
}

/** The folders the Mix project of [mixExsFile] marks, read with no project, as an import reads it before there is one. */
internal fun canonicalFolderMarks(mixExsFile: VirtualFile): List<CanonicalFolder> =
    readWithNoProject(mixExsFile) { mixExs -> canonicalFolderMarks(mixExs, mixExsFile) } ?: CANONICAL_FOLDER_MARKS

/** What [mixExs], read from [mixExsFile], marks in the folder of that file. */
@RequiresReadLock
private fun canonicalFolderMarks(mixExs: ElixirFile, mixExsFile: VirtualFile): List<CanonicalFolder> {
    val folder = mixExsFile.parent
    val sources = CompiledFiles.sources(mixExs)?.distinct()?.singleOrNull() ?: return CANONICAL_FOLDER_MARKS
    val excluded = CANONICAL_FOLDER_MARKS.filter { it.folderMark == FolderMark.EXCLUDED }
    if (sources.umbrella) return excluded
    val testPaths = (ProjectKeywords.testPaths(mixExs) as? ProjectKeywords.Reading.Written)?.value
        ?: return CANONICAL_FOLDER_MARKS

    fun pathOf(written: String) = ConfigFiles.configFilePath(mixExsFile, written)
    fun marked(written: String, folderMark: FolderMark): CanonicalFolder? {
        val path = pathOf(written)
        if (!Umbrellas.isAtOrUnder(path, folder.path)) return null
        val relativePath = FileUtil.getRelativePath(folder.path, path, '/') ?: return null

        return CanonicalFolder(if (relativePath == ".") "" else relativePath, folderMark)
    }

    val (testNamed, compiled) = sources.paths.partition { it.testOnly }
    val testOnly = testNamed.filterNot { named -> compiled.any { CompiledFiles.reaches(pathOf(it.path), pathOf(named.path)) } }

    return compiled.mapNotNull { marked(it.path, FolderMark.SOURCES) } +
        (testPaths + testOnly.map { it.path }).mapNotNull { marked(it, FolderMark.TEST_SOURCES) } +
        excluded
}

/** What a Mix project marks where its paths can't be read: the folders Mix projects conventionally use. */
private val CANONICAL_FOLDER_MARKS: List<CanonicalFolder> = listOf(
    // --- Source roots ---
    CanonicalFolder("lib", FolderMark.SOURCES),
    // Pre-Phoenix 1.3 projects used web/ instead of lib/ for source code
    CanonicalFolder("web", FolderMark.SOURCES),
    CanonicalFolder("spec", FolderMark.TEST_SOURCES),
    CanonicalFolder("test", FolderMark.TEST_SOURCES),

    // --- Excluded directories ---
    // Canonical exclusions are applied and validated by URL, even when the directories don't
    // exist on disk yet.
    CanonicalFolder(".elixir_ls", FolderMark.EXCLUDED),
    CanonicalFolder("assets/node_modules/phoenix", FolderMark.EXCLUDED),
    CanonicalFolder("assets/node_modules/phoenix_html", FolderMark.EXCLUDED),
    CanonicalFolder("cover", FolderMark.EXCLUDED),
    CanonicalFolder("doc", FolderMark.EXCLUDED),
    CanonicalFolder("logs", FolderMark.EXCLUDED),
)
